package io.github.garbaz.thinginoremote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.garbaz.thinginoremote.ui.CameraScreen
import io.github.garbaz.thinginoremote.ui.RecordingsScreen
import io.github.garbaz.thinginoremote.ui.SettingsScreen

enum class Screen { Camera, Recordings, Settings }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val vm = controller
                // Without a camera to talk to, the app starts in the settings.
                var screen by rememberSaveable {
                    mutableStateOf(if (vm.connection == Connection.NotConfigured) Screen.Settings else Screen.Camera)
                }
                BackHandler(screen != Screen.Camera) { screen = Screen.Camera }
                when (screen) {
                    Screen.Camera -> CameraScreen(
                        vm,
                        onRecordings = { screen = Screen.Recordings },
                        onSettings = { screen = Screen.Settings },
                    )
                    Screen.Recordings -> RecordingsScreen(vm, onBack = { screen = Screen.Camera })
                    Screen.Settings -> SettingsScreen(vm, onBack = { screen = Screen.Camera })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Also after the user changed it in the system settings.
        controller.onLocalNetworkAccess(LocalNetwork.allowed(this))
        controller.setUiVisible(true)
    }

    override fun onStop() {
        controller.setUiVisible(false)
        super.onStop()
    }
}
