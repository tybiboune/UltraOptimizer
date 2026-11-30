plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core:ptpip"))
    testImplementation(kotlin("test"))
    testImplementation(libs.coroutines.test)
    testImplementation(project(":tools:simulator"))
}
