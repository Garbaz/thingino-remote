package io.github.garbaz.thinginoremote

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.open(this)
    }

    val controller by lazy { CameraController(this) }
}

val android.content.Context.controller get() = (applicationContext as App).controller
