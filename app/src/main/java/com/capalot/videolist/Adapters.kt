package com.capalot.videolist

import android.content.Context
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.text.format.Formatter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import java.util.Locale

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.selectableBg(): Int {
    val tv = TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
    return tv.resourceId
}

fun View.roundCorners(radius: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }
    clipToOutline = true
}

fun roundRect(color: Int, radius: Int, strokeW: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        if (strokeW > 0) setStroke(strokeW, strokeColor)
    }

fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
    else String.format(Locale.US, "%02d:%02d", m, sec)
}

fun makeLabel(ctx: Context, text: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1): TextView =
    TextView(ctx).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

fun bindHeart(iv: ImageView, fav: Boolean, subColor: Int) {
    iv.setImageResource(if (fav) R.drawable.ic_heart_fill else R.drawable.ic_heart)
    iv.setColorFilter(if (fav) 0xFFFF5A6E.toInt() else subColor)
}

// ---------------------------------------------------------------- liste de vidéos

private fun smallHeart(ctx: Context, size: Int): ImageView = ImageView(ctx).apply {
    setImageResource(R.drawable.ic_heart_fill)
    setColorFilter(0xFFFF5A6E.toInt())
    contentDescription = "Favori"
    visibility = View.GONE
    layoutParams = LinearLayout.LayoutParams(ctx.dp(size), ctx.dp(size))
}

class VideoRowAdapter(
    private val ctx: Context,
    private val pal: Palette,
    private val prefs: Prefs,
    private val onOpen: (VideoItem) -> Unit,
    private val onLongPress: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoRowAdapter.VH>() {

    private var items: List<VideoItem> = emptyList()

    fun submit(list: List<VideoItem>) {
        items = list
        notifyDataSetChanged()
    }

    fun itemAt(i: Int): VideoItem? = items.getOrNull(i)

    class VH(
        val root: LinearLayout, val thumb: ImageView, val dur: TextView,
        val title: TextView, val meta: TextView, val heart: ImageView
    ) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(16), ctx.dp(6), ctx.dp(16), ctx.dp(6))
            foreground = ContextCompat.getDrawable(ctx, ctx.selectableBg())
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        }
        val box = FrameLayout(ctx).apply {
            roundCorners(ctx.dp(prefs.thumbR).toFloat())
            setBackgroundColor(0xFF2A2A2A.toInt())
        }
        val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(thumb, FrameLayout.LayoutParams(MATCH, MATCH))
        val dur = makeLabel(ctx, "", 11f, 0xFFFFFFFF.toInt()).apply {
            setBackgroundColor(0x99000000.toInt())
            setPadding(ctx.dp(4), ctx.dp(1), ctx.dp(4), ctx.dp(1))
        }
        box.addView(dur, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, ctx.dp(4), ctx.dp(4))
        })
        row.addView(box, LinearLayout.LayoutParams(ctx.dp(112), ctx.dp(64)))

        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val title = makeLabel(ctx, "", 15f, pal.text, lines = 2)
        val meta = makeLabel(ctx, "", 12f, pal.sub)
        val heart = smallHeart(ctx, 13).apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = ctx.dp(6)
        }
        val metaLine = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaLine.addView(meta, LinearLayout.LayoutParams(WRAP, WRAP))
        metaLine.addView(heart)
        col.addView(title)
        col.addView(metaLine)
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dp(12) })
        return VH(row, thumb, dur, title, meta, heart)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val v = items[position]
        h.title.text = v.name
        h.meta.text = v.folder + " · " + Formatter.formatShortFileSize(ctx, v.size)
        h.dur.text = fmtDuration(v.duration)
        h.heart.visibility = if (prefs.isFav(v.path)) View.VISIBLE else View.GONE
        Glide.with(h.thumb).load(v.uri).centerCrop().into(h.thumb)
        h.root.setOnClickListener { onOpen(v) }
        h.root.setOnLongClickListener { onLongPress(v); true }
    }

    override fun getItemCount() = items.size
}

// ---------------------------------------------------------------- grille de vidéos

