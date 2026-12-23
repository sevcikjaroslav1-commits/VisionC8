package sk.vespal.visionc8.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Údaje o kamere a o vlastnom pohybe v okamihu snímky. */
class Frame(
    val timeMs: Long,
    val width: Int,
    val height: Int,
    /** ohnisková vzdialenosť v pixeloch tohto obrazu */
    val focal: Float,
    /** vlastná rýchlosť v m/s z GPS; null = GPS nie je */
    val ego: Float?,
    /** natočenie telefónu doprava v radiánoch (z gyroskopu) */
    val heading: Float
)

/** Jeden sledovaný objekt. */
class Track(val id: Int, d: Det, f: Frame) {
    var box = d.box; private set
    var kind = d.kind; private set
    var hits = 1; private set
    /** priemerná istota rozpoznania 0–1 */
    var sure = d.score; private set
    var lastMs = f.timeMs; private set
    /** vzdialenosť v metroch; null = nedá sa rozumne odhadnúť */
    var distance: Float? = null; private set
    /** odchýlka doprava v metroch */
    var side = 0f; private set
    /** rýchlosť voči zemi v km/h; null = ešte sa meria */
    var speed: Float? = null; private set
    val trail = ArrayDeque<FloatArray>()
    var counted = false
    var inZone = 0
    val plate = PlateVote()
    val paint = PaintVote()
    /** -1 = ide oproti nám, 1 = ide rovnakým smerom ako my, 0 = stojí alebo ide do boku */
    var course = 0; private set

    private var vx = 0f
    private var vy = 0f
    private val votes = HashMap<Kind, Float>()
    private val hist = ArrayDeque<Sample>()
    private var smooth: Float? = null

    private class Sample(val t: Float, val z: Float, val bearing: Float)

    val confirmed get() = hits >= 3

    init { votes[d.kind] = d.score; measure(f) }

    fun predict(timeMs: Long): Box {
        val dt = ((timeMs - lastMs) / 1000f).coerceIn(0f, 0.6f)
        return box.moved(vx * dt, vy * dt)
    }

    private var small = false

    /**
     * Tabuľka je široká 52 cm, takže prezradí skutočnú šírku vozidla. Zblízka si model často
     * mýli auto s nákladiakom; ak je „nákladiak“ užší ako asi 2,2 m, je to auto.
     */
    fun plateRatio(boxToPlate: Float) {
        if (small || !Decoder.vehicle(kind) || boxToPlate !in 2.4f..4.3f) return
        small = true
        if (kind.id != 2) { kind = Kinds[2]!!; distance = null; hist.clear(); smooth = null; speed = null }
    }

    fun update(d: Det, f: Frame) {
        val dt = ((f.timeMs - lastMs) / 1000f).coerceAtLeast(0.01f)
        val a = 0.5f
        vx += a * ((d.box.cx - box.cx) / dt - vx)
        vy += a * ((d.box.cy - box.cy) / dt - vy)
        // mierne vyhladenie, aby sa rámček netriasol
        val k = 0.7f
        box = Box(mix(box.l, d.box.l, k), mix(box.t, d.box.t, k), mix(box.r, d.box.r, k), mix(box.b, d.box.b, k))
        votes[d.kind] = (votes[d.kind] ?: 0f) + d.score
        val top = votes.maxByOrNull { it.value }!!.key
        if (top !== kind && !small) { kind = top; hist.clear(); smooth = null; speed = null }
        hits++
        sure += 0.2f * (d.score - sure)
        lastMs = f.timeMs
        measure(f)
    }

    private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k

    private fun measure(f: Frame) {
        trail.addLast(floatArrayOf(box.cx, box.cy))
        while (trail.size > 24) trail.removeFirst()

        // Objekt odrezaný okrajom obrazu má nesprávnu výšku -> radšej žiadne číslo.
        val m = f.height * 0.012f
        if (box.t < m || box.b > f.height - m || box.h < 8) { distance = null; speed = null; hist.clear(); smooth = null; return }

        val angle = atan((box.cx - f.width / 2f) / f.focal)
        val z = kind.height * f.focal / box.h          // vzdialenosť dopredu
        distance = distance?.let { it + 0.4f * (z - it) } ?: z
        side = z * (box.cx - f.width / 2f) / f.focal

        if (kind.fixed) { speed = 0f; return }

        hist.addLast(Sample(f.timeMs / 1000f, z, angle + f.heading))
        while (hist.size > 2 && hist.last().t - hist.first().t > WINDOW) hist.removeFirst()
        val span = hist.last().t - hist.first().t
        if (hist.size < 5 || span < 0.6f) return

        val fz = fit { it.z }
        val fb = fit { it.bearing }
        // príliš rozkývané meranie -> nechaj číslo prázdne
        if (fz[1] > 0.12f * z) { speed = null; smooth = null; return }
        val ego = f.ego ?: 0f
        val moving = ego > 1.4f
        // pohyb objektu voči zemi: smerom dopredu + do boku
        val along = fz[0] + ego * cos(angle)
        val across = z * fb[0] + ego * sin(angle)
        val v = (if (moving) abs(along) else hypot(along, across)) * 3.6f
        val s = smooth?.let { it + 0.25f * (v - it) } ?: v
        smooth = s
        // hranica, pod ktorou je to šum: v stoji 2,5 km/h, za jazdy 10 km/h, ďaleko viac
        val dead = (if (moving) 10f else 2.5f) + 0.08f * z
        speed = if (s < dead) 0f else s
        course = if (s < dead || (!moving && abs(across) > abs(along))) 0 else if (along < 0) -1 else 1
    }

