package com.capalot.videolist

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.core.content.ContextCompat

data class Palette(
    val bg: Int,
    val text: Int,
    val sub: Int,
    val card: Int,
    val accent: Int,
    val dark: Boolean,
    val bar: Int,
    val topBar: Int
)

@SuppressLint("NewApi")
object Themes {
    const val BLACK = "black"
    const val LIGHT = "light"
    const val RED = "red"
    const val YOU = "you"

    /** Material You demande Android 12 ou plus */
    fun youAvailable(): Boolean = Build.VERSION.SDK_INT >= 31

    fun builtIn(): List<Pair<String, String>> {
        val l = mutableListOf(BLACK to "Noir", LIGHT to "Clair", RED to "Rouge")
        if (youAvailable()) l.add(YOU to "Material You")
        return l
    }

    /** couleurs d'accent proposées (hors "auto" et Material You) */
    val accents = listOf(
        "#FF5A6E", "#FFA040", "#F5D547", "#4CD08B",
        "#3DD6D0", "#5AA6FF", "#B388FF", "#FF6FB5"
    )

    private fun isNight(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun sys(ctx: Context, res: Int): Int = ContextCompat.getColor(ctx, res)

    /** couleur d'accent Material You, ou null avant Android 12 */
    fun youAccent(ctx: Context, dark: Boolean): Int? {
        if (!youAvailable()) return null
        return sys(ctx, if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
    }

    fun swatch(ctx: Context, id: String): Int = when (id) {
        LIGHT -> 0xFFE9E9E9.toInt()
        RED -> 0xFF5A1111.toInt()
        YOU -> if (youAvailable()) sys(ctx, android.R.color.system_accent1_500) else 0xFF3E91FF.toInt()
        else -> 0xFF000000.toInt()
    }

    fun resolve(id: String, ctx: Context): Palette = when {
        id == YOU && youAvailable() -> you(ctx)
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

    /** palette construite sur les couleurs système, clair ou sombre selon le téléphone */
    private fun you(ctx: Context): Palette {
        fun c(r: Int) = sys(ctx, r)
        return if (isNight(ctx)) Palette(
            bg = c(android.R.color.system_neutral1_900),
            text = c(android.R.color.system_neutral1_50),
            sub = c(android.R.color.system_neutral2_300),
            card = c(android.R.color.system_neutral1_800),
            accent = c(android.R.color.system_accent1_200),
            dark = true,
            bar = c(android.R.color.system_accent2_800),
            topBar = c(android.R.color.system_neutral1_900)
        ) else Palette(
            bg = c(android.R.color.system_neutral1_10),
            text = c(android.R.color.system_neutral1_900),
            sub = c(android.R.color.system_neutral2_600),
            card = c(android.R.color.system_accent2_50),
            accent = c(android.R.color.system_accent1_600),
            dark = false,
            bar = c(android.R.color.system_accent2_100),
            topBar = c(android.R.color.system_neutral1_10)
        )
    }

    fun parse(hex: String): Int? = try { Color.parseColor(hex) } catch (e: Exception) { null }
}
