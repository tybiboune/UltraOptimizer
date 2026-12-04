plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:camera"))
    implementation(libs.serialization.json)
    implementation(libs.commons.net)
    implementation(libs.smbj)
    testImplementation(kotlin("test"))
    testImplementation(project(":tools:simulator"))
    testImplementation(libs.ftpserver)
}
