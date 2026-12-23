package sk.vespal.visionc8

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import sk.vespal.visionc8.core.Box
import sk.vespal.visionc8.core.Decoder
import sk.vespal.visionc8.core.Group
import sk.vespal.visionc8.core.Kind
import sk.vespal.visionc8.core.Track

const val BG = 0xFF0E1517.toInt()
const val GLASS = 0xE00E1517.toInt()
const val EDGE = 0x24FFFFFF
const val PANEL = 0xFF1C282B.toInt()
const val TEXT = 0xFFF2F5F4.toInt()
const val MUTED = 0xFFB7C3C2.toInt()
const val YELLOW = 0xFFFFD84D.toInt()
const val GREEN = 0xFF7DF08C.toInt()
const val ORANGE = 0xFFFF9E57.toInt()
const val RED = 0xFFFF5A47.toInt()
const val PURPLE = 0xFFB97CFF.toInt()
const val WHITE = 0xFFFFFFFF.toInt()

/** Nemenný obrázok objektu pre kreslenie (sledovanie beží na inom vlákne). */
class Seen(
    val id: Int, val kind: Kind, val box: Box, val distance: Float?, val side: Float,
    val speed: Float?, val course: Int, val trail: List<FloatArray>,
    val paint: sk.vespal.visionc8.core.Paint?, val plate: String?
) {
    constructor(t: Track) : this(t.id, t.kind, t.box, t.distance, t.side, t.speed, t.course, t.trail.toList(), t.paint.best, t.plate.text)

    val vehicle get() = Decoder.vehicle(kind)
    /** Auto priamo pred nami má žltú farbu, ostatné farbu svojej skupiny. */
    val color get() = if (vehicle && distance != null && abs(side) < 1.4f) YELLOW else kind.group.color
    /** farba na radare: vozidlá svoju, ľudia a zvieratá fialovú, ostatné veci červenú */
    val dot get() = when {
        vehicle -> color
        kind.group == Group.PERSON || kind.group == Group.ANIMAL -> PURPLE
        else -> RED
    }
    val still get() = (speed ?: 0f) < 0.5f
}

fun meters(d: Float) = if (d < 3f) String.format(Locale.GERMANY, "%.1f m", d) else "${d.roundToInt()} m"
fun kmh(v: Float) = "${v.roundToInt()} km/h"

/** Rámčeky, metre nad objektom, rýchlosť pod objektom, stopa pohybu a zóna. */
class OverlayView(ctx: Context, private val prefs: Prefs, private val bold: Typeface) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold; textSize = 19 * dp; textAlign = Paint.Align.CENTER }
    private val dash = DashPathEffect(floatArrayOf(9 * dp, 6 * dp), 0f)
    private val path = Path()
    private var seen: List<Seen> = emptyList()
    private var imgW = 16f
    private var imgH = 9f
    var showZone = false
    /** výška spodných panelov, pod ktoré sa nesmú schovať čísla */
    var reserve = 84
    var photo: Bitmap? = null
    var alarm = false
    var editing = false
    var onZone: () -> Unit = {}
    var onPinch: (Float) -> Unit = {}
    var onDoubleTap: () -> Unit = {}
    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { onPinch(d.scaleFactor); return true }
    })
    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { onDoubleTap.invoke(); return true }
    })
    private var downX = 0f
    private var downY = 0f
    private var zone = prefs.zone

    fun show(list: List<Seen>, w: Int, h: Int) { seen = list; imgW = w.toFloat(); imgH = h.toFloat(); invalidate() }

    // obraz vypĺňa celú plochu a presah sa oreže – rovnako ako náhľad kamery
    private val scale get() = max(width / imgW, height / imgH)
    private fun sx(v: Float) = (v - imgW / 2) * scale + width / 2f
    private fun sy(v: Float) = (v - imgH / 2) * scale + height / 2f

    override fun onDraw(c: Canvas) {
        photo?.let { c.drawBitmap(it, null, RectF(sx(0f), sy(0f), sx(imgW), sy(imgH)), null) }
        if (showZone) {
            val col = if (alarm) RED else ORANGE
            val r = RectF(sx(zone.left * imgW), sy(zone.top * imgH), sx(zone.right * imgW), sy(zone.bottom * imgH))
            fill.color = (col and 0xFFFFFF) or 0x40000000
            c.drawRect(r, fill)
            line.color = col
            line.pathEffect = dash
            c.drawRect(r, line)
            line.pathEffect = null
        }
        val plates = prefs.flag("plates", true)
        for (t in seen.sortedByDescending { it.distance ?: 999f }) {
            val l = sx(t.box.l); val r = sx(t.box.r); val top = sy(t.box.t); val bot = sy(t.box.b)
            line.color = t.color
            corners(c, l, top, r, bot)
            val label = listOfNotNull(prefs.name(t), t.distance?.let { meters(it) }).joinToString("  ")
            if (label.isNotEmpty()) chip(c, label, (l + r) / 2, top - (CHIP + 4) * dp, t.color, BG)
            // číslo a ŠPZ blízkeho auta nesmú skončiť pod spodnou lištou
            val lines = (if (t.speed != null) 1 else 0) + (if (plates && t.plate != null) 1 else 0)
            var y = min(bot + 4 * dp, height - reserve * dp - lines * (CHIP + 3) * dp)
            t.speed?.let { chip(c, kmh(it), (l + r) / 2, y, BG, if (t.still) WHITE else GREEN); y += (CHIP + 3) * dp }
            if (plates) t.plate?.let { chip(c, it, (l + r) / 2, y, WHITE, BG, 11 * dp) }
        }
    }

    private fun chip(c: Canvas, s: String, cx: Float, top: Float, bg: Int, fg: Int, strip: Float = 0f) {
        val w = text.measureText(s) + 16 * dp + strip
        val left = (cx - w / 2).coerceIn(0f, max(0f, width - w))
        val y = top.coerceIn(8 * dp, max(8 * dp, height - CHIP * dp))
        fill.color = bg
        val r = 5 * dp
        c.drawRoundRect(left, y, left + w, y + CHIP * dp, r, r, fill)
        if (strip > 0) {                                  // modrý pruh ako na tabuľke
            fill.color = 0xFF2456B8.toInt()
            c.drawRoundRect(left, y, left + strip, y + CHIP * dp, r, r, fill)
            c.drawRect(left + r, y, left + strip, y + CHIP * dp, fill)
        }
        text.color = fg
        c.drawText(s, left + strip + (w - strip) / 2, y + 19f * dp, text)
    }

    private fun corners(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val e = min(16 * dp, min(r - l, b - t) * 0.28f)
        path.rewind()
        path.moveTo(l, t + e); path.lineTo(l, t); path.lineTo(l + e, t)
        path.moveTo(r - e, t); path.lineTo(r, t); path.lineTo(r, t + e)
        path.moveTo(r, b - e); path.lineTo(r, b); path.lineTo(r - e, b)
        path.moveTo(l + e, b); path.lineTo(l, b); path.lineTo(l, b - e)
        c.drawPath(path, line)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editing) { pinch.onTouchEvent(e); taps.onTouchEvent(e); return true }
        val px = ((e.x - width / 2f) / scale / imgW + 0.5f).coerceIn(0f, 1f)
        val py = ((e.y - height / 2f) / scale / imgH + 0.5f).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = px; downY = py }
            MotionEvent.ACTION_MOVE -> { zone = RectF(min(downX, px), min(downY, py), max(downX, px), max(downY, py)); showZone = true; invalidate() }
            MotionEvent.ACTION_UP -> {
                if (zone.width() < 0.04f || zone.height() < 0.04f) zone = prefs.zone else prefs.zone = zone
                editing = false
                invalidate()
                onZone()
            }
        }
        return true
    }

    private companion object { const val CHIP = 26f }
}

