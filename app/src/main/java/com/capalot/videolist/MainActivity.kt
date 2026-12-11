package com.capalot.videolist

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private companion object {
        const val SAMSUNG_PLAYER = "com.samsung.android.video"
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        var tab = 0
        var openFolder: String? = null
    }

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var pal: Palette
    private lateinit var root: FrameLayout

    private var videos: List<VideoItem> = emptyList()
    private var query = ""
    private var searching = false
    private var topInset = 0
    private var bottomInset = 0

    private var rowAdapter: VideoRowAdapter? = null
    private var gridAdapter: VideoGridAdapter? = null
    private var emptyView: TextView? = null

    private var pendingDelete: VideoItem? = null
    private var bgKey = ""
    private var bgBitmap: Bitmap? = null

    private val tabNames = listOf("Vidéos", "Dossiers", "Favoris", "Paramètres")
    private val tabIcons = listOf(R.drawable.ic_play, R.drawable.ic_folder, R.drawable.ic_heart, R.drawable.ic_settings)

    private val permission = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { load() }

    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            pendingDelete?.let { gone -> videos = videos.filter { it.path != gone.path } }
            refreshList()
            toast("Supprimée")
        }
        pendingDelete = null
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) addImageTheme(uri)
    }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            openFolder = null
            query = ""
            searching = false
            render()
        }
    }

    // =====================================================================
    // Cycle de vie
    // =====================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pal = Themes.resolve(prefs.theme)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        root = FrameLayout(this)
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, ins ->
            val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            if (b.top != topInset || b.bottom != bottomInset) {
                topInset = b.top
                bottomInset = b.bottom
                render()
            }
            WindowInsetsCompat.CONSUMED
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        applyTheme()
        if (hasPermission()) load() else permLauncher.launch(permission)
    }

    private fun applyTheme() {
        pal = Themes.resolve(prefs.theme)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !pal.dark
            isAppearanceLightNavigationBars = !pal.dark
        }
        render()
    }

    // =====================================================================
    // Données
    // =====================================================================

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun load() {
        if (!hasPermission()) { render(); return }
        io.execute {
            val list = queryMediaStore()
            runOnUiThread { videos = list; render() }
        }
    }

    private fun queryMediaStore(): List<VideoItem> {
        val list = ArrayList<VideoItem>()
        val proj = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED
        )
        contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, null, null,
            MediaStore.Video.Media.DATE_ADDED + " DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val path = c.getString(2) ?: continue
                list += VideoItem(
                    uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                    path = path,
                    name = c.getString(1) ?: File(path).name,
                    folder = File(path).parentFile?.name ?: "",
                    duration = c.getLong(3),
                    size = c.getLong(4),
                    dateAdded = c.getLong(5)
                )
            }
        }
        return list
    }

    private fun visible(): List<VideoItem> {
        val base = when {
            tab == 1 && openFolder != null -> videos.filter { it.folder == openFolder }
            tab == 2 -> videos.filter { prefs.isFav(it.path) }
            else -> videos
        }
        val filtered = base.filter {
            query.isBlank() || it.name.contains(query, true) || it.folder.contains(query, true)
        }
        return when (prefs.sort) {
            "name" -> filtered.sortedBy { it.name.lowercase() }
            "size" -> filtered.sortedByDescending { it.size }
            else -> filtered.sortedByDescending { it.dateAdded }
        }
    }

    private fun refreshList() {
        val list = visible()
        rowAdapter?.submit(list)
        gridAdapter?.submit(list)
        emptyView?.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    // =====================================================================
    // Rendu global
    // =====================================================================

    private fun glassOn() = prefs.glass

    private fun topReserve(): Int =
        if (glassOn()) topInset + dp(8) + dp(48) + dp(8) else topInset + dp(52)

    private fun bottomReserve(): Int =
        if (!prefs.styleB) dp(56) + bottomInset + dp(12) + dp(8)
        else if (glassOn()) dp(56) + bottomInset + dp(10) + dp(8)
        else dp(56) + bottomInset

    private fun render() {
        if (!::root.isInitialized) return
        root.removeAllViews()
        root.setBackgroundColor(pal.bg)
        addBackgroundImage()

        rowAdapter = null
        gridAdapter = null
        emptyView = null
        root.addView(buildPage(topReserve(), bottomReserve()), FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(buildTopBar())
        root.addView(buildBottomBar())
        backCallback.isEnabled = openFolder != null
    }

    private fun addBackgroundImage() {
        val bmp = backgroundBitmap() ?: return
        root.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(bmp)
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(View(this).apply { setBackgroundColor(0x55000000) }, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun backgroundBitmap(): Bitmap? {
        val id = prefs.theme
        if (!id.startsWith("img:")) return null
        val key = id + "#" + prefs.blur
        if (key == bgKey && bgBitmap != null) return bgBitmap
        val f = File(filesDir, id.removePrefix("img:"))
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        var s = 1
        while (bounds.outWidth / s > 1600 || bounds.outHeight / s > 1600) s *= 2
        val bmp = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
            ?: return null
        val level = prefs.blur
        val out = if (level > 0) {
            val k = (1f - level * 0.0095f).coerceAtLeast(0.05f)
            Bitmap.createScaledBitmap(
                bmp, (bmp.width * k).toInt().coerceAtLeast(8), (bmp.height * k).toInt().coerceAtLeast(8), true
            )
        } else bmp
        bgKey = key
        bgBitmap = out
        return out
    }

    // =====================================================================
    // Barres (verre / normal, style A / style B)
    // =====================================================================

    private fun glassDrawable(radius: Int): GradientDrawable {
        val b = prefs.styleB
        val tint = if (pal.dark) (if (b) 0x80141414.toInt() else 0x24FFFFFF) else (if (b) 0xB3FFFFFF.toInt() else 0x66FFFFFF)
        val stroke = if (pal.dark) (if (b) 0xB3FFFFFF.toInt() else 0x50FFFFFF) else (if (b) 0x66000000 else 0x33000000)
        return roundRect(tint, radius, dp(1), stroke)
    }

    private fun iconButton(res: Int, desc: String, onClick: (View) -> Unit): ImageView =
        ImageView(this).apply {
            setImageResource(res)
            setColorFilter(pal.text)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            contentDescription = desc
            setBackgroundResource(selectableBg())
            setOnClickListener { onClick(it) }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }

    private fun buildTopBar(): View {
        val glass = glassOn()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val folder = openFolder
        val canSearch = tab == 0 || tab == 2 || (tab == 1 && folder != null)
        val canSort = canSearch

        if (folder != null) {
            bar.addView(iconButton(R.drawable.ic_back, "Retour") {
                openFolder = null; query = ""; searching = false; render()
            })
        }

        if (searching && canSearch) {
            val et = EditText(this).apply {
                hint = "Rechercher"
                setHintTextColor(pal.sub)
                setTextColor(pal.text)
                textSize = 16f
                background = null
                isSingleLine = true
                setText(query)
                setSelection(query.length)
                doAfterTextChanged { query = it?.toString().orEmpty(); refreshList() }
            }
            bar.addView(et, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) })
            et.post {
                et.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0)
            }
        } else {
            val title = makeLabel(this, folder ?: tabNames[tab], if (glass) 18f else 22f, pal.text, bold = true)
            bar.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(if (folder != null) 8 else 12) })
        }

        if (canSearch) {
            bar.addView(iconButton(if (searching) R.drawable.ic_close else R.drawable.ic_search,
                if (searching) "Fermer la recherche" else "Rechercher") {
                searching = !searching
                if (!searching) query = ""
                render()
            })
        }
        if (canSort) {
            bar.addView(iconButton(R.drawable.ic_sort, "Trier") { showSortMenu(it) })
        }

        if (glass) {
            val radius = if (prefs.styleB) dp(14) else dp(24)
            bar.background = glassDrawable(radius)
            bar.setPadding(dp(8), 0, dp(8), 0)
            bar.layoutParams = FrameLayout.LayoutParams(MATCH, dp(48), Gravity.TOP).apply {
                setMargins(dp(12), topInset + dp(8), dp(12), 0)
            }
        } else {
            bar.setBackgroundColor(pal.topBar)
            bar.setPadding(dp(8), topInset, dp(8), 0)
            bar.layoutParams = FrameLayout.LayoutParams(MATCH, dp(52) + topInset, Gravity.TOP)
        }
        return bar
    }

    private fun buildBottomBar(): View {
        val b = prefs.styleB
        val glass = glassOn()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (i in tabNames.indices) {
            val selected = i == tab
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, MATCH, 1f)
                setOnClickListener {
                    tab = i; openFolder = null; query = ""; searching = false; render()
                }
            }
            val iv = ImageView(this).apply {
                setImageResource(tabIcons[i])
                contentDescription = tabNames[i]
                setColorFilter(if (selected) (if (b) pal.accent else pal.text) else pal.sub)
                if (!b && selected) {
                    setPadding(dp(18), dp(7), dp(18), dp(7))
                    background = roundRect(ColorUtils.setAlphaComponent(pal.text, 0x30), dp(18))
                } else {
                    setPadding(dp(18), dp(7), dp(18), dp(7))
                }
            }
            cell.addView(iv, LinearLayout.LayoutParams(dp(24) + dp(36), dp(24) + dp(14)))
            if (b) {
                val dot = View(this).apply {
                    background = roundRect(if (selected) pal.accent else Color.TRANSPARENT, dp(2))
                }
                cell.addView(dot, LinearLayout.LayoutParams(dp(4), dp(4)).apply { topMargin = dp(2) })
            }
            bar.addView(cell)
        }

        if (!b) {
            bar.background = if (glass) glassDrawable(dp(28))
            else roundRect(pal.bar, dp(28), dp(1), 0x22888888)
            bar.layoutParams = FrameLayout.LayoutParams(MATCH, dp(56), Gravity.BOTTOM).apply {
                setMargins(dp(16), 0, dp(16), bottomInset + dp(12))
            }
        } else if (glass) {
            bar.background = glassDrawable(dp(14))
            bar.layoutParams = FrameLayout.LayoutParams(MATCH, dp(56), Gravity.BOTTOM).apply {
                setMargins(dp(10), 0, dp(10), bottomInset + dp(10))
            }
        } else {
            bar.background = roundRect(pal.bar, 0)
            bar.setPadding(0, 0, 0, bottomInset)
            bar.layoutParams = FrameLayout.LayoutParams(MATCH, dp(56) + bottomInset, Gravity.BOTTOM)
        }
        return bar
    }

    private fun showSortMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Date")
            menu.add("Nom")
            menu.add("Taille")
            setOnMenuItemClickListener {
                prefs.sort = when (it.title.toString()) {
                    "Nom" -> "name"
                    "Taille" -> "size"
                    else -> "date"
                }
                refreshList()
                true
            }
            show()
        }
    }

    // =====================================================================
    // Pages
    // =====================================================================

    private fun buildPage(top: Int, bottom: Int): View = when {
        tab == 0 -> videoListPage(top, bottom, withHeartHeader = false)
        tab == 1 && openFolder != null -> videoListPage(top, bottom, false)
        tab == 1 -> foldersPage(top, bottom)
        tab == 2 -> if (prefs.styleB) videoGridPage(top, bottom) else videoListPage(top, bottom, true)
        else -> settingsPage(top, bottom)
    }

    private fun emptyText(): String =
        if (!hasPermission()) "Autorise l'accès aux vidéos pour voir la liste."
        else if (tab == 2) "Aucun favori. Touche le cœur d'une vidéo pour l'ajouter."
        else "Aucune vidéo."

    private fun wrapWithEmpty(rv: RecyclerView): View {
        val frame = FrameLayout(this)
        frame.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        val empty = makeLabel(this, emptyText(), 15f, pal.sub, lines = 4).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        frame.addView(empty, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply {
            setMargins(dp(32), 0, dp(32), 0)
        })
        emptyView = empty
        return frame
    }

    @Suppress("UNUSED_PARAMETER")
    private fun videoListPage(top: Int, bottom: Int, withHeartHeader: Boolean): View {
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            clipToPadding = false
            setPadding(0, top + dp(4), 0, bottom)
        }
        val adapter = VideoRowAdapter(this, pal, prefs, ::launchPlayer, ::showItemMenu, ::toggleFav)
        rv.adapter = adapter
        rowAdapter = adapter
        val page = wrapWithEmpty(rv)
        refreshList()
        return page
    }

    private fun videoGridPage(top: Int, bottom: Int): View {
        val rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            clipToPadding = false
            setPadding(dp(10), top + dp(4), dp(10), bottom)
        }
        val adapter = VideoGridAdapter(this, pal, prefs, ::launchPlayer, ::showItemMenu, ::toggleFav)
        rv.adapter = adapter
        gridAdapter = adapter
        val page = wrapWithEmpty(rv)
        refreshList()
        return page
    }

    private fun foldersPage(top: Int, bottom: Int): View {
        val groups = videos.groupBy { it.folder }
        val items = groups.map { (name, list) ->
            FolderItem(name, list.size, list.maxByOrNull { it.dateAdded }?.uri)
        }.sortedByDescending { it.count }
        val grid = !prefs.styleB
        val rv = RecyclerView(this).apply {
            layoutManager = if (grid) GridLayoutManager(this@MainActivity, 2) else LinearLayoutManager(this@MainActivity)
            clipToPadding = false
            setPadding(if (grid) dp(10) else 0, top + dp(4), if (grid) dp(10) else 0, bottom)
            adapter = FolderAdapter(this@MainActivity, pal, grid, items) { f ->
                openFolder = f.name; query = ""; searching = false; render()
            }
        }
        val frame = FrameLayout(this)
        frame.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        if (items.isEmpty()) {
            frame.addView(makeLabel(this, emptyText(), 15f, pal.sub, lines = 4).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply { setMargins(dp(32), 0, dp(32), 0) })
        }
        return frame
    }

    // =====================================================================
    // Paramètres
    // =====================================================================

    private fun themeIds(): List<String> = Themes.builtIn.map { it.first } + prefs.imageThemes.map { "img:$it" }

    private fun themeName(id: String): String {
        Themes.builtIn.firstOrNull { it.first == id }?.let { return it.second }
        val idx = prefs.imageThemes.indexOf(id.removePrefix("img:"))
        return "Image " + (idx + 1)
    }

    private fun settingsPage(top: Int, bottom: Int): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (prefs.styleB) dp(16) else 0, top + dp(4), if (prefs.styleB) dp(16) else 0, bottom)
        }
        col.addView(styleSelector())
        if (prefs.styleB) settingsB(col) else settingsA(col)
        return ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = false
            addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        }
    }

    private fun styleSelector(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        wrap.addView(makeLabel(this, "Style de l'interface", 16f, pal.text, lines = 1))
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundRect(pal.card, dp(14))
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        listOf("Style A", "Style B").forEachIndexed { i, label ->
            val sel = (i == 1) == prefs.styleB
            val t = makeLabel(this, label, 15f, if (sel) (if (pal.dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()) else pal.text, bold = sel).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                if (sel) background = roundRect(pal.accent, dp(11))
                setOnClickListener { prefs.styleB = (i == 1); render() }
            }
            seg.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        wrap.addView(seg, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        wrap.addView(
            makeLabel(
                this,
                "A : barre flottante, dossiers en grille, favoris en liste, verre clair.\nB : barre classique, dossiers en liste, favoris en grille, verre dense.",
                12f, pal.sub, lines = 4
            ), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        return wrap
    }

    private fun settingRow(title: String, sub: String?, trailing: View?, onClick: (() -> Unit)?): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(makeLabel(this, title, 16f, pal.text, lines = 2))
        if (!sub.isNullOrEmpty()) c.addView(makeLabel(this, sub, 13f, pal.sub, lines = 2))
        r.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (trailing != null) r.addView(trailing)
        if (onClick != null) {
            r.setBackgroundResource(selectableBg())
            r.setOnClickListener { onClick() }
        }
        return r
    }

    private fun glassSwitch(): MaterialSwitch = MaterialSwitch(this).apply {
        isChecked = prefs.glass
        setOnCheckedChangeListener { _, v -> prefs.glass = v; render() }
    }

    private fun isImageTheme() = prefs.theme.startsWith("img:")

    private fun blurSeek(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        box.addView(makeLabel(this, "Flou derrière le thème", 16f, pal.text))
        if (!isImageTheme()) {
            box.addView(makeLabel(this, "Disponible avec un thème image.", 13f, pal.sub, lines = 2))
        }
        val sb = SeekBar(this).apply {
            max = 100
            progress = prefs.blur
            isEnabled = isImageTheme()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {}
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    prefs.blur = s?.progress ?: 0
                    render()
                }
            })
        }
        box.addView(sb, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        return box
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(ColorUtils.setAlphaComponent(pal.sub, 0x30))
        layoutParams = LinearLayout.LayoutParams(MATCH, 1).apply { setMargins(dp(16), 0, 0, 0) }
    }

    private fun settingsA(col: LinearLayout) {
        col.addView(settingRow("Thème", themeName(prefs.theme), null) { pickThemeDialog() })
        col.addView(divider())
        col.addView(settingRow("Ajouter un thème", "Choisir une image de la galerie", null) { pickImage.launch("image/*") })
        col.addView(divider())
        col.addView(blurSeek())
        col.addView(divider())
        col.addView(settingRow("Liquid glass", "Verre sur toutes les barres", glassSwitch(), null))
        col.addView(divider())
        if (isImageTheme()) {
            col.addView(settingRow("Retirer ce thème", "Revenir au thème Noir", null) { removeCurrentTheme() })
            col.addView(divider())
        }
        col.addView(settingRow("Actualiser", "Relire les vidéos du téléphone", null) { load() })
    }

    private fun card(view: View): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(pal.card, dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) }
        }
        c.addView(view)
        return c
    }

    private fun settingsB(col: LinearLayout) {
        col.addView(makeLabel(this, "Thèmes", 13f, pal.sub).apply { setPadding(dp(4), dp(4), 0, dp(6)) })
        val cells = ArrayList<View>()
        for (id in themeIds()) cells.add(themeSwatch(id))
        cells.add(addSwatch())
        var i = 0
        while (i < cells.size) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(cells[i], LinearLayout.LayoutParams(0, dp(76), 1f).apply { setMargins(0, 0, dp(5), dp(10)) })
            if (i + 1 < cells.size) {
                line.addView(cells[i + 1], LinearLayout.LayoutParams(0, dp(76), 1f).apply { setMargins(dp(5), 0, 0, dp(10)) })
            } else {
                line.addView(View(this), LinearLayout.LayoutParams(0, dp(76), 1f))
            }
            col.addView(line)
            i += 2
        }
        col.addView(card(blurSeek()))
        col.addView(card(settingRow("Liquid glass", "Verre sur toutes les barres", glassSwitch(), null)))
        if (isImageTheme()) {
            col.addView(card(settingRow("Retirer ce thème", "Revenir au thème Noir", null) { removeCurrentTheme() }))
        }
        col.addView(card(settingRow("Actualiser", "Relire les vidéos du téléphone", null) { load() }))
    }

    private fun themeSwatch(id: String): View {
        val selected = prefs.theme == id
        val frame = FrameLayout(this).apply {
            background = roundRect(Themes.swatch(id), dp(14), if (selected) dp(2) else dp(1),
                if (selected) pal.accent else 0x33888888)
            setOnClickListener { prefs.theme = id; applyTheme() }
        }
        if (id.startsWith("img:")) {
            val f = File(filesDir, id.removePrefix("img:"))
            val bmp = if (f.exists()) BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = 8 }) else null
            if (bmp != null) {
                frame.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(bmp)
                    roundCorners(dp(14).toFloat())
                }, FrameLayout.LayoutParams(MATCH, MATCH))
            }
        }
        val light = id == Themes.LIGHT
        frame.addView(
            makeLabel(this, themeName(id), 12f, if (light) 0xFF111111.toInt() else 0xFFFFFFFF.toInt(), bold = true),
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(10), 0, 0, dp(8)) }
        )
        return frame
    }

    private fun addSwatch(): View = FrameLayout(this).apply {
        background = roundRect(pal.card, dp(14), dp(1), 0x33888888)
        contentDescription = "Ajouter un thème"
        setOnClickListener { pickImage.launch("image/*") }
        addView(ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_add)
            setColorFilter(pal.text)
        }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
    }

    private fun pickThemeDialog() {
        val ids = themeIds()
        val names = ids.map { themeName(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Thème")
            .setSingleChoiceItems(names, ids.indexOf(prefs.theme)) { d, which ->
                prefs.theme = ids[which]
                d.dismiss()
                applyTheme()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun addImageTheme(uri: Uri) {
        io.execute {
            val name = "theme_" + System.currentTimeMillis() + ".jpg"
            val ok = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    File(filesDir, name).outputStream().use { input.copyTo(it) }
                }
                true
            } catch (e: Exception) { false }
            runOnUiThread {
                if (ok) {
                    prefs.imageThemes = prefs.imageThemes + name
                    prefs.theme = "img:$name"
                    applyTheme()
                } else toast("Image impossible à lire")
            }
        }
    }

    private fun removeCurrentTheme() {
        val id = prefs.theme
        if (!id.startsWith("img:")) return
        val name = id.removePrefix("img:")
        File(filesDir, name).delete()
        prefs.imageThemes = prefs.imageThemes - name
        prefs.theme = Themes.BLACK
        bgKey = ""
        applyTheme()
    }

    // =====================================================================
    // Actions sur les vidéos
    // =====================================================================

    private fun toggleFav(v: VideoItem) {
        prefs.toggleFav(v.path)
        refreshList()
    }

    private fun launchPlayer(item: VideoItem) {
        fun intent() = Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent().setPackage(SAMSUNG_PLAYER))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent.createChooser(intent(), "Ouvrir avec"))
        }
    }

    private fun showItemMenu(item: VideoItem) {
        val fav = prefs.isFav(item.path)
        val labels = arrayOf(if (fav) "Retirer des favoris" else "Ajouter aux favoris", "Supprimer")
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(labels) { _, which ->
                if (which == 0) toggleFav(item) else confirmDelete(item)
            }
            .show()
    }

    private fun confirmDelete(item: VideoItem) {
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setMessage("Supprimer cette vidéo ?")
            .setPositiveButton("Supprimer") { _, _ -> delete(item) }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun delete(item: VideoItem) {
        pendingDelete = item
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val sender = MediaStore.createDeleteRequest(contentResolver, listOf(item.uri)).intentSender
                deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
            } else {
                if (contentResolver.delete(item.uri, null, null) > 0) {
                    videos = videos.filter { it.path != item.path }
                    refreshList()
                    toast("Supprimée")
                }
                pendingDelete = null
            }
        } catch (e: RecoverableSecurityException) {
            deleteLauncher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
        } catch (e: Exception) {
            pendingDelete = null
            toast("Suppression impossible")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
