package sk.vespal.visionc8

import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.vespal.visionc8.core.Box
import sk.vespal.visionc8.core.Decoder
import sk.vespal.visionc8.core.Det
import sk.vespal.visionc8.core.Frame
import sk.vespal.visionc8.core.GapWatch
import sk.vespal.visionc8.core.Kinds
import sk.vespal.visionc8.core.Track
import sk.vespal.visionc8.core.Tracker

class CoreTest {
    private val w = 1280
    private val h = 720
    private val f = 1000f

    private fun det(kind: Int, x: Float, z: Float, noise: Float = 0f, r: Random = Random(1)): Det {
        val k = Kinds[kind]!!
        val hh = k.height * f / z * (1 + noise * r.nextGaussian().toFloat())
        val cx = w / 2 + x * f / z
        val bottom = h / 2 + 1.2f * f / z
        val ww = hh * 1.2f
        return Det(Box(cx - ww / 2, bottom - hh, cx + ww / 2, bottom), k, 0.8f)
    }

    /** Simulácia: objekt začína v z0 a ide rýchlosťou v (m/s, plus = od nás), my ideme rýchlosťou ego. */
    private fun run(kind: Int, x: Float, z0: Float, v: Float, ego: Float, sec: Float, noise: Float = 0.01f, vx: Float = 0f, turn: Float = 0f): Track {
        val tr = Tracker(); val r = Random(7)
        var last: Track? = null
        val n = (sec * 12).toInt()
        for (i in 0..n) {
            val s = i / 12f
            val z = z0 + (v - ego) * s
            // otáčanie telefónu doprava posúva obraz doľava
            val shift = -turn * s * z
            val out = tr.update(listOf(det(kind, x + vx * s + shift, z, noise, r)), Frame(1000L + (s * 1000).toLong(), w, h, f, ego, turn * s))
            if (out.isNotEmpty()) last = out.single()
        }
        return last!!
    }

    @Test fun vzdialenost() { assertEquals(20f, run(2, 0f, 20f, 0f, 0f, 2f).distance!!, 1f) }
    @Test fun stojaceAutoJeNula() { assertEquals(0f, run(2, 3f, 15f, 0f, 0f, 3f).speed!!, 0f) }
    @Test fun zaparkovaneAutoZaJazdy() { assertEquals(0f, run(2, 4f, 60f, 0f, 14f, 3f).speed!!, 0f) }
    @Test fun autoPredNamiRovnakaRychlost() { assertEquals(72f, run(2, 0f, 20f, 20f, 20f, 3f).speed!!, 8f) }
    @Test fun protiiduceAuto() { assertEquals(50f, run(2, -3f, 90f, -13.9f, 13.9f, 2.6f).speed!!, 12f) }
    @Test fun protiiduceKedStojime() { assertEquals(50f, run(2, -3f, 60f, -13.9f, 0f, 3f).speed!!, 8f) }
    @Test fun chodecDoBoku() { assertEquals(5f, run(0, -2f, 10f, 0f, 0f, 3f, vx = 1.4f).speed!!, 1.5f) }
    @Test fun otacanieTelefonuNieJePohyb() { assertEquals(0f, run(0, 0f, 10f, 0f, 0f, 2f, turn = 0.15f).speed!!, 0f) }
    @Test fun stolickaStojiVzdy() { assertEquals(0f, run(56, 0f, 6f, 1f, 0f, 2f).speed!!, 0f) }

    @Test fun orezanyObjektNemaCislo() {
        val t = Tracker(); var o = emptyList<Track>()
        for (i in 0..10) o = t.update(listOf(Det(Box(300f, 200f, 900f, 720f), Kinds[2]!!, 0.9f)), Frame(1000L + i * 80, w, h, f, 0f, 0f))
        assertNull(o.single().distance)
    }

    @Test fun dvaObjektySiDrziaCislo() {
        val t = Tracker(); val ids = HashSet<Int>()
        for (i in 0..40) {
            val o = t.update(listOf(det(2, -3f, 20f), det(2, 3f, 22f)).let { if (i % 7 == 3) it.take(1) else it }, Frame(1000L + i * 80, w, h, f, 0f, 0f))
            ids += o.map { it.id }
        }
        assertEquals(2, ids.size)
        assertEquals(2, t.counts.values.sum())
    }

    @Test fun malyOdstup() {
        val t = Tracker(); val g = GapWatch(); var gap: Float? = null
        for (i in 0..25) {
            val now = 1000L + i * 80
            gap = g.update(t.update(listOf(det(2, 0f, 15f)), Frame(now, w, h, f, 20f, 0f)), 20f, now)
        }
        assertNotNull(gap); assertTrue(abs(gap!! - 0.75f) < 0.1f)
        assertNull(GapWatch().update(emptyList(), 20f, 5L))
    }

