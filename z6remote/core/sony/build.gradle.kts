plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:ptpip"))
    api(libs.coroutines.core)
    api(libs.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(project(":core:camera"))
    testImplementation(libs.coroutines.test)
}
