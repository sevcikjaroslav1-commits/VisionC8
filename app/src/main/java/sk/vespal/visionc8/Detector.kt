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
    private var rows = ByteArray(0)
    private var acc = IntArray(0)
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

    /** Zmenší obraz do vstupu modelu (poradie B, G, R, hodnoty 0–255). Pri zmenšovaní priemeruje body. */
    private fun fill(src: ByteBuffer, stride: Int, w: Int, h: Int, inW: Int, inH: Int, scale: Float) {
        val plane = inW * inH
        val dw = min(inW, (w * scale + 0.01f).toInt())
        val dh = min(inH, (h * scale + 0.01f).toInt())
        val n = (1 / scale + 0.01f).toInt().coerceIn(1, 3)
        if (rows.size < w * 4 * n) rows = ByteArray(w * 4 * n)
        if (acc.size < dw * 3) acc = IntArray(dw * 3)
        val colAt = IntArray(dw) { min(w - n, ((it + 0.5f) / scale - n / 2f + 0.5f).toInt().coerceAtLeast(0)) * 4 }
        val div = 1f / (n * n)
        for (y in 0 until inH) {
            val at = y * inW
            if (y < dh) {
                val y0 = min(h - n, ((y + 0.5f) / scale - n / 2f + 0.5f).toInt().coerceAtLeast(0))
                java.util.Arrays.fill(acc, 0)
                for (j in 0 until n) {
                    src.position((y0 + j) * stride)
                    src.get(rows, 0, w * 4)
                    for (x in 0 until dw) {
                        var p = colAt[x]
                        var r = 0; var g = 0; var b = 0
                        for (i in 0 until n) {
                            r += rows[p].toInt() and 255; g += rows[p + 1].toInt() and 255; b += rows[p + 2].toInt() and 255
                            p += 4
                        }
                        acc[x * 3] += b; acc[x * 3 + 1] += g; acc[x * 3 + 2] += r
                    }
                }
                for (c in 0..2) { val o = c * plane + at; for (x in 0 until dw) input.put(o + x, acc[x * 3 + c] * div) }
            }
            for (c in 0..2) for (x in (if (y < dh) dw else 0) until inW) input.put(c * plane + at + x, 114f)
        }
    }

    companion object {
        const val LONG = 640
        const val SHORT = 384
        const val LIMIT_MS = 130L
        private const val FAST = "nano.onnx"
        private const val PRECISE = "tiny.onnx"
    }
}
