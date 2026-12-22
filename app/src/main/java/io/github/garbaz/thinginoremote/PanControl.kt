package io.github.garbaz.thinginoremote

/** How the picture pans and tilts the camera. */
enum class PanControl {
    /** Arrows at its edges, each a step. */
    Arrows,

    /** An arrow drawn to where its middle should be; the camera moves there at once when the finger lifts. */
    Aim,

    /** The camera turns while a finger drags, in that direction and faster the further. */
    Joystick,
}
