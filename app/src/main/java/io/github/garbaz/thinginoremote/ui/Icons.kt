package io.github.garbaz.thinginoremote.ui

import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.addPathNodes

/** Material's "arrow upward", which the core icon set lacks. */
val ArrowUpward = materialIcon("ArrowUpward") {
    materialPath {
        moveTo(4f, 12f)
        lineToRelative(1.41f, 1.41f)
        lineTo(11f, 7.83f)
        verticalLineTo(20f)
        horizontalLineToRelative(2f)
        verticalLineTo(7.83f)
        lineToRelative(5.58f, 5.59f)
        lineTo(20f, 12f)
        lineToRelative(-8f, -8f)
        close()
    }
}

/** Material's "link", which the core icon set lacks. */
val Link = materialIcon("Link") {
    addPath(
        addPathNodes(
            "M3.9,12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1-1.39 -3.1-3.1z" +
                "M8,13h8v-2H8v2zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5-2.24 5-5s-2.24-5 -5-5z",
        ),
        fill = SolidColor(Color.Black),
    )
}

/** Material's "download", which the core icon set lacks. */
val Download = materialIcon("Download") {
    materialPath {
        moveTo(19f, 9f)
        horizontalLineToRelative(-4f)
        verticalLineTo(3f)
        horizontalLineTo(9f)
        verticalLineToRelative(6f)
        horizontalLineTo(5f)
        lineToRelative(7f, 7f)
        lineToRelative(7f, -7f)
        close()
        moveTo(5f, 18f)
        verticalLineToRelative(2f)
        horizontalLineToRelative(14f)
        verticalLineToRelative(-2f)
        horizontalLineTo(5f)
        close()
    }
}

/** Material's "open with", arrows to all four sides: moving the camera. */
val OpenWith = materialIcon("OpenWith") {
    materialPath {
        moveTo(10f, 9f)
        horizontalLineToRelative(4f)
        verticalLineTo(6f)
        horizontalLineToRelative(3f)
        lineToRelative(-5f, -5f)
        lineToRelative(-5f, 5f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(3f)
        close()
        moveTo(9f, 10f)
        horizontalLineTo(6f)
        verticalLineTo(7f)
        lineToRelative(-5f, 5f)
        lineToRelative(5f, 5f)
        verticalLineToRelative(-3f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(-4f)
        close()
        moveTo(23f, 12f)
        lineToRelative(-5f, -5f)
        verticalLineToRelative(3f)
        horizontalLineToRelative(-3f)
        verticalLineToRelative(4f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(3f)
        lineToRelative(5f, -5f)
        close()
        moveTo(14f, 15f)
        horizontalLineToRelative(-4f)
        verticalLineToRelative(3f)
        horizontalLineTo(7f)
        lineToRelative(5f, 5f)
        lineToRelative(5f, -5f)
        horizontalLineToRelative(-3f)
        verticalLineToRelative(-3f)
        close()
    }
}
