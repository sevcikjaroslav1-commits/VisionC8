package sk.vespal.visionc8

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import sk.vespal.visionc8.core.Decoder
import sk.vespal.visionc8.core.Group
import sk.vespal.visionc8.core.Track

/**
 * Číta ŠPZ naživo z výrezu vozidla. Výsledok drží iba sledovaný objekt v pamäti,
 * nič sa neukladá, nezapisuje do logu ani neposiela.
 */
class PlateReader(private val ctx: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val pool = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private val results = ConcurrentLinkedQueue<Triple<Int, String?, Float>>()
    private var find: OrtSession? = null
    private var read: OrtSession? = null
    private var broken = false
    private val findIn = ByteBuffer.allocateDirect(3 * N * N * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val readIn = ByteBuffer.allocateDirect(OW * OH * 3).order(ByteOrder.nativeOrder())

    private class Crop(val px: ByteArray, val w: Int, val h: Int)

    /** Volá sa z vlákna rozpoznávania po každej snímke. */
    fun step(rgba: ByteBuffer, stride: Int, w: Int, h: Int, tracks: List<Track>, nowMs: Long) {
        while (true) { val r = results.poll() ?: break; tracks.firstOrNull { it.id == r.first }?.let { t -> t.plateRatio(r.third); r.second?.let { t.plate.add(it) } } }
        if (broken || busy.get()) return
        val t = tracks.filter {
            val moto = it.kind.group == Group.MOTO
            (moto || Decoder.vehicle(it.kind)) && it.box.w >= (if (moto) 90 else 130) && nowMs - it.plate.lastTryMs > (if (it.plate.sure) 1500 else 0)
        }.minByOrNull { it.plate.lastTryMs } ?: return
        t.plate.lastTryMs = nowMs
        val l = max(0, (t.box.l - 0.04f * t.box.w).toInt()); val r = min(w, (t.box.r + 0.04f * t.box.w).toInt())
        val top = max(0, t.box.t.toInt()); val bot = min(h, (t.box.b + 0.05f * t.box.h).toInt())
        val cw = r - l; val ch = bot - top
        if (cw < 20 || ch < 20) return
        val px = ByteArray(cw * ch * 4)
        for (y in 0 until ch) { rgba.position((top + y) * stride + l * 4); rgba.get(px, y * cw * 4, cw * 4) }
        val id = t.id
        val wide = t.box.w
        busy.set(true)
        pool.execute {
            try { plate(Crop(px, cw, ch))?.let { results.add(Triple(id, it.first, wide / it.second)) } }
            catch (e: Throwable) { broken = true; Log.e("VisionC8", "citanie tabulky: " + e.javaClass.simpleName) }
            finally { busy.set(false) }
        }
    }

    fun close() = pool.shutdown()

    private fun open(name: String): OrtSession {
        val o = OrtSession.SessionOptions()
        o.setIntraOpNumThreads(2)
        return env.createSession(ctx.assets.open(name).use { it.readBytes() }, o)
    }

    /** Text (ak je čitateľný) a šírka tabuľky v bodoch. */
    private fun plate(c: Crop): Pair<String?, Float>? {
        val f = find ?: open("plate_find.onnx").also { find = it }
        val s = min(N.toFloat() / c.w, N.toFloat() / c.h)
        val dw = (c.w * s).roundToInt(); val dh = (c.h * s).roundToInt()
        val ox = (N - dw) / 2; val oy = (N - dh) / 2
        for (y in 0 until N) for (x in 0 until N) {
            val inside = x >= ox && x < ox + dw && y >= oy && y < oy + dh
            for (k in 0..2) findIn.put(k * N * N + y * N + x,
                if (inside) sample(c, (x - ox + 0.5f) / s - 0.5f, (y - oy + 0.5f) / s - 0.5f, 1 / s, k) / 255f else 114f / 255f)
        }
        findIn.rewind()
        var l = 0f; var t = 0f; var r = 0f; var b = 0f; var best = 0.4f
        OnnxTensor.createTensor(env, findIn, longArrayOf(1, 3, N.toLong(), N.toLong())).use { i ->
            f.run(mapOf(f.inputNames.first() to i)).use { o ->
                val out = (o.get(0) as OnnxTensor).floatBuffer
                for (j in 0 until out.remaining() / 7) {
                    val p = out.get(j * 7 + 6)
                    if (p > best) {
                        best = p
                        l = (out.get(j * 7 + 1) - ox) / s; t = (out.get(j * 7 + 2) - oy) / s
                        r = (out.get(j * 7 + 3) - ox) / s; b = (out.get(j * 7 + 4) - oy) / s
                    }
                }
            }
        }
        l = max(0f, l); t = max(0f, t); r = min(c.w.toFloat(), r); b = min(c.h.toFloat(), b)
        // menšia tabuľka sa už nedá spoľahlivo prečítať
        if (r - l < 44 || b - t < 9) return null
        val kx = (r - l) / OW; val ky = (b - t) / OH
        readIn.clear()
        for (y in 0 until OH) for (x in 0 until OW) for (k in 0..2)
            readIn.put(sample(c, l + (x + 0.5f) * kx - 0.5f, t + (y + 0.5f) * ky - 0.5f, 1f, k).roundToInt().toByte())
        readIn.rewind()
        val q = read ?: open("plate_read.onnx").also { read = it }
        OnnxTensor.createTensor(env, readIn, longArrayOf(1, OH.toLong(), OW.toLong(), 3), OnnxJavaType.UINT8).use { i ->
            q.run(mapOf(q.inputNames.first() to i)).use { o ->
                val out = (o.get(0) as OnnxTensor).floatBuffer
                val sb = StringBuilder()
                for (slot in 0 until 10) {
                    var m = 0; var sum = 0f; var low = Float.MAX_VALUE
                    for (a in ABC.indices) { val v = out.get(slot * ABC.length + a); if (v > out.get(slot * ABC.length + m)) m = a; sum += v; low = min(low, v) }
                    var p = out.get(slot * ABC.length + m)
                    if (low < 0f || sum > 1.02f || sum < 0.98f) {      // model vracia surové hodnoty
                        val mx = p; var z = 0f
                        for (a in ABC.indices) z += exp(out.get(slot * ABC.length + a) - mx)
                        p = 1 / z
                    }
                    if (p < 0.6f) return null to (r - l)
                    if (ABC[m] != '_') sb.append(ABC[m])
                }
                return sb.toString() to (r - l)
            }
        }
    }

    /** Bod obrazu s vyhladením; pri zmenšovaní priemeruje viac bodov. */
    private fun sample(c: Crop, fx: Float, fy: Float, step: Float, k: Int): Float {
        if (step >= 1.8f) {
            val n = min(6, step.roundToInt()); var a = 0
            val x0 = (fx + 0.5f - step / 2).toInt(); val y0 = (fy + 0.5f - step / 2).toInt()
            for (j in 0 until n) for (i in 0 until n) a += at(c, x0 + i, y0 + j, k)
            return a / (n * n).toFloat()
        }
        val x = max(0f, fx); val y = max(0f, fy); val x0 = x.toInt(); val y0 = y.toInt(); val wx = x - x0; val wy = y - y0
        return (at(c, x0, y0, k) * (1 - wx) + at(c, x0 + 1, y0, k) * wx) * (1 - wy) + (at(c, x0, y0 + 1, k) * (1 - wx) + at(c, x0 + 1, y0 + 1, k) * wx) * wy
    }

    private fun at(c: Crop, x: Int, y: Int, k: Int) = c.px[(y.coerceIn(0, c.h - 1) * c.w + x.coerceIn(0, c.w - 1)) * 4 + k].toInt() and 255

    private companion object {
        const val N = 256
        const val OW = 128
        const val OH = 64
        const val ABC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_"
    }
}
