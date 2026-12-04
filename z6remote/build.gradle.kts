plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.roborazzi) apply false
}

// Configuration commune des modules Kotlin/JVM (protocole, simulateur, banc).
subprojects {
    plugins.withId("org.jetbrains.kotlin.jvm") {
        // Bytecode Java 17 (compatible Android) quel que soit le JDK de compilation.
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            // Langue française pour les attentes historiques ; TrTest vérifie l'anglais explicitement
            systemProperty("user.language", "fr")
            systemProperty("user.country", "FR")
            testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }
}
