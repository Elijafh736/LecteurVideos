package com.capalot.videolist

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    private fun int(k: String, d: Int) = sp.getInt(k, d)
    private fun setInt(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    private fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun setBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun str(k: String, d: String) = sp.getString(k, d) ?: d
    private fun setStr(k: String, v: String) = sp.edit().putString(k, v).apply()

    /** false = style A, true = style B (bascule globale de l'interface) */
    var styleB: Boolean
        get() = bool("styleB", false)
        set(v) = setBool("styleB", v)

    // ---------------------------------------------------------------- verre
    /** 0 = aucun, 1 = verre dépoli, 2 = liquid glass (l'ancien interrupteur "glass" donne 2) */
    var glassMode: Int
        get() = int("glassMode", if (bool("glass", false)) 2 else 0)
        set(v) = setInt("glassMode", v)

    var glassBlur: Int
        get() = int("glassBlur", 35)
        set(v) = setInt("glassBlur", v)

    var glassTint: Int
        get() = int("glassTint", 18)
        set(v) = setInt("glassTint", v)

    var glassRim: Int
        get() = int("glassRim", 80)
        set(v) = setInt("glassRim", v)

    var glassSat: Int
        get() = int("glassSat", 160)
        set(v) = setInt("glassSat", v)

    fun applyGlassPreset(mode: Int) {
        if (mode == 1) {
            glassBlur = 70; glassTint = 55; glassRim = 30; glassSat = 100
        } else {
            glassBlur = 35; glassTint = 18; glassRim = 80; glassSat = 160
        }
    }

    // ---------------------------------------------------------------- barre du bas
    /** largeur en dp, -1 = presque tout l'écran */
    var barW: Int
        get() = int("barW", -1)
        set(v) = setInt("barW", v)

    var barH: Int
        get() = int("barH", 56)
        set(v) = setInt("barH", v)

    /** rayon en dp ; 50 ou plus = forme ronde (limité à la moitié de la hauteur) */
    var barR: Int
        get() = int("barR", 28)
        set(v) = setInt("barR", v)

    var barOpacity: Int
        get() = int("barOpacity", 100)
        set(v) = setInt("barOpacity", v)

    var barBottom: Int
        get() = int("barBottom", 12)
        set(v) = setInt("barBottom", v)

    var autoHide: Boolean
        get() = bool("autoHide", false)
        set(v) = setBool("autoHide", v)

    fun resetBar() {
        sp.edit().remove("barW").remove("barH").remove("barR")
            .remove("barOpacity").remove("barBottom").apply()
    }

    // ---------------------------------------------------------------- apparence
    var blur: Int
        get() = int("blur", 30)
        set(v) = setInt("blur", v)

    /** assombrissement de l'image de fond, 0 à 90 % */
    var dim: Int
        get() = int("dim", 33)
        set(v) = setInt("dim", v)

    var theme: String
        get() = str("theme", Themes.BLACK)
        set(v) = setStr("theme", v)

    /** "default", "you" ou une couleur "#RRGGBB" */
    var accent: String
        get() = str("accent", "default")
        set(v) = setStr("accent", v)

    /** "auto", "list" ou "grid" */
    var viewMode: String
        get() = str("viewMode", "auto")
        set(v) = setStr("viewMode", v)

    var thumbR: Int
        get() = int("thumbR", 10)
        set(v) = setInt("thumbR", v)

    var swipe: Boolean
        get() = bool("swipe", true)
        set(v) = setBool("swipe", v)

    var sort: String
        get() = str("sort", "date")
        set(v) = setStr("sort", v)

    var imageThemes: List<String>
        get() = (sp.getString("imgs", "") ?: "").split(",").filter { it.isNotBlank() }
        set(v) { sp.edit().putString("imgs", v.joinToString(",")).apply() }

    fun isFav(path: String): Boolean = favs().contains(path)

    fun toggleFav(path: String) {
        val s = favs().toMutableSet()
        if (!s.add(path)) s.remove(path)
        sp.edit().putStringSet("favs", s).apply()
    }

    private fun favs(): Set<String> = (sp.getStringSet("favs", emptySet()) ?: emptySet()).toSet()
}
