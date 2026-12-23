package io.github.garbaz.thinginoremote.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import io.github.garbaz.thinginoremote.CameraController
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The [picture] just taken, to save or share. */
@Composable
fun SnapshotDialog(vm: CameraController, picture: File) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, picture) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(picture.path)?.asImageBitmap() }
    }
    Dialog(
        onDismissRequest = vm::closeSnapshot,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            image?.let { Image(it, contentDescription = "Snapshot", Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                RoundIcon(Icons.Default.Close, "Close", Modifier.align(Alignment.TopStart), onClick = vm::closeSnapshot)
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                ) {
                    RoundIcon(Download, "Save", onClick = vm::saveSnapshot)
                    RoundIcon(Icons.Default.Share, "Share") {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", picture)
                        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        // Lets the share sheet show the picture.
                        send.clipData = ClipData.newRawUri(null, uri)
                        context.startActivity(Intent.createChooser(send, null))
                    }
                }
            }
        }
    }
}
