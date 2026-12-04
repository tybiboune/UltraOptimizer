package dev.zremote.app

import android.app.Application

class ZRemoteApp : Application() {
    val session: CameraSession by lazy { CameraSession(this) }

    /** Rapports de plantage locaux et taux de sessions sans plantage (critère de la bêta). */
    val crashReporter: CrashReporter by lazy {
        CrashReporter(
            java.io.File(filesDir, "diagnostic"),
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}",
        )
    }

    override fun onCreate() {
        super.onCreate()
        crashReporter.install()
        crashReporter.onAppStart()
    }
}