    /** Priamka cez merania: [sklon za sekundu, stredná odchýlka]. */
    private inline fun fit(v: (Sample) -> Float): FloatArray {
        val n = hist.size
        var st = 0f; var sv = 0f
        for (h in hist) { st += h.t; sv += v(h) }
        val mt = st / n; val mv = sv / n
        var tt = 0f; var tv = 0f
        for (h in hist) { tt += (h.t - mt) * (h.t - mt); tv += (h.t - mt) * (v(h) - mv) }
        val k = if (tt > 0) tv / tt else 0f
        var e = 0f
        for (h in hist) { val d = v(h) - mv - k * (h.t - mt); e += d * d }
        return floatArrayOf(k, sqrt(e / n))
    }

    companion object {
        const val WINDOW = 1.2f
    }
}

/** Priraďuje nové nálezy k známym objektom (postup podobný ByteTrack). */
class Tracker {
    private val tracks = ArrayList<Track>()
    private var nextId = 1
    private var startMs = 0L
    val counts = HashMap<Group, Int>()

    fun reset() { tracks.clear(); counts.clear(); nextId = 1; startMs = 0L }

    fun update(dets: List<Det>, frame: Frame): List<Track> {
        if (startMs == 0L) startMs = frame.timeMs
        val f = Frame(frame.timeMs - startMs, frame.width, frame.height, frame.focal, frame.ego, frame.heading)
        val free = ArrayList(tracks)
        val strong = dets.filter { it.score >= HIGH }
        val weak = dets.filter { it.score < HIGH }
        val left = match(strong, free, f, 0.2f)
        match(weak, free, f, 0.4f)                       // slabé nálezy len predlžujú známe objekty
        left.filter { it.score >= NEW }.forEach { tracks += Track(nextId++, it, f) }
        tracks.removeAll { f.timeMs - it.lastMs > if (it.confirmed) 900 else 300 }
        for (t in tracks) if (t.confirmed && !t.counted && t.hits >= 5) {
            t.counted = true
            counts[t.kind.group] = (counts[t.kind.group] ?: 0) + 1
        }
        return tracks.filter { it.confirmed && f.timeMs - it.lastMs < 450 }
    }

    private fun match(dets: List<Det>, free: MutableList<Track>, f: Frame, minIou: Float): List<Det> {
        class Pair(val d: Det, val t: Track, val s: Float)
        val pairs = ArrayList<Pair>()
        for (d in dets) for (t in free) {
            if (!Decoder.similar(d.kind, t.kind)) continue
            val s = maxOf(d.box.iou(t.predict(f.timeMs)), d.box.iou(t.box))
            if (s >= minIou) pairs += Pair(d, t, s)
        }
        pairs.sortByDescending { it.s }
        val used = HashSet<Det>()
        for (p in pairs) {
            if (p.d in used || p.t !in free) continue
            p.t.update(p.d, f); used += p.d; free.remove(p.t)
        }
        return dets.filter { it !in used }
    }

    companion object {
        const val HIGH = 0.40f
        const val NEW = 0.45f
    }
}

/** Upozornenie na malý odstup od auta pred tebou. */
class GapWatch {
    private var since = 0L
    /** odstup v sekundách, ak trvá aspoň 0,8 s */
    fun update(tracks: List<Track>, ego: Float?, nowMs: Long): Float? {
        val v = ego ?: 0f
        val lead = if (v < 8.3f) null else tracks
            .filter { Decoder.vehicle(it.kind) && it.distance != null && abs(it.side) < 1.4f }
            .minByOrNull { it.distance!! }
        val gap = lead?.let { it.distance!! / v }
        if (gap == null || gap > LIMIT) { since = 0L; return null }
        if (since == 0L) since = nowMs
        return if (nowMs - since >= 800) gap else null
    }
    companion object { const val LIMIT = 1.2f }
}
