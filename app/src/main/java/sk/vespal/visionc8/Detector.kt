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
import sk.vespal.visionc8.core.Pic

/** Rozpoznávanie objektov priamo v telefóne. Volá sa iba z jedného vlákna. */
class Detector(private val ctx: Context) {
    enum class Mode { AUTO, FAST, PRECISE }

    private val env = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null
    private var loaded = ""
    private var loadedFor: Mode? = null
    private val input: FloatBuffer =
        ByteBuffer.allocateDirect(LONG * SHORT * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var slow = 0

    /** priemerný čas jedného rozpoznania v ms */
    var avgMs = 0f; private set
    /** priemerný čas prípravy obrazu v ms – pri 4K ukáže, či telefón stíha */
    var fillMs = 0f; private set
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

    fun detect(pic: Pic, groups: Set<Group>, mode: Mode): List<Det> {
        prepare(mode)
        val w = pic.w; val h = pic.h
        val inW = if (w >= h) LONG else SHORT
        val inH = if (w >= h) SHORT else LONG
        val scale = min(inW.toFloat() / w, inH.toFloat() / h)
        val t0 = System.nanoTime()
        fill(pic, inW, inH, scale)
        val t = System.nanoTime()
        val f = (t - t0) / 1e6f
        fillMs = if (fillMs == 0f) f else fillMs + 0.1f * (f - fillMs)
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
    private fun fill(pic: Pic, inW: Int, inH: Int, scale: Float) {
        val plane = inW * inH
        val dw = min(inW, (pic.w * scale + 0.01f).toInt())
        val dh = min(inH, (pic.h * scale + 0.01f).toInt())
        val side = 1 / scale
        for (y in 0 until inH) for (x in 0 until inW) {
            val o = y * inW + x
            if (x < dw && y < dh) {
                val p = pic.area((x + 0.5f) * side, (y + 0.5f) * side, side)
                input.put(o, (p and 255).toFloat())
                input.put(plane + o, ((p shr 8) and 255).toFloat())
                input.put(2 * plane + o, ((p shr 16) and 255).toFloat())
            } else for (c in 0..2) input.put(c * plane + o, 114f)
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
