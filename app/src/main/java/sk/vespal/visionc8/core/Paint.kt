package sk.vespal.visionc8.core

import kotlin.math.max
import kotlin.math.min

/** Farba laku. Názvy: auto (stredný rod), nákladiak (mužský rod), angličtina. */
enum class Paint(val it: String, val he: String, val en: String) {
    BLACK("čierne", "čierny", "black"), GREY("sivé", "sivý", "grey"), WHITE("biele", "biely", "white"),
    RED("červené", "červený", "red"), ORANGE("oranžové", "oranžový", "orange"), YELLOW("žlté", "žltý", "yellow"),
    GREEN("zelené", "zelený", "green"), BLUE("modré", "modrý", "blue"), BROWN("hnedé", "hnedý", "brown")
}

/** Spriemeruje farbu vozidla z viacerých snímok. */
class PaintVote {
    private val sum = FloatArray(Paint.entries.size)
    private var n = 0
    var best: Paint? = null; private set

    /** @param pixel vráti farbu 0xRRGGBB na danom mieste, @param ref jas scény (90. percentil) */
    fun add(b: Box, w: Int, h: Int, ref: Float, pixel: (Int, Int) -> Int) {
        val c = count(b, w, h, ref, pixel)
        val total = c.sum()
        if (total < 1f) return
        for (i in c.indices) sum[i] = sum[i] * 0.95f + c[i] / total
        n++
        val i = sum.indices.maxByOrNull { sum[it] }!!
        best = if (n >= 4 && sum[i] / sum.sum() >= 0.36f) Paint.entries[i] else null
    }

    companion object {
        fun count(b: Box, w: Int, h: Int, ref: Float, pixel: (Int, Int) -> Int): FloatArray {
            val c = FloatArray(Paint.entries.size)
            for (iy in 0 until 14) for (ix in 0 until 22) {
                val x = (b.l + b.w * (0.16f + 0.68f * ix / 21)).toInt().coerceIn(0, w - 1)
                val y = (b.t + b.h * (0.36f + 0.28f * iy / 13)).toInt().coerceIn(0, h - 1)
                val p = pixel(x, y)
                val r = (p shr 16) and 255; val g = (p shr 8) and 255; val bl = p and 255
                val mx = max(r, max(g, bl)); val d = mx - min(r, min(g, bl))
                val v = mx / ref
                val s = if (mx > 0) d.toFloat() / mx else 0f
                if (v < 0.2f) { c[Paint.BLACK.ordinal] += 0.55f; continue }
                if (s < 0.22f || d < 22) { c[grey(v)] += 1f; continue }
                val hue = when (mx) {
                    r -> (60f * (g - bl) / d + 360f) % 360f
                    g -> 60f * (bl - r) / d + 120f
                    else -> 60f * (r - g) / d + 240f
                }
                if (s < 0.32f && hue > 190 && hue < 260) { c[grey(v)] += 0.8f; continue }   // odraz oblohy
                val k = when {
                    hue < 14 || hue >= 265 -> Paint.RED
                    hue < 38 -> if (v < 0.6f) Paint.BROWN else Paint.ORANGE
                    hue < 68 -> Paint.YELLOW
                    hue < 187 -> Paint.GREEN
                    else -> Paint.BLUE
                }
                c[k.ordinal] += 1.3f
            }
            return c
        }
        private fun grey(v: Float) = (if (v > 0.8f) Paint.WHITE else if (v > 0.36f) Paint.GREY else Paint.BLACK).ordinal
    }
}
