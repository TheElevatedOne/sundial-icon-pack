package red.elevated.sundial.engine

/** The icon of the pack if the app gives none: four tiles, like a small start screen. */
internal object OwnIcon {

    private const val BLUE = 0xFF3D6FE0.toInt()
    private const val CIRCLE = "M1040,158a882,882 0 1 0 1,0z"

    // One tile of 340 with round corners, from its top left corner on
    private const val TILE = "m80 0l180 0c44 0 80 36 80 80l0 180c0 44-36 80-80 80l-180 0c-44 0-80-36-80-80l0-180c0-44 36-80 80-80z"

    // The outline that a tile draws to the bottom right
    private const val TILE_SHADOW = "m317 23l468 468l-294 294l-468-468z"

    private fun tiles(shape: String) =
        listOf(660 to 660, 1080 to 660, 660 to 1080, 1080 to 1080).joinToString("") { (x, y) -> "M$x,$y$shape" }

    val plain: SourceIcon by lazy {
        SourceIcon(
            "ic_launcher", intArrayOf(BLUE),
            listOf(
                Layer(Role.GROUND, CIRCLE, Paint.Flat(BLUE)),
                Layer(Role.SHADOW, tiles(TILE_SHADOW), Paint.Flat(0)),
                Layer(Role.LOGO, tiles(TILE), Paint.Flat(WHITE)),
            ),
        )
    }
}
