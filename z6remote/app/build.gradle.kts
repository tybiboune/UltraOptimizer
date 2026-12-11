import java.net.URI
import java.security.MessageDigest
import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "dev.zremote.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.zremote.app"
        minSdk = 29 // WifiNetworkSpecifier
        targetSdk = 37
        // Code de version fourni par la CI (numéro d'exécution) pour des téléversements Play croissants
        // Distribution directe (APK) : code croissant à chaque version, contrôlé ici
        versionCode = 20
        versionName = "0.16.0"
        // Dépôt public dont les « Releases » portent les APK (vérification de mise à jour dans l'app)
        buildConfigField("String", "UPDATE_REPO", "\"tybiboune/UltraOptimizer\"")
        // Tests sur appareil (GPU réel) : ./gradlew connectedDebugAndroidTest
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Signature de publication : uniquement par variables d'environnement (secrets de CI), jamais dans le dépôt
    val keystore = System.getenv("ZREMOTE_KEYSTORE")
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("ZREMOTE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ZREMOTE_KEY_ALIAS")
            keyPassword = System.getenv("ZREMOTE_KEY_PASSWORD")
            enableV3Signing = true // permet une rotation de clé ultérieure
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Téléphones ARM seulement : les bibliothèques natives x86 (émulateurs) pèseraient ~100 Mo de plus
            // -Pzremote.abis=x86_64 : même build release pour un émulateur (vérification avant livraison)
            ndk { abiFilters += (findProperty("zremote.abis") as String?)?.split(",") ?: listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Langues de l'application uniquement : pas d'interface mixte (bibliothèques traduites dans 80 langues)
    androidResources {
        localeFilters += listOf("en", "fr")
        // Modèles MediaPipe lus en mémoire projetée : ils doivent rester non compressés dans l'APK
        noCompress += listOf("task", "tflite")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core:camera"))
    implementation(project(":core:studio"))
    implementation(project(":core:sony"))
    implementation(project(":tools:simulator")) // mode démo : boîtier simulé dans l'application
    implementation(libs.coroutines.android)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    // Déclencheur sur visages et gestes : modèles embarqués dans l'APK (hors ligne, sans services Google)
    implementation(libs.mlkit.face)
    implementation(libs.mlkit.barcode)         // QR code Wi-Fi des appareils Sony : lecteur embarqué, hors ligne
    implementation(libs.mlkit.pose)
    implementation(libs.mlkit.selfie)          // exposition multiple : détourage des personnes (bloc 6.2)
    implementation(libs.camerax.camera2)       // pinceau lumineux : la caméra frontale suit la lumière
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.litert)             // reconnaissance du sujet touché (RF-DETR, CompiledModel)
    implementation(libs.litert.gpu)
    implementation(libs.mediapipe.vision)   // doigts (V, OK, cœur) : 21 points par main
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // Tests d'interface sur JVM (Robolectric) et captures d'écran de référence (Roborazzi)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.glance.testing)

    // Tests sur appareil : rendu GPU comparé au calcul CPU (la CI n'a pas de GPU : compilés seulement)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}

/**
 * Modèle des mains de MediaPipe (Apache 2.0, ≈ 7,8 Mo) : téléchargé à la compilation et vérifié par son empreinte,
 * plutôt que versé dans le dépôt ; placé dans les assets de l'APK (fonctionne ensuite hors ligne).
 */
abstract class FetchModel : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val fileName: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    private fun digest(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @TaskAction fun fetch() {
        val out = outputDir.get().file(fileName.get()).asFile
        if (out.exists() && digest(out) == sha256.get()) return
        out.parentFile.mkdirs()
        val part = File(out.path + ".part")
        URI(url.get()).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
        val got = digest(part)
        check(got == sha256.get()) { "Empreinte inattendue pour ${fileName.get()} : $got" }
        out.delete(); check(part.renameTo(out))
    }
}

val fetchHandModel = tasks.register<FetchModel>("fetchHandModel") {
    url = "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task"
    sha256 = "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1"
    fileName = "hand_landmarker.task"
    outputDir = layout.buildDirectory.dir("generated/models")
}

// Reconnaissance du sujet touché pour le suivi : RF-DETR-Nano (Apache 2.0) en LiteRT, deux graphes (GPU du téléphone),
// version figée de litert-community/RF-DETR-Nano-LiteRT
val rfdetrRev = "de052d53117ab26ccae6718713628ab6fe1683c5"
val fetchObjectModelA = tasks.register<FetchModel>("fetchObjectModelA") {
    url = "https://huggingface.co/litert-community/RF-DETR-Nano-LiteRT/resolve/$rfdetrRev/rfdetr_graphA_fp16.tflite"
    sha256 = "de71a9c0c3fb2e1c617f3a79b2ce3541ea33b7ceb9bd5e7edd752b067efe33a1"
    fileName = "rfdetr_graphA_fp16.tflite"
    outputDir = layout.buildDirectory.dir("generated/models-rfdetr-a")
}
val fetchObjectModelB = tasks.register<FetchModel>("fetchObjectModelB") {
    url = "https://huggingface.co/litert-community/RF-DETR-Nano-LiteRT/resolve/$rfdetrRev/rfdetr_graphB_fp16.tflite"
    sha256 = "ced9a6b29f8196c6d66c9864a11f4fd2d7e23bb5ab2d0d83f49101f85321fc86"
    fileName = "rfdetr_graphB_fp16.tflite"
    outputDir = layout.buildDirectory.dir("generated/models-rfdetr-b")
}

androidComponents {
    onVariants { v ->
        v.sources.assets?.addGeneratedSourceDirectory(fetchHandModel, FetchModel::outputDir)
        v.sources.assets?.addGeneratedSourceDirectory(fetchObjectModelA, FetchModel::outputDir)
        v.sources.assets?.addGeneratedSourceDirectory(fetchObjectModelB, FetchModel::outputDir)
    }
}

tasks.withType<Test>().configureEach {
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // CI : un test bloqué fait échouer la tâche en 30 min (au lieu des 6 h de GitHub) et le journal nomme le dernier test lancé
    if (System.getenv("CI") != null) {
        timeout.set(Duration.ofMinutes(30))
        testLogging { events("started", "failed") }
    }
}
