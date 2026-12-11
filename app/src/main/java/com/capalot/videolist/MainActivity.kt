package com.capalot.videolist

import android.Manifest
import android.app.Dialog
import android.app.RecoverableSecurityException
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
import androidx.recyclerview.widget.ItemTouchHelper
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

    private var accentCustom = false
    private var contentLayer: View? = null
    private var topBarView: View? = null
    private var bottomBarView: View? = null
    private val glassViews = ArrayList<GlassView>()
    private var settingsScroll = 0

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

    /** fait suivre le verre pendant le défilement, et cache la barre si demandé */
    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
            invalidateGlass()
            if (prefs.autoHide) {
                if (dy > 6) setBarHidden(true) else if (dy < -6) setBarHidden(false)
            }
        }
    }

    // =====================================================================
    // Cycle de vie
    // =====================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        resolvePalette()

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

    /** couleur d'accent choisie par l'utilisateur, ou null pour garder celle du thème */
    private fun customAccent(dark: Boolean): Int? = when (prefs.accent) {
        "default" -> null
        "you" -> Themes.youAccent(this, dark)
        else -> Themes.parse(prefs.accent)
    }

    private fun resolvePalette() {
        val base = Themes.resolve(prefs.theme, this)
        val acc = customAccent(base.dark)
        accentCustom = acc != null || (prefs.theme == Themes.YOU && Themes.youAvailable())
        pal = if (acc != null) base.copy(accent = acc) else base
    }

    private fun applyTheme() {
        resolvePalette()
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

    private fun glassOn() = prefs.glassMode != 0

    /** barre du bas flottante : style A, ou style B avec verre */
    private fun floatingBar() = !prefs.styleB || glassOn()

    private fun screenWdp(): Int =
        (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()

    private fun barWidthPx(): Int {
        val maxDp = screenWdp() - 8
        val w = if (prefs.barW < 0) screenWdp() - 32 else prefs.barW
        return dp(w.coerceIn(140, maxDp))
    }

    private fun barHeightPx(): Int = dp(prefs.barH.coerceIn(40, 96))

    private fun barRadiusPx(): Int = minOf(dp(prefs.barR.coerceIn(0, 50)), barHeightPx() / 2)

    private fun topReserve(): Int =
        if (glassOn()) topInset + dp(8) + dp(48) + dp(8) else topInset + dp(52)

    private fun bottomReserve(): Int =
        if (floatingBar()) barHeightPx() + bottomInset + dp(prefs.barBottom) + dp(8)
        else dp(56) + bottomInset

    private fun render() {
        if (!::root.isInitialized) return
        root.removeAllViews()
        glassViews.clear()
        root.setBackgroundColor(pal.bg)

        val content = FrameLayout(this)
        content.setBackgroundColor(pal.bg)
        contentLayer = content
        addBackgroundImage(content)

        rowAdapter = null
        gridAdapter = null
        emptyView = null
        content.addView(buildPage(topReserve(), bottomReserve()), FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))

        val t = buildTopBar()
        val b = buildBottomBar()
        topBarView = t
        bottomBarView = b
        root.addView(t)
        root.addView(b)
        backCallback.isEnabled = openFolder != null
        scheduleGlassRefresh()
    }

    /** reconstruit seulement les deux barres, pour voir les réglages en direct */
    private fun rebuildBars() {
        if (!::root.isInitialized) return
        topBarView?.let { root.removeView(it) }
        bottomBarView?.let { root.removeView(it) }
        glassViews.clear()
        val t = buildTopBar()
        val b = buildBottomBar()
        topBarView = t
        bottomBarView = b
        root.addView(t)
        root.addView(b)
        scheduleGlassRefresh()
    }

    private fun invalidateGlass() {
        for (g in glassViews) g.invalidate()
    }

    /** les miniatures arrivent après coup : on redessine le verre un peu plus tard */
    private fun scheduleGlassRefresh() {
        if (!glassOn()) return
        root.postDelayed({ invalidateGlass() }, 350)
        root.postDelayed({ invalidateGlass() }, 900)
    }

    private fun setBarHidden(hidden: Boolean) {
        val bar = bottomBarView ?: return
        val away = (bar.height + dp(prefs.barBottom) + bottomInset + dp(16)).toFloat()
        bar.animate().translationY(if (hidden) away else 0f).setDuration(180)
            .setUpdateListener { invalidateGlass() }.start()
    }

    private fun addBackgroundImage(parent: FrameLayout) {
        val bmp = backgroundBitmap() ?: return
        parent.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(bmp)
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        val a = (prefs.dim.coerceIn(0, 90) * 255 / 100)
        parent.addView(View(this).apply { setBackgroundColor(Color.argb(a, 0, 0, 0)) },
            FrameLayout.LayoutParams(MATCH, MATCH))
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

    private fun newGlass(radiusPx: Float): View {
        val cfg = GlassCfg(
            liquid = prefs.glassMode == 2,
            blur = prefs.glassBlur,
            tint = prefs.glassTint,
            rim = prefs.glassRim,
            sat = prefs.glassSat,
            dark = pal.dark,
            radius = radiusPx,
            stroke = dp(1).toFloat()
        )
        val g = GlassView(this, contentLayer ?: root, cfg)
        glassViews.add(g)
        return g
    }

    private fun barColor(): Int {
        val a = (Color.alpha(pal.bar) * prefs.barOpacity.coerceIn(0, 100) / 100f).toInt()
        return ColorUtils.setAlphaComponent(pal.bar, a)
    }

    private fun onAccent(): Int =
        if (ColorUtils.calculateLuminance(pal.accent) > 0.45) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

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
            bar.setPadding(dp(8), 0, dp(8), 0)
            val frame = FrameLayout(this)
            frame.addView(newGlass(radius.toFloat()), FrameLayout.LayoutParams(MATCH, MATCH))
            frame.addView(bar, FrameLayout.LayoutParams(MATCH, MATCH))
            frame.layoutParams = FrameLayout.LayoutParams(MATCH, dp(48), Gravity.TOP).apply {
                setMargins(dp(12), topInset + dp(8), dp(12), 0)
            }
            return frame
        }
        bar.setBackgroundColor(pal.topBar)
        bar.setPadding(dp(8), topInset, dp(8), 0)
        bar.layoutParams = FrameLayout.LayoutParams(MATCH, dp(52) + topInset, Gravity.TOP)
        return bar
    }

    private fun buildBottomBar(): View {
        val floating = floatingBar()
        val dots = prefs.styleB && !floating
        val glass = glassOn()

        val barH = if (floating) barHeightPx() else dp(56)
        val barW = if (floating) barWidthPx() else MATCH
        val radius = if (floating) barRadiusPx() else 0

        // taille de la pastille de l'onglet actif
        val cellW = if (floating) barW / tabNames.size else 0
        val pillH = if (floating) (barH - dp(14)).coerceAtLeast(dp(26)) else dp(24) + dp(14)
        val pillW = if (floating) minOf(cellW - dp(6), (pillH * 1.45f).toInt()).coerceAtLeast(dp(30)) else dp(24) + dp(36)
        val pillR = if (floating) (radius - dp(7)).coerceIn(0, minOf(pillW, pillH) / 2) else dp(18)
        val padH = ((pillW - dp(24)) / 2).coerceAtLeast(0)
        val padV = ((pillH - dp(24)) / 2).coerceAtLeast(0)

        val row = LinearLayout(this).apply {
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
                    tab = i; openFolder = null; query = ""; searching = false; settingsScroll = 0; render()
                }
            }
            val activeColor = if (dots || accentCustom) pal.accent else pal.text
            val iv = ImageView(this).apply {
                setImageResource(tabIcons[i])
                contentDescription = tabNames[i]
                scaleType = ImageView.ScaleType.CENTER
                setColorFilter(if (selected) activeColor else pal.sub)
                setPadding(padH, padV, padH, padV)
                if (selected && !dots) {
                    val fill = ColorUtils.setAlphaComponent(activeColor, if (accentCustom) 0x40 else 0x30)
                    background = roundRect(fill, pillR)
                }
            }
            cell.addView(iv, LinearLayout.LayoutParams(pillW, pillH))
            if (dots) {
                val dot = View(this).apply {
                    background = roundRect(if (selected) pal.accent else Color.TRANSPARENT, dp(2))
                }
                cell.addView(dot, LinearLayout.LayoutParams(dp(4), dp(4)).apply { topMargin = dp(2) })
            }
            row.addView(cell)
        }

        val frame = FrameLayout(this)
        if (floating) {
            val bg: View = if (glass) {
                newGlass(radius.toFloat()).apply { alpha = prefs.barOpacity.coerceIn(0, 100) / 100f }
            } else {
                View(this).apply { background = roundRect(barColor(), radius, dp(1), 0x22888888) }
            }
            frame.addView(bg, FrameLayout.LayoutParams(MATCH, MATCH))
            frame.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
            frame.layoutParams = FrameLayout.LayoutParams(barW, barH, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = bottomInset + dp(prefs.barBottom)
            }
        } else {
            row.background = roundRect(pal.bar, 0)
            row.setPadding(0, 0, 0, bottomInset)
            frame.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
            frame.layoutParams = FrameLayout.LayoutParams(MATCH, dp(56) + bottomInset, Gravity.BOTTOM)
        }
        return frame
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

    private fun gridMode(): Boolean = when (prefs.viewMode) {
        "grid" -> true
        "list" -> false
        else -> tab == 2 && prefs.styleB
    }

    private fun buildPage(top: Int, bottom: Int): View = when {
        tab == 0 -> if (gridMode()) videoGridPage(top, bottom) else videoListPage(top, bottom)
        tab == 1 && openFolder != null -> if (gridMode()) videoGridPage(top, bottom) else videoListPage(top, bottom)
        tab == 1 -> foldersPage(top, bottom)
        tab == 2 -> if (gridMode()) videoGridPage(top, bottom) else videoListPage(top, bottom)
        else -> settingsPage(top, bottom)
    }

    private fun emptyText(): String =
        if (!hasPermission()) "Autorise l'accès aux vidéos pour voir la liste."
        else if (tab == 2) "Aucun favori. Maintiens une vidéo appuyée pour l'ajouter."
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

    private fun videoListPage(top: Int, bottom: Int): View {
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            clipToPadding = false
            setPadding(0, top + dp(4), 0, bottom)
            addOnScrollListener(scrollListener)
        }
        val adapter = VideoRowAdapter(this, pal, prefs, ::launchPlayer, ::showItemMenu)
        rv.adapter = adapter
        rowAdapter = adapter
        if (prefs.swipe) attachSwipe(rv, adapter)
        val page = wrapWithEmpty(rv)
        refreshList()
        return page
    }

    private fun videoGridPage(top: Int, bottom: Int): View {
        val rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            clipToPadding = false
            setPadding(dp(10), top + dp(4), dp(10), bottom)
            addOnScrollListener(scrollListener)
        }
        val adapter = VideoGridAdapter(this, pal, prefs, ::launchPlayer, ::showItemMenu)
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
            addOnScrollListener(scrollListener)
        }
        val frame = FrameLayout(this)
        frame.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        if (items.isEmpty()) {
            frame.addView(makeLabel(this, emptyText(), 15f, pal.sub, lines = 4).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply { setMargins(dp(32), 0, dp(32), 0) })
        }
        return frame
    }

    /** glisser vers la droite : favori. Vers la gauche : partager. */
    private fun attachSwipe(rv: RecyclerView, adapter: VideoRowAdapter) {
        val favIcon = ContextCompat.getDrawable(this, R.drawable.ic_heart_fill)!!.mutate().apply { setTint(Color.WHITE) }
        val shareIcon = ContextCompat.getDrawable(this, R.drawable.ic_share)!!.mutate().apply { setTint(Color.WHITE) }
        val paint = Paint()
        val size = dp(24)
        val cb = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(
                r: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun getSwipeThreshold(vh: RecyclerView.ViewHolder): Float = 0.35f

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                val item = adapter.itemAt(pos)
                if (item != null) {
                    if (direction == ItemTouchHelper.RIGHT) toggleFav(item) else shareVideo(item)
                }
                if (pos in 0 until adapter.itemCount) adapter.notifyItemChanged(pos)
            }

            override fun onChildDraw(
                c: Canvas, recyclerView: RecyclerView, vh: RecyclerView.ViewHolder,
                dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean
            ) {
                val v = vh.itemView
                if (dX != 0f) {
                    paint.color = if (dX > 0) 0xFFFF5A6E.toInt() else pal.accent
                    val top = v.top + (v.height - size) / 2
                    if (dX > 0) {
                        c.drawRect(v.left.toFloat(), v.top.toFloat(), v.left + dX, v.bottom.toFloat(), paint)
                        if (dX > dp(48)) {
                            favIcon.setBounds(v.left + dp(24), top, v.left + dp(24) + size, top + size)
                            favIcon.draw(c)
                        }
                    } else {
                        c.drawRect(v.right + dX, v.top.toFloat(), v.right.toFloat(), v.bottom.toFloat(), paint)
                        if (-dX > dp(48)) {
                            shareIcon.setBounds(v.right - dp(24) - size, top, v.right - dp(24), top + size)
                            shareIcon.draw(c)
                        }
                    }
                    v.setBackgroundColor(pal.bg or 0xFF000000.toInt())
                } else {
                    v.setBackgroundColor(Color.TRANSPARENT)
                }
                super.onChildDraw(c, recyclerView, vh, dX, dY, actionState, isCurrentlyActive)
            }
        }
        ItemTouchHelper(cb).attachToRecyclerView(rv)
    }

    // =====================================================================
    // Paramètres
    // =====================================================================

    private fun themeIds(): List<String> = Themes.builtIn().map { it.first } + prefs.imageThemes.map { "img:$it" }

    private fun themeName(id: String): String {
        Themes.builtIn().firstOrNull { it.first == id }?.let { return it.second }
        val idx = prefs.imageThemes.indexOf(id.removePrefix("img:"))
        return "Image " + (idx + 1)
    }

    private fun isImageTheme() = prefs.theme.startsWith("img:")

    private fun settingsPage(top: Int, bottom: Int): View {
        val b = prefs.styleB
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(if (b) dp(16) else 0, top + dp(4), if (b) dp(16) else 0, bottom)
        }
        col.addView(styleSelector())

        // ---- Thème et couleurs
        section(col, "Thème et couleurs")
        if (b) themeSwatches(col) else {
            put(col, settingRow("Thème", themeName(prefs.theme), null) { pickThemeDialog() })
            put(col, settingRow("Ajouter un thème", "Choisir une image de la galerie", null) { pickImage.launch("image/*") })
        }
        put(col, accentBlock())
        put(col, slider("Flou derrière le thème",
            if (!isImageTheme()) "Disponible avec un thème image." else null,
            prefs.blur, 0, 100, "%", isImageTheme(), true) { prefs.blur = it; render() })
        put(col, slider("Assombrir l'image",
            if (!isImageTheme()) "Disponible avec un thème image." else null,
            prefs.dim, 0, 90, "%", isImageTheme(), true) { prefs.dim = it; render() })
        if (isImageTheme()) {
            put(col, settingRow("Retirer ce thème", "Revenir au thème Noir", null) { removeCurrentTheme() })
        }

        // ---- Barre de navigation
        section(col, "Barre de navigation")
        if (!floatingBar()) {
            col.addView(makeLabel(this, "En style B sans verre, la barre reste classique, pleine largeur. " +
                "Ces réglages s'appliquent en style A ou quand le verre est activé.", 12f, pal.sub, lines = 5)
                .apply { setPadding(dp(if (b) 4 else 16), 0, dp(16), dp(8)) })
        }
        val shape = when {
            prefs.barR >= prefs.barH / 2 -> 0
            prefs.barR == 0 -> 2
            else -> 1
        }
        put(col, labeled("Forme", null, segmented(listOf("Ronde", "Arrondie", "Carrée"), shape) { i ->
            prefs.barR = when (i) { 0 -> 50; 1 -> 16; else -> 0 }
            render()
        }))
        val sw = screenWdp()
        put(col, slider("Largeur", null,
            (if (prefs.barW < 0) sw - 32 else prefs.barW).coerceIn(140, sw - 8), 140, sw - 8, " dp") {
            prefs.barW = it; rebuildBars()
        })
        put(col, slider("Hauteur", null, prefs.barH.coerceIn(40, 96), 40, 96, " dp") {
            prefs.barH = it; rebuildBars()
        })
        put(col, slider("Arrondi", "Au maximum, la barre devient ronde.", prefs.barR.coerceIn(0, 50), 0, 50, " dp") {
            prefs.barR = it; rebuildBars()
        })
        put(col, slider("Opacité", null, prefs.barOpacity.coerceIn(30, 100), 30, 100, "%") {
            prefs.barOpacity = it; rebuildBars()
        })
        put(col, slider("Distance du bas", null, prefs.barBottom.coerceIn(0, 48), 0, 48, " dp") {
            prefs.barBottom = it; rebuildBars()
        })
        put(col, switchRow("Masquer au défilement", "La barre se cache quand tu descends dans la liste.", prefs.autoHide) {
            prefs.autoHide = it
        })
        put(col, settingRow("Réinitialiser la barre", "Taille, forme, opacité et distance d'origine", null) {
            prefs.resetBar(); render()
        })

        // ---- Verre
        section(col, "Verre")
        put(col, labeled(
            "Effet de verre",
            "Verre : flou net et teinte mate. Liquid glass : flou léger, couleurs vives, bords lumineux. " +
                "S'applique aux barres du haut et du bas.",
            segmented(listOf("Aucun", "Verre", "Liquid glass"), prefs.glassMode) { i ->
                prefs.glassMode = i
                if (i > 0) prefs.applyGlassPreset(i)
                render()
            }))
        val on = glassOn()
        put(col, slider("Flou", null, prefs.glassBlur, 0, 100, "%", on) { prefs.glassBlur = it; rebuildBars() })
        put(col, slider("Teinte", null, prefs.glassTint, 0, 100, "%", on) { prefs.glassTint = it; rebuildBars() })
        put(col, slider("Éclat des bords", null, prefs.glassRim, 0, 100, "%", on) { prefs.glassRim = it; rebuildBars() })
        put(col, slider("Saturation", null, prefs.glassSat, 0, 250, "%", on) { prefs.glassSat = it; rebuildBars() })
        if (on) {
            put(col, settingRow("Valeurs d'origine du verre", "Remet les curseurs du mode choisi", null) {
                prefs.applyGlassPreset(prefs.glassMode); render()
            })
        }

        // ---- Affichage
        section(col, "Affichage")
        val modes = listOf("auto", "list", "grid")
        put(col, labeled("Vidéos", "Auto : liste, sauf les favoris en grille avec le style B.",
            segmented(listOf("Auto", "Liste", "Grille"), modes.indexOf(prefs.viewMode).coerceAtLeast(0)) { i ->
                prefs.viewMode = modes[i]; render()
            }))
        put(col, slider("Arrondi des vignettes", null, prefs.thumbR.coerceIn(0, 24), 0, 24, " dp", true, true) {
            prefs.thumbR = it; render()
        })
        put(col, switchRow("Balayage sur les vidéos", "Droite : favori. Gauche : partager.", prefs.swipe) {
            prefs.swipe = it; render()
        })
        put(col, settingRow("Actualiser", "Relire les vidéos du téléphone", null) { load() })

        return ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = false
            addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
            setOnScrollChangeListener { _, _, y, _, _ -> settingsScroll = y; invalidateGlass() }
            post { scrollTo(0, settingsScroll) }
        }
    }

    // ---------------------------------------------------------------- briques de réglages

    /** classique (style A) : ligne + séparateur. Style B : carte. */
    private fun put(col: LinearLayout, v: View) {
        if (prefs.styleB) col.addView(card(v)) else {
            col.addView(v)
            col.addView(divider())
        }
    }

    private fun section(col: LinearLayout, title: String) {
        col.addView(makeLabel(this, title, 13f, pal.accent, bold = true).apply {
            setPadding(dp(if (prefs.styleB) 4 else 16), dp(22), dp(16), dp(4))
        })
    }

    private fun labeled(title: String, sub: String?, content: View?): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        box.addView(makeLabel(this, title, 16f, pal.text, lines = 2))
        if (!sub.isNullOrEmpty()) box.addView(makeLabel(this, sub, 13f, pal.sub, lines = 5))
        if (content != null) box.addView(content, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        return box
    }

    private fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): View {
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundRect(pal.card, dp(14))
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        options.forEachIndexed { i, label ->
            val sel = i == selected
            val t = makeLabel(this, label, 14f, if (sel) onAccent() else pal.text, bold = sel).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
                if (sel) background = roundRect(pal.accent, dp(11))
                setOnClickListener { onSelect(i) }
            }
            seg.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        return seg
    }

    /**
     * Curseur avec la valeur affichée.
     * commitOnRelease = false : onChange est appelé pendant le glissement (aperçu en direct).
     * commitOnRelease = true  : onChange est appelé au relâchement (pour les réglages qui reconstruisent la page).
     */
    private fun slider(
        title: String, sub: String?, value: Int, min: Int, max: Int, unit: String,
        enabled: Boolean = true, commitOnRelease: Boolean = false, onChange: (Int) -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(6))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(makeLabel(this, title, 16f, pal.text), LinearLayout.LayoutParams(0, WRAP, 1f))
        val valueLabel = makeLabel(this, "$value$unit", 14f, pal.sub)
        head.addView(valueLabel)
        box.addView(head)
        if (!sub.isNullOrEmpty()) box.addView(makeLabel(this, sub, 13f, pal.sub, lines = 3))
        val sb = SeekBar(this).apply {
            this.min = min
            this.max = max
            progress = value.coerceIn(min, max)
            isEnabled = enabled
            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    valueLabel.text = "$p$unit"
                    if (fromUser && !commitOnRelease) onChange(p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    if (commitOnRelease) onChange(s?.progress ?: value)
                }
            })
        }
        box.addView(sb, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })
        return box
    }

    private fun switchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val sw = MaterialSwitch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        return settingRow(title, sub, sw, null)
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(ColorUtils.setAlphaComponent(pal.sub, 0x30))
        layoutParams = LinearLayout.LayoutParams(MATCH, 1).apply { setMargins(dp(16), 0, 0, 0) }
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

    private fun settingRow(title: String, sub: String?, trailing: View?, onClick: (() -> Unit)?): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(makeLabel(this, title, 16f, pal.text, lines = 2))
        if (!sub.isNullOrEmpty()) c.addView(makeLabel(this, sub, 13f, pal.sub, lines = 3))
        r.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (trailing != null) r.addView(trailing)
        if (onClick != null) {
            r.setBackgroundResource(selectableBg())
            r.setOnClickListener { onClick() }
        }
        return r
    }

    private fun styleSelector(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        wrap.addView(makeLabel(this, "Style de l'interface", 16f, pal.text, lines = 1))
        wrap.addView(segmented(listOf("Style A", "Style B"), if (prefs.styleB) 1 else 0) { i ->
            prefs.styleB = (i == 1); render()
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        wrap.addView(
            makeLabel(
                this,
                "A : barre flottante, dossiers en grille, favoris en liste.\nB : barre classique, dossiers en liste, favoris en grille.",
                12f, pal.sub, lines = 4
            ), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        return wrap
    }

    // ---------------------------------------------------------------- couleur d'accent

    private fun accentBlock(): View {
        val base = Themes.resolve(prefs.theme, this)
        val sub = if (Themes.youAvailable()) "Material You reprend les couleurs de ton fond d'écran."
        else "Material You demande Android 12 ou plus."
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        fun dot(id: String, color: Int, letter: String?) {
            val sel = prefs.accent == id
            val d = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (sel) setStroke(dp(3), pal.text) else setStroke(dp(1), 0x33888888)
                }
                contentDescription = if (letter == "A") "Accent du thème" else if (letter == "M") "Accent Material You" else "Accent $id"
                setOnClickListener { prefs.accent = id; applyTheme() }
            }
            if (letter != null) {
                val fg = if (ColorUtils.calculateLuminance(color) > 0.45) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
                d.addView(makeLabel(this, letter, 14f, fg, bold = true).apply { gravity = Gravity.CENTER },
                    FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
            }
            row.addView(d, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })
        }
        dot("default", base.accent, "A")
        Themes.youAccent(this, base.dark)?.let { dot("you", it, "M") }
        for (hex in Themes.accents) dot(hex, Color.parseColor(hex), null)
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        return labeled("Couleur d'accent", sub, scroll)
    }

    // ---------------------------------------------------------------- thèmes en pastilles (style B)

    private fun themeSwatches(col: LinearLayout) {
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
    }

    private fun themeSwatch(id: String): View {
        val selected = prefs.theme == id
        val color = Themes.swatch(this, id)
        val frame = FrameLayout(this).apply {
            background = roundRect(color, dp(14), if (selected) dp(2) else dp(1),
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
        val labelColor = if (!id.startsWith("img:") && ColorUtils.calculateLuminance(color) > 0.6) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        frame.addView(
            makeLabel(this, themeName(id), 12f, labelColor, bold = true),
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
        val wasFav = prefs.isFav(v.path)
        prefs.toggleFav(v.path)
        refreshList()
        toast(if (wasFav) "Retirée des favoris" else "Ajoutée aux favoris")
    }

    private fun shareVideo(v: VideoItem) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("video/*")
            .putExtra(Intent.EXTRA_STREAM, v.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(send, "Partager"))
        } catch (e: Exception) {
            toast("Partage impossible")
        }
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

    /** menu d'appui long : favori, partager, supprimer */
    private fun showItemMenu(item: VideoItem) {
        val fav = prefs.isFav(item.path)
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val solid = if (Color.alpha(pal.card) < 255) ColorUtils.compositeColors(pal.card, pal.bg or 0xFF000000.toInt()) else pal.card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(solid, dp(24), dp(1), 0x33888888)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        card.addView(makeLabel(this, item.name, 14f, pal.sub, lines = 2).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
        })

        fun entry(icon: Int, label: String, tint: Int, action: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                setBackgroundResource(selectableBg())
                setOnClickListener { d.dismiss(); action() }
            }
            r.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(tint)
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            r.addView(makeLabel(this, label, 16f, pal.text), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                marginStart = dp(16)
            })
            card.addView(r, LinearLayout.LayoutParams(MATCH, dp(54)))
        }

        entry(
            if (fav) R.drawable.ic_heart_fill else R.drawable.ic_heart,
            if (fav) "Retirer des favoris" else "Ajouter aux favoris",
            if (fav) 0xFFFF5A6E.toInt() else pal.text
        ) { toggleFav(item) }
        entry(R.drawable.ic_share, "Partager", pal.text) { shareVideo(item) }
        entry(R.drawable.ic_trash, "Supprimer", 0xFFFF6B6B.toInt()) { confirmDelete(item) }

        val holder = FrameLayout(this).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12) + bottomInset)
            addView(card, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        d.setContentView(holder)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(MATCH, WRAP)
        }
        d.show()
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
