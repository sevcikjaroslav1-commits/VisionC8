package sk.vespal.visionc8.core

import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Rámček v pixeloch obrazu z kamery. */
data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    fun moved(dx: Float, dy: Float) = Box(l + dx, t + dy, r + dx, b + dy)
    fun iou(o: Box): Float {
        val iw = min(r, o.r) - max(l, o.l)
        val ih = min(b, o.b) - max(t, o.t)
        if (iw <= 0 || ih <= 0) return 0f
        val i = iw * ih
        return i / (w * h + o.w * o.h - i)
    }
}

class Det(val box: Box, val kind: Kind, val score: Float)

/** Výstup modelu YOLOX -> zoznam objektov. */
object Decoder {
    private const val FIELDS = 85

    /** @param inW,inH vstup modelu, @param scale zmenšenie obrazu pri vkladaní do vstupu */
    fun decode(
        out: FloatBuffer, inW: Int, inH: Int, scale: Float, imgW: Int, imgH: Int,
        groups: Set<Group>, minScore: Float = 0.15f
    ): List<Det> {
        val found = ArrayList<Det>()
        var row = 0
        for (stride in intArrayOf(8, 16, 32)) {
            for (gy in 0 until inH / stride) for (gx in 0 until inW / stride) {
                val o = row++ * FIELDS
                val obj = out.get(o + 4)
                if (obj < minScore) continue
                var best: Kind? = null
                var bestP = 0f
                for (k in Kinds.all) {
                    val p = out.get(o + 5 + k.id)
                    if (p > bestP) { bestP = p; best = k }
                }
                val score = obj * bestP
                val kind = best ?: continue
                if (score < minScore || kind.group !in groups) continue
                val cx = (out.get(o) + gx) * stride / scale
                val cy = (out.get(o + 1) + gy) * stride / scale
                val w = exp(out.get(o + 2)) * stride / scale
                val h = exp(out.get(o + 3)) * stride / scale
                val b = Box(
                    max(0f, cx - w / 2), max(0f, cy - h / 2),
                    min(imgW.toFloat(), cx + w / 2), min(imgH.toFloat(), cy + h / 2)
                )
                if (b.w > 3 && b.h > 3) found += Det(b, kind, score)
            }
        }
        return nms(found)
    }

    /** Odstráni zdvojené rámčeky v rámci skupiny (auto/nákladiak sa model občas pomýli). */
    fun nms(dets: List<Det>, limit: Float = 0.5f): List<Det> {
        val keep = ArrayList<Det>()
        for (d in dets.sortedByDescending { it.score }) {
            if (keep.none { similar(it.kind, d.kind) && it.box.iou(d.box) > limit }) keep += d
        }
        return keep
    }

    fun similar(a: Kind, b: Kind) = a.group == b.group || (vehicle(a) && vehicle(b))
    fun vehicle(k: Kind) = k.group == Group.CAR || k.group == Group.TRUCK
}
