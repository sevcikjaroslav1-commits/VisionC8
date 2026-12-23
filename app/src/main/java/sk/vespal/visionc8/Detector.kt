package sk.vespal.visionc8

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import sk.vespal.visionc8.core.Decoder
import sk.vespal.visionc8.core.Det
import sk.vespal.visionc8.core.Group

/** Rozpoznávanie objektov priamo v telefóne. Volá sa iba z jedného vlákna. */
class Detector(private val ctx: Context) {
    enum class Mode { AUTO, FAST, PRECISE }

    private val env = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    private var loaded = ""
    private var loadedFor: Mode? = null
    private val input: FloatBuffer =
        ByteBuffer.allocateDirect(LONG * SHORT * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var row = ByteArray(0)
    private var row2 = ByteArray(0)
    private var slow = 0

    /** priemerný čas jedného rozpoznania v ms */
    var avgMs = 0f; private set
    val precise get() = loaded == PRECISE

    private fun load(name: String) {
        if (loaded == name) return
        session?.close()
        session = null
        val opt = OrtSession.SessionOptions()
        opt.setIntraOpNumThreads(min(4, max(1, Runtime.getRuntime().availableProcessors() - 2)))
        opt.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        session = env.createSession(ctx.assets.open(name).use { it.readBytes() }, opt)
        loaded = name
        avgMs = 0f
        slow = 0
    }

    /** Pripraví model. Automaticky: presnejší, ak ho telefón stíha, inak rýchlejší. */
    private fun prepare(mode: Mode) {
        if (loadedFor == mode) return
        when (mode) {
            Mode.FAST -> load(FAST)
            Mode.PRECISE -> load(PRECISE)
            Mode.AUTO -> {
                load(PRECISE)
                for (i in 0 until input.capacity()) input.put(i, 114f)
                var ms = 0L
                repeat(3) {
                    val t = System.nanoTime()
                    run(LONG, SHORT) { }
                    ms = (System.nanoTime() - t) / 1_000_000
                }
                Log.i("VisionC8", "presny model: $ms ms")
                if (ms > LIMIT_MS) load(FAST)
            }
        }
        loadedFor = mode
    }

    private fun run(w: Int, h: Int, use: (FloatBuffer) -> Unit) {
        val s = session ?: return
        input.rewind()
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            s.run(mapOf(s.inputNames.first() to t)).use { r -> use((r.get(0) as OnnxTensor).floatBuffer) }
        }
    }

    /** @param rgba obraz už otočený na výšku/šírku podľa displeja */
    fun detect(rgba: ByteBuffer, stride: Int, w: Int, h: Int, groups: Set<Group>, mode: Mode): List<Det> {
        prepare(mode)
        val inW = if (w >= h) LONG else SHORT
        val inH = if (w >= h) SHORT else LONG
        val scale = min(inW.toFloat() / w, inH.toFloat() / h)
        fill(rgba, stride, w, h, inW, inH, scale)
        val t = System.nanoTime()
        var found: List<Det> = emptyList()
        run(inW, inH) { found = Decoder.decode(it, inW, inH, scale, w, h, groups) }
        val ms = (System.nanoTime() - t) / 1e6f
        avgMs = if (avgMs == 0f) ms else avgMs + 0.1f * (ms - avgMs)
        // telefón sa zahrial a nestíha -> prepni na rýchlejší model
        if (mode == Mode.AUTO && precise) {
            slow = if (avgMs > LIMIT_MS * 1.4f) slow + 1 else 0
            if (slow > 30) load(FAST)
        }
        return found
    }

    /** Zmenší obraz do vstupu modelu (poradie B, G, R, hodnoty 0–255). */
    private fun fill(src: ByteBuffer, stride: Int, w: Int, h: Int, inW: Int, inH: Int, scale: Float) {
        val plane = inW * inH
        val dw = min(inW, (w * scale + 0.01f).toInt())
        val dh = min(inH, (h * scale + 0.01f).toInt())
        if (row.size < w * 4) { row = ByteArray(w * 4); row2 = ByteArray(w * 4) }
        for (y in 0 until inH) {
            val at = y * inW
            if (y < dh) {
                val fy = ((y + 0.5f) / scale - 0.5f).coerceIn(0f, h - 1f)
                val y0 = fy.toInt()
                val wy = fy - y0
                read(src, y0 * stride, row, w)
                read(src, min(h - 1, y0 + 1) * stride, row2, w)
                for (x in 0 until dw) {
                    val fx = ((x + 0.5f) / scale - 0.5f).coerceIn(0f, w - 1f)
                    val x0 = fx.toInt()
                    val wx = fx - x0
                    val a = x0 * 4
                    val b = min(w - 1, x0 + 1) * 4
                    for (c in 0..2) {
                        val top = (row[a + c].toInt() and 255) * (1 - wx) + (row[b + c].toInt() and 255) * wx
                        val bot = (row2[a + c].toInt() and 255) * (1 - wx) + (row2[b + c].toInt() and 255) * wx
                        input.put((2 - c) * plane + at + x, top * (1 - wy) + bot * wy)
                    }
                }
            }
            for (x in (if (y < dh) dw else 0) until inW) for (c in 0..2) input.put(c * plane + at + x, 114f)
        }
    }

    private fun read(src: ByteBuffer, pos: Int, into: ByteArray, w: Int) {
        src.position(pos)
        src.get(into, 0, w * 4)
    }

    companion object {
        const val LONG = 640
        const val SHORT = 384
        const val LIMIT_MS = 130L
        private const val FAST = "nano.onnx"
        private const val PRECISE = "tiny.onnx"
    }
}
