package io.github.garbaz.thinginoremote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.garbaz.thinginoremote.CameraController
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

/**
 * The page the screens besides the camera share; back (arrow, gesture or button) leaves it. [loading]
 * shows a bar under the title while the page waits for the camera; [navigation] is the arrow's icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    loading: Boolean = false,
    navigation: ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    snackbar: SnackbarHostState? = null,
    floatingButton: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    BackHandler(onBack = onBack)
    Scaffold(
        snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
        floatingActionButton = floatingButton,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(navigation, contentDescription = "Back")
                        }
                    },
                    actions = actions,
                )
                // Always there, so the content does not move when it shows.
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        content = content,
    )
}

/** Shows the controller's messages, such as failures, as snackbars. */
@Composable
fun rememberMessages(vm: CameraController): SnackbarHostState {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(snackbar) {
        // Taking a message clears it; a newer one replaces the one shown.
        snapshotFlow { vm.message }.filterNotNull().collectLatest {
            vm.message = null
            snackbar.showSnackbar(it)
        }
    }
    return snackbar
}

/** The horizontal margin of the pages' content: a list item's, so headings and fields line up with the lists. */
val PageMargin = 16.dp

@Composable
fun Section(title: String, modifier: Modifier = Modifier) {
    OneLine(
        title,
        modifier.padding(start = PageMargin, end = PageMargin, top = 24.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** Text that never wraps: what does not fit is cut off, so the layout stays as designed. */
@Composable
fun OneLine(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = Color.Unspecified,
) {
    Text(text, modifier, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
