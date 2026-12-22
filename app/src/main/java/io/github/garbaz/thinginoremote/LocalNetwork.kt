package io.github.garbaz.thinginoremote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Android 17 blocks apps targeting it from the local network, where the camera is, unless the user
 * allows it (in the "Nearby devices" permission group). Earlier versions have no such permission.
 */
object LocalNetwork {
    const val PERMISSION = Manifest.permission.ACCESS_LOCAL_NETWORK

    val needsPermission get() = Build.VERSION.SDK_INT >= 37

    fun allowed(context: Context) =
        !needsPermission || context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}
