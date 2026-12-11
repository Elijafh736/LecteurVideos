package com.capalot.videolist

class Palette(
    val bg: Int,
    val text: Int,
    val sub: Int,
    val card: Int,
    val accent: Int,
    val dark: Boolean,
    val bar: Int,
    val topBar: Int
)

object Themes {
    const val BLACK = "black"
    const val LIGHT = "light"
    const val RED = "red"

    val builtIn = listOf(BLACK to "Noir", LIGHT to "Clair", RED to "Rouge")

    fun swatch(id: String): Int = when (id) {
        LIGHT -> 0xFFE9E9E9.toInt()
        RED -> 0xFF5A1111.toInt()
        else -> 0xFF000000.toInt()
    }

    fun resolve(id: String): Palette = when {
        id == LIGHT -> Palette(
            0xFFF2F2F2.toInt(), 0xFF111111.toInt(), 0xFF6E6E6E.toInt(), 0xFFFFFFFF.toInt(),
            0xFF1F6FEB.toInt(), false, 0xFFFFFFFF.toInt(), 0xFFF2F2F2.toInt()
        )
        id == RED -> Palette(
            0xFF2A0707.toInt(), 0xFFFFFFFF.toInt(), 0xFFC9A0A0.toInt(), 0xFF3D1010.toInt(),
            0xFF5AA6FF.toInt(), true, 0xFF3A0D0D.toInt(), 0xFF2A0707.toInt()
        )
        id.startsWith("img:") -> Palette(
            0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFD0D0D0.toInt(), 0x99000000.toInt(),
            0xFF5AA6FF.toInt(), true, 0xB3000000.toInt(), 0x66000000.toInt()
        )
        else -> Palette(
            0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF9A9A9A.toInt(), 0xFF1C1C1C.toInt(),
            0xFF5AA6FF.toInt(), true, 0xFF141414.toInt(), 0xFF000000.toInt()
        )
    }
}
