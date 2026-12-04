plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    implementation(project(":core:ptpip"))
}

application {
    mainClass.set("dev.zremote.sim.MainKt")
    applicationDefaultJvmArgs = listOf("-Dstdout.encoding=UTF-8")
}