    @Test fun zdvojeneRamceky() {
        val a = Det(Box(0f, 0f, 100f, 100f), Kinds[2]!!, 0.9f)
        val b = Det(Box(5f, 5f, 105f, 105f), Kinds[7]!!, 0.5f)
        assertEquals(1, Decoder.nms(listOf(a, b)).size)
    }
}

class PlateAndPaintTest {
    @Test fun spzAzPoDvochRovnakych() {
        val p = sk.vespal.visionc8.core.PlateVote()
        p.add("AA123BB"); assertNull(p.text)
        p.add("AA123BB"); assertEquals("AA 123 BB", p.text)
        p.add("AAAAA"); p.add("12"); assertEquals("AA 123 BB", p.text)
        p.add("AA128BB"); p.add("AA128BB"); assertNull(p.text)          // nejednoznačné -> radšej nič
    }

    @Test fun farby() {
        fun f(rgb: Int): sk.vespal.visionc8.core.Paint? {
            val v = sk.vespal.visionc8.core.PaintVote()
            repeat(5) { v.add(Box(10f, 10f, 200f, 150f), 300, 200, 230f) { _, _ -> rgb } }
            return v.best
        }
        assertEquals("červené", f(0xB9382B)!!.it); assertEquals("modré", f(0x2F62A0)!!.it)
        assertEquals("biele", f(0xE9EDEC)!!.it); assertEquals("čierne", f(0x15181A)!!.it)
        assertEquals("sivé", f(0x888C8E)!!.it); assertEquals("zelené", f(0x2E7D46)!!.it)
    }
}

class PlateSizeTest {
    @Test fun autoOznaceneAkoNakladiakSaOpravi() {
        val t = Tracker(); var o = emptyList<Track>()
        for (i in 0..20) {
            o = t.update(listOf(Det(Box(500f, 200f, 800f, 440f), Kinds[7]!!, 0.8f)), Frame(1000L + i * 80, 1280, 720, 1000f, 0f, 0f))
            if (i == 8) o.single().plateRatio(3.3f)
        }
        assertEquals("Auto", o.single().kind.sk)
        assertEquals(1.5f * 1000 / 240, o.single().distance!!, 0.3f)
    }
}

class PicTest {
    /** Snímač 6×4: ľavý horný bod je červený, zvyšok sivý. */
    private fun pic(rot: Int): sk.vespal.visionc8.core.Pic {
        val sw = 6; val sh = 4
        val y = java.nio.ByteBuffer.allocate(8 * sh); val u = java.nio.ByteBuffer.allocate(8 * 2); val v = java.nio.ByteBuffer.allocate(8 * 2)
        for (i in 0 until y.capacity()) y.put(i, 100.toByte())
        for (i in 0 until 16) { u.put(i, 128.toByte()); v.put(i, 128.toByte()) }
        u.put(0, 90.toByte()); v.put(0, 240.toByte())
        return sk.vespal.visionc8.core.Pic(y, u, v, 8, 1, 8, 2, sw, sh, rot)
    }
    private fun red(p: Int) = (p shr 16) > 200 && (p and 255) < 60

    @Test fun otocenieSnimky() {
        pic(0).let { assertEquals(6, it.w); assertTrue(red(it.rgb(0, 0))); assertTrue(!red(it.rgb(5, 0))) }
        pic(90).let { assertEquals(4, it.w); assertEquals(6, it.h); assertTrue(red(it.rgb(3, 0))); assertTrue(!red(it.rgb(0, 0))) }
        pic(180).let { assertTrue(red(it.rgb(5, 3))); assertTrue(!red(it.rgb(0, 0))) }
        pic(270).let { assertTrue(red(it.rgb(0, 5))); assertTrue(!red(it.rgb(0, 0))) }
        assertEquals(0x646464, pic(0).rgb(4, 3))
        assertEquals(3, pic(0).crop(0, 0, 6, 4, 3).w)
    }

    @Test fun malaTabulkaPotrebujeTri() {
        val p = sk.vespal.visionc8.core.PlateVote()
        p.add("AA123BB", true); p.add("AA123BB", true); assertNull(p.text)
        p.add("AA123BB", true); assertEquals("AA 123 BB", p.text)
        p.add("AA128BB"); assertNull(p.text.takeIf { it == "AA 128 BB" })
        p.add("AA128BB"); assertEquals("AA 128 BB", p.text)              // zblízka platí presnejšie čítanie
    }
}