class VideoGridAdapter(
    private val ctx: Context,
    private val pal: Palette,
    private val prefs: Prefs,
    private val onOpen: (VideoItem) -> Unit,
    private val onLongPress: (VideoItem) -> Unit
) : RecyclerView.Adapter<VideoGridAdapter.VH>() {

    private var items: List<VideoItem> = emptyList()

    fun submit(list: List<VideoItem>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(
        val root: LinearLayout, val thumb: ImageView, val dur: TextView,
        val title: TextView, val heart: ImageView
    ) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val cell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply {
                setMargins(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
            }
        }
        val box = FrameLayout(ctx).apply {
            roundCorners(ctx.dp(prefs.thumbR + 2).toFloat())
            setBackgroundColor(0xFF2A2A2A.toInt())
        }
        val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(thumb, FrameLayout.LayoutParams(MATCH, MATCH))
        val dur = makeLabel(ctx, "", 11f, 0xFFFFFFFF.toInt()).apply {
            setBackgroundColor(0x99000000.toInt())
            setPadding(ctx.dp(4), ctx.dp(1), ctx.dp(4), ctx.dp(1))
        }
        box.addView(dur, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, ctx.dp(6), ctx.dp(6))
        })
        val heart = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_heart_fill)
            setColorFilter(0xFFFF5A6E.toInt())
            contentDescription = "Favori"
            visibility = View.GONE
        }
        box.addView(heart, FrameLayout.LayoutParams(ctx.dp(18), ctx.dp(18), Gravity.TOP or Gravity.END).apply {
            setMargins(0, ctx.dp(6), ctx.dp(6), 0)
        })
        cell.addView(box, LinearLayout.LayoutParams(MATCH, ctx.dp(104)))
        val title = makeLabel(ctx, "", 12f, pal.text).apply { setPadding(ctx.dp(2), ctx.dp(4), ctx.dp(2), 0) }
        cell.addView(title)
        return VH(cell, thumb, dur, title, heart)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val v = items[position]
        h.title.text = v.name
        h.dur.text = fmtDuration(v.duration)
        h.heart.visibility = if (prefs.isFav(v.path)) View.VISIBLE else View.GONE
        Glide.with(h.thumb).load(v.uri).centerCrop().into(h.thumb)
        h.root.setOnClickListener { onOpen(v) }
        h.root.setOnLongClickListener { onLongPress(v); true }
    }

    override fun getItemCount() = items.size
}

// ---------------------------------------------------------------- dossiers

class FolderItem(val name: String, val count: Int, val cover: Uri?)

class FolderAdapter(
    private val ctx: Context,
    private val pal: Palette,
    private val grid: Boolean,
    private val items: List<FolderItem>,
    private val onClick: (FolderItem) -> Unit
) : RecyclerView.Adapter<FolderAdapter.VH>() {

    class VH(val root: LinearLayout, val cover: ImageView, val name: TextView, val count: TextView) :
        RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val root = LinearLayout(ctx)
        val cover = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF2A2A2A.toInt())
        }
        val name = makeLabel(ctx, "", 15f, pal.text, bold = true)
        val count = makeLabel(ctx, "", 12f, pal.sub)
        if (grid) {
            root.orientation = LinearLayout.VERTICAL
            root.setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(10))
            root.background = roundRect(pal.card, ctx.dp(14))
            root.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply {
                setMargins(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
            }
            cover.roundCorners(ctx.dp(10).toFloat())
            root.addView(cover, LinearLayout.LayoutParams(MATCH, ctx.dp(84)))
            root.addView(name, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dp(6) })
            root.addView(count)
        } else {
            root.orientation = LinearLayout.HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
            root.setBackgroundResource(ctx.selectableBg())
            root.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
            cover.roundCorners(ctx.dp(8).toFloat())
            root.addView(cover, LinearLayout.LayoutParams(ctx.dp(64), ctx.dp(44)))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(name)
            col.addView(count)
            root.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dp(12) })
        }
        return VH(root, cover, name, count)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val f = items[position]
        h.name.text = f.name
        h.count.text = f.count.toString() + " vidéos"
        Glide.with(h.cover).load(f.cover).centerCrop().into(h.cover)
        h.root.setOnClickListener { onClick(f) }
    }

    override fun getItemCount() = items.size
}
