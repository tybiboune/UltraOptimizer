package dev.zremote.app

import android.app.Application

class ZRemoteApp : Application() {
    val session: CameraSession by lazy { CameraSession(this) }
}