/** Pohľad zhora: malý v rohu alebo veľký s číslami. */
class RadarView(ctx: Context, private val big: Boolean, private val bold: Typeface) : View(ctx) {
    private val dp = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * dp; color = 0xFF5F7377.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold }
    private val path = Path()
    private var seen: List<Seen> = emptyList()
    /** dosah v metroch */
    var range = 50f

    fun show(list: List<Seen>) { seen = list; invalidate() }

    override fun onDraw(c: Canvas) {
        val pad = (if (big) 24 else 10) * dp
        val cx = width / 2f
        val cy = height - pad
        val rad = min(height - 2 * pad, (width / 2f - (if (big) 28 * dp else pad / 2)) / sin(HALF))
        if (rad <= 0) return
        val deg = Math.toDegrees(HALF.toDouble()).toFloat()
        fill.color = 0xFF1E2A2D.toInt()
        c.drawArc(RectF(cx - rad, cy - rad, cx + rad, cy + rad), 270 - deg, 2 * deg, true, fill)
        val steps = if (big) 5 else 3
        for (i in 1..steps) {
            val r = rad * i / steps
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 270 - deg, 2 * deg, false, line)
            if (big) {
                text.color = MUTED
                text.textSize = 14 * dp
                c.drawText("${(range * i / steps).roundToInt()}", cx + r * sin(HALF) + 3 * dp, cy - r * cos(HALF) + 14 * dp, text)
            }
        }
        path.rewind()
        val s = (if (big) 11 else 6) * dp
        path.moveTo(cx, cy - 2 * s); path.lineTo(cx + s, cy); path.lineTo(cx, cy - 0.5f * s); path.lineTo(cx - s, cy); path.close()
        fill.color = TEXT
        c.drawPath(path, fill)

        val m = rad / range
        for (t in seen) {
            val d = t.distance ?: continue
            if (d > range) continue
            val x = cx + t.side * m
            val y = cy - d * m
            fill.color = t.dot
            if (t.vehicle) {
                val w = max(3.5f * dp, 0.95f * m)
                val len = max(6f * dp, (if (t.kind.height > 2) 8f else 4.3f) * m)
                c.drawRoundRect(x - w, y - len, x + w, y, 3 * dp, 3 * dp, fill)
                if (big && t.course != 0) {               // šípka smeru jazdy
                    val from = if (t.course < 0) y + 4 * dp else y - len - 4 * dp
                    val e = from - t.course * 13 * dp
                    path.rewind()
                    path.moveTo(x, from); path.lineTo(x, e)
                    path.moveTo(x - 5 * dp, e + t.course * 5 * dp); path.lineTo(x, e); path.lineTo(x + 5 * dp, e + t.course * 5 * dp)
                    val old = line.color
                    line.color = GREEN; line.strokeWidth = 2.4f * dp
                    c.drawPath(path, line)
                    line.color = old; line.strokeWidth = 1.2f * dp
                }
            } else c.drawCircle(x, y, (if (big) 6 else 4) * dp, fill)
            if (big) {
                text.textSize = 18 * dp
                val a = meters(d)
                val b = t.speed?.let { "  " + kmh(it) } ?: ""
                val wa = text.measureText(a)
                val off = if (t.vehicle) max(3.5f * dp, 0.95f * m) + 6 * dp else 13 * dp
                val tx = if (t.side >= -0.5f) x + off else x - off - wa - text.measureText(b)
                text.color = t.dot
                c.drawText(a, tx, y, text)
                text.color = if (t.still) WHITE else GREEN
                c.drawText(b, tx + wa, y, text)
            }
        }
    }

    private companion object { const val HALF = 0.62f }
}
