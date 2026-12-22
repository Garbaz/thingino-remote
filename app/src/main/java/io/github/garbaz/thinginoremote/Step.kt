package io.github.garbaz.thinginoremote

/** Motor steps per tap of an arrow, as the camera's web interface offers them. */
enum class Step(val steps: Int) {
    Fine(25),
    Medium(75),
    Coarse(200),
}
