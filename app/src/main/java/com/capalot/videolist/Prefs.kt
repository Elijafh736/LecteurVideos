package com.capalot.videolist

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** false = style A, true = style B (bascule globale de l'interface) */
    var styleB: Boolean
        get() = sp.getBoolean("styleB", false)
        set(v) { sp.edit().putBoolean("styleB", v).apply() }

    var glass: Boolean
        get() = sp.getBoolean("glass", false)
        set(v) { sp.edit().putBoolean("glass", v).apply() }

    var blur: Int
        get() = sp.getInt("blur", 30)
        set(v) { sp.edit().putInt("blur", v).apply() }

    var theme: String
        get() = sp.getString("theme", Themes.BLACK) ?: Themes.BLACK
        set(v) { sp.edit().putString("theme", v).apply() }

    var sort: String
        get() = sp.getString("sort", "date") ?: "date"
        set(v) { sp.edit().putString("sort", v).apply() }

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
