plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core:ptp"))
    api(libs.coroutines.core)
    testImplementation(kotlin("test"))
}
