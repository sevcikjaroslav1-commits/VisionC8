package sk.vespal.visionc8.core

import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Snímka priamo z kamery (YUV) bez prevádzania celého obrazu – prevedú sa len body,
 * ktoré sú naozaj potrebné. Vďaka tomu zvládne telefón aj 4K.
 *
 * @param sw,sh rozmer snímky zo snímača, @param rot otočenie do zvislej polohy (0, 90, 180, 270 v smere hodín)
 */
class Pic(
    private val yb: ByteBuffer, private val ub: ByteBuffer, private val vb: ByteBuffer,
    private val yRow: Int, private val yPix: Int, private val uvRow: Int, private val uvPix: Int,
    private val sw: Int, private val sh: Int, private val rot: Int
) {
    /** rozmer obrazu tak, ako ho vidí používateľ */
    val w = if (rot % 180 == 0) sw else sh
    val h = if (rot % 180 == 0) sh else sw

    private fun sx(x: Int, y: Int) = when (rot) { 90 -> y; 180 -> sw - 1 - x; 270 -> sw - 1 - y; else -> x }
    private fun sy(x: Int, y: Int) = when (rot) { 90 -> sh - 1 - x; 180 -> sh - 1 - y; 270 -> x; else -> y }

    private fun luma(px: Int, py: Int) = yb.get(py * yRow + px * yPix).toInt() and 255

    /** farba bodu 0xRRGGBB */
    fun rgb(x: Int, y: Int): Int { val a = sx(x, y); val b = sy(x, y); return color(luma(a, b), a, b) }

    private fun color(l: Int, a: Int, b: Int): Int {
        val o = (b shr 1) * uvRow + (a shr 1) * uvPix
        val u = (ub.get(o).toInt() and 255) - 128
        val v = (vb.get(o).toInt() and 255) - 128
        // plný rozsah (JFIF), v tisíckach
        val r = l + (1402 * v) / 1000
        val g = l - (344 * u + 714 * v) / 1000
        val bl = l + (1772 * u) / 1000
        return (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(bl)
    }

    private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

    /** Priemerná farba štvorca so stranou [side] okolo stredu (cx, cy); jas z 3×3 miest, farba zo stredu. */
    fun area(cx: Float, cy: Float, side: Float): Int {
        val x = cx.toInt().coerceIn(0, w - 1); val y = cy.toInt().coerceIn(0, h - 1)
        val a = sx(x, y); val b = sy(x, y)
        if (side < 1.6f) return color(luma(a, b), a, b)
        val d = max(1, (side / 3f + 0.4f).toInt())
        val x0 = max(0, a - d); val x1 = min(sw - 1, a + d)
        val y0 = max(0, b - d); val y1 = min(sh - 1, b + d)
        val sum = luma(x0, y0) + luma(a, y0) + luma(x1, y0) + luma(x0, b) + luma(a, b) + luma(x1, b) + luma(x0, y1) + luma(a, y1) + luma(x1, y1)
        return color(sum / 9, a, b)
    }

    /** Výrez ako RGB (3 bajty na bod), zmenšený celočíselne tak, aby nebol širší ako [maxW]. */
    fun crop(l: Int, t: Int, r: Int, b: Int, maxW: Int): Crop {
        val step = max(1, (r - l + maxW - 1) / maxW)
        val cw = (r - l) / step; val ch = (b - t) / step
        val out = ByteArray(cw * ch * 3)
        var i = 0
        for (y in 0 until ch) for (x in 0 until cw) {
            val p = if (step == 1) rgb(l + x, t + y) else area(l + (x + 0.5f) * step, t + (y + 0.5f) * step, step.toFloat())
            out[i++] = (p shr 16).toByte(); out[i++] = (p shr 8).toByte(); out[i++] = p.toByte()
        }
        return Crop(out, cw, ch, step)
    }
}

class Crop(val px: ByteArray, val w: Int, val h: Int, val step: Int)
