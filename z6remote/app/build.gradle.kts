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
        versionCode = 19
        versionName = "0.15.0"
        // Dépôt public dont les « Releases » portent les APK (vérification de mise à jour dans l'app)
        buildConfigField("String", "UPDATE_REPO", "\"tybiboune/UltraOptimizer\"")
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
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Langues de l'application uniquement : pas d'interface mixte (bibliothèques traduites dans 80 langues)
    androidResources {
        localeFilters += listOf("en", "fr")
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
}

tasks.withType<Test>().configureEach {
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
