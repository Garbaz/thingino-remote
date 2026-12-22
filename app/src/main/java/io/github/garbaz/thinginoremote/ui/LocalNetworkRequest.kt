package io.github.garbaz.thinginoremote.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.garbaz.thinginoremote.LocalNetwork
import io.github.garbaz.thinginoremote.controller

/**
 * Asks for the local network permission. Once the user has declined it twice, Android shows no prompt
 * any more, so the app's system settings are offered as well.
 */
@Composable
fun LocalNetworkRequest() {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        context.controller.onLocalNetworkAccess(it)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("No access to the local network", color = Color.White, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { request.launch(LocalNetwork.PERMISSION) }) { Text("Allow") }
            AppSettingsButton()
        }
    }
}

@Composable
fun AppSettingsButton() {
    val context = LocalContext.current
    OutlinedButton(onClick = {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        )
    }) { Text("App settings") }
}
