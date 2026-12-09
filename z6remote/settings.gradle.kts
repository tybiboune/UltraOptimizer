// Miroir Maven Central facultatif (variable ZREMOTE_MAVEN_MIRROR), utile si Central limite le débit.
pluginManagement {
    repositories {
        System.getenv("ZREMOTE_MAVEN_MIRROR")?.let { maven(it) }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        System.getenv("ZREMOTE_MAVEN_MIRROR")?.let { maven(it) }
        google()
        mavenCentral()
    }
}

rootProject.name = "z6remote"

include(":core:ptp", ":core:ptpip", ":core:camera", ":core:studio", ":core:sony")
include(":tools:simulator", ":tools:bench")

// Le module Android n'est inclus que si un SDK est disponible : les modules JVM
// (protocole, simulateur, banc) restent compilables et testables sans SDK.
val sdkAvailable = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }
if (sdkAvailable) include(":app") else logger.lifecycle("Android SDK absent : module :app ignoré")
