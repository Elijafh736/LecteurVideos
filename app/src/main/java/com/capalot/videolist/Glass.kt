package com.capalot.videolist

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * Réglages d'un fond en verre.
 * liquid = false : verre dépoli (flou net, teinte mate).
 * liquid = true  : liquid glass (flou léger, couleurs vives, bords lumineux, léger effet de loupe).
 */
class GlassCfg(
    val liquid: Boolean,
    val blur: Int,     // 0..100
    val tint: Int,     // 0..100
    val rim: Int,      // 0..100
    val sat: Int,      // 0..250, 100 = neutre
    val dark: Boolean,
    val radius: Float,
    val stroke: Float
)

/**
 * Vrai verre : à chaque dessin, la vue copie la zone du contenu située derrière elle
 * (la liste, l'image de fond), la réduit, la floute, puis la dessine avec une teinte et un liseré.
 */
class GlassView(ctx: Context, private val source: View, private val cfg: GlassCfg) : View(ctx) {

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()
    private val dst = RectF()
    private val loc = IntArray(2)
    private val srcLoc = IntArray(2)
    private var bmp: Bitmap? = null
    private var pixels: IntArray? = null

    init {
        val cm = ColorMatrix().apply { setSaturation(cfg.sat / 100f) }
        bmpPaint.colorFilter = ColorMatrixColorFilter(cm)
        val base = if (cfg.dark && !cfg.liquid) 0x141414 else 0xFFFFFF
        val a = (cfg.tint / 100f * 0.9f * 255f).toInt().coerceIn(0, 255)
        tintPaint.color = (a shl 24) or base
        strokePaint.strokeWidth = cfg.stroke
    }

    override fun onDraw(c: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || source.width <= 0) return

        getLocationInWindow(loc)
        source.getLocationInWindow(srcLoc)
        val dx = (loc[0] - srcLoc[0]).toFloat()
        val dy = (loc[1] - srcLoc[1]).toFloat()

        val f = if (cfg.blur <= 0) 1 else 2 + cfg.blur / 10
        val bw = (w / f).coerceAtLeast(2)
        val bh = (h / f).coerceAtLeast(2)
        var b = bmp
        if (b == null || b.width != bw || b.height != bh) {
            b?.recycle()
            b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bmp = b
            pixels = IntArray(bw * bh)
        }
        val cv = Canvas(b!!)
        cv.drawColor(0xFF000000.toInt())
        cv.save()
        cv.scale(bw / w.toFloat(), bh / h.toFloat())
        cv.translate(-dx, -dy)
        source.draw(cv)
        cv.restore()

        if (cfg.blur > 0) {
            val px = pixels!!
            b.getPixels(px, 0, bw, 0, 0, bw, bh)
            val r = 1 + cfg.blur / 35
            boxBlur(px, bw, bh, r)
            boxBlur(px, bw, bh, r)
            b.setPixels(px, 0, bw, 0, 0, bw, bh)
        }

        val rad = cfg.radius.coerceAtMost(minOf(w, h) / 2f)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        path.reset()
        path.addRoundRect(rect, rad, rad, Path.Direction.CW)

        c.save()
        c.clipPath(path)
        c.save()
        if (cfg.liquid) c.scale(1.05f, 1.05f, w / 2f, h / 2f)
        dst.set(0f, 0f, w.toFloat(), h.toFloat())
        c.drawBitmap(b, null, dst, bmpPaint)
        c.restore()
        c.drawRect(rect, tintPaint)
        c.restore()

        val inset = cfg.stroke / 2f
        rect.set(inset, inset, w - inset, h - inset)
        val rimA = (cfg.rim / 100f * 255f).toInt().coerceIn(0, 255)
        if (cfg.liquid) {
            if (!cfg.dark) {
                strokePaint.shader = null
                strokePaint.color = 0x22000000
                c.drawRoundRect(rect, rad - inset, rad - inset, strokePaint)
            }
            val hi = (rimA shl 24) or 0xFFFFFF
            val mid = ((rimA / 6) shl 24) or 0xFFFFFF
            val lo = ((rimA / 2) shl 24) or 0xFFFFFF
            strokePaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(hi, mid, mid, lo), floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP
            )
            c.drawRoundRect(rect, rad - inset, rad - inset, strokePaint)
            strokePaint.shader = null
        } else {
            strokePaint.shader = null
            strokePaint.color = if (cfg.dark) ((rimA / 2) shl 24) or 0xFFFFFF else ((rimA / 3) shl 24)
            c.drawRoundRect(rect, rad - inset, rad - inset, strokePaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        bmp?.recycle()
        bmp = null
        pixels = null
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        if (r < 1) return
        val tmp = IntArray(px.size)
        pass(px, tmp, w, h, r, true)
        pass(tmp, px, w, h, r, false)
    }

    private fun pass(inp: IntArray, out: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val lines = if (horiz) h else w
        val len = if (horiz) w else h
        val step = if (horiz) 1 else w
        val d = 2 * r + 1
        for (l in 0 until lines) {
            val start = if (horiz) l * w else l
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = inp[start + i.coerceIn(0, len - 1) * step]
                sr += (p shr 16) and 255
                sg += (p shr 8) and 255
                sb += p and 255
            }
            for (i in 0 until len) {
                out[start + i * step] = (0xFF shl 24) or ((sr / d) shl 16) or ((sg / d) shl 8) or (sb / d)
                val add = inp[start + (i + r + 1).coerceAtMost(len - 1) * step]
                val rem = inp[start + (i - r).coerceAtLeast(0) * step]
                sr += ((add shr 16) and 255) - ((rem shr 16) and 255)
                sg += ((add shr 8) and 255) - ((rem shr 8) and 255)
                sb += (add and 255) - (rem and 255)
            }
        }
    }
}
