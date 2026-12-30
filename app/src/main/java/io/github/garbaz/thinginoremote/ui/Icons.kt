package io.github.garbaz.thinginoremote.ui

import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group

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
val Link = pathIcon(
    "Link",
    "M3.9,12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1-1.39 -3.1-3.1z" +
        "M8,13h8v-2H8v2zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5-2.24 5-5s-2.24-5 -5-5z",
)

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

/** Material's "wallpaper", a scene within the corners of a frame, which the core icon set lacks. */
val Framing = pathIcon(
    "Framing",
    "M4 5c0-.55.45-1 1-1h5c.55 0 1-.45 1-1s-.45-1-1-1H4c-1.1 0-2 .9-2 2v6c0 .55.45 1 1 1s1-.45 1-1V5z" +
        "m5.61 8.49l-2.96 3.7c-.26.33-.03.81.39.81H17c.41 0 .65-.47.4-.8l-2-2.67c-.2-.27-.6-.27-.8 0l-1.63 2.18" +
        "-2.58-3.22c-.2-.25-.58-.25-.78 0zM17 8.5c0-.83-.67-1.5-1.5-1.5S14 7.67 14 8.5s.67 1.5 1.5 1.5S17 9.33 17 8.5z" +
        "M20 2h-6c-.55 0-1 .45-1 1s.45 1 1 1h5c.55 0 1 .45 1 1v5c0 .55.45 1 1 1s1-.45 1-1V4c0-1.1-.9-2-2-2z" +
        "m0 17c0 .55-.45 1-1 1h-5c-.55 0-1 .45-1 1s.45 1 1 1h6c1.1 0 2-.9 2-2v-6c0-.55-.45-1-1-1s-1 .45-1 1v5z" +
        "M3 13c-.55 0-1 .45-1 1v6c0 1.1.9 2 2 2h6c.55 0 1-.45 1-1s-.45-1-1-1H5c-.55 0-1-.45-1-1v-5c0-.55-.45-1-1-1z",
)

/** Material's "photo_camera", which the core icon set lacks. */
val PhotoCamera = pathIcon(
    "PhotoCamera",
    "M12,8.8a3.2,3.2 0,1 1,0 6.4a3.2,3.2 0,1 1,0 -6.4z" +
        "M9,2L7.17,4H4c-1.1,0-2,0.9-2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2-0.9 2-2V6c0-1.1-0.9-2-2-2h-3.17L15,2H9z" +
        "M12,17c-2.76,0-5-2.24-5-5s2.24-5 5-5 5,2.24 5,5-2.24,5-5,5z",
)

/** Material's "checklist", which the core icon set lacks: choosing several. */
val Checklist = pathIcon(
    "Checklist",
    "M22,7h-9v2h9V7zM22,15h-9v2h9V15zM5.54,11L2,7.46l1.41,-1.41l2.12,2.12l4.24,-4.24l1.41,1.41L5.54,11z" +
        "M5.54,19L2,15.46l1.41,-1.41l2.12,2.12l4.24,-4.24l1.41,1.41L5.54,19z",
)

/** Material's "select_all", which the core icon set lacks. */
val SelectAll = pathIcon(
    "SelectAll",
    "M3,5h2L5,3c-1.1,0 -2,0.9 -2,2zM3,13h2v-2L3,11v2zM7,21h2v-2L7,19v2zM3,9h2L5,7L3,7v2zM13,3h-2v2h2L13,3z" +
        "M19,3v2h2c0,-1.1 -0.9,-2 -2,-2zM5,21v-2L3,19c0,1.1 0.9,2 2,2zM3,17h2v-2L3,15v2zM9,3L7,3v2h2L9,3z" +
        "M11,21h2v-2h-2v2zM19,13h2v-2h-2v2zM19,21c1.1,0 2,-0.9 2,-2h-2v2zM19,9h2L21,7h-2v2zM19,17h2v-2h-2v2z" +
        "M15,21h2v-2h-2v2zM15,5h2L17,3h-2v2zM7,17h10L17,7L7,7v10zM9,9h6v6L9,15L9,9z",
)

/** Material Symbols' "cell merge": two pieces pushed together. Symbols are drawn on 960 units, from -960 up to 0. */
val Join = materialIcon("Join") {
    group(scaleX = 24f / 960, scaleY = 24f / 960, translationY = 24f) {
        addPath(
            addPathNodes(
                "M120-120v-240h80v160h160v80H120Zm480 0v-80h160v-160h80v240H600ZM287-327l-57-56 57-57H80v-80h207l-57-57 57-56 " +
                    "153 153-153 153Zm386 0L520-480l153-153 57 56-57 57h207v80H673l57 57-57 56ZM120-600v-240h240v80H200v160h-80Z" +
                    "m640 0v-160H600v-80h240v240h-80Z",
            ),
            fill = SolidColor(Color.Black),
        )
    }
}

private fun pathIcon(name: String, path: String) =
    materialIcon(name) { addPath(addPathNodes(path), fill = SolidColor(Color.Black)) }
