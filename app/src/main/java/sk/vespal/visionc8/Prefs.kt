package sk.vespal.visionc8

import android.content.Context
import android.graphics.RectF
import java.util.Locale
import sk.vespal.visionc8.core.Group
import sk.vespal.visionc8.core.Kind

/** Nastavenia uložené iba v telefóne. */
class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("visionc8", Context.MODE_PRIVATE)

    var sk: Boolean
        get() = p.getBoolean("sk", Locale.getDefault().language in listOf("sk", "cs"))
        set(v) = p.edit().putBoolean("sk", v).apply()

    fun flag(key: String, def: Boolean) = p.getBoolean(key, def)
    fun save(key: String, v: Boolean) = p.edit().putBoolean(key, v).apply()

    val groups: Set<Group> get() = Group.entries.filter { p.getBoolean("g_" + it.name, true) }.toSet()
    fun toggle(g: Group) = p.edit().putBoolean("g_" + g.name, g !in groups).apply()

    var mode: Detector.Mode
        get() = Detector.Mode.entries[p.getInt("mode", 0).coerceIn(0, 2)]
        set(v) = p.edit().putInt("mode", v.ordinal).apply()

    /** zóna v pomere k obrazu 0–1 */
    var zone: RectF
        get() = RectF(p.getFloat("zl", 0.35f), p.getFloat("zt", 0.45f), p.getFloat("zr", 0.65f), p.getFloat("zb", 0.95f))
        set(z) = p.edit().putFloat("zl", z.left).putFloat("zt", z.top).putFloat("zr", z.right).putFloat("zb", z.bottom).apply()

    fun t(slovak: String, english: String) = if (sk) slovak else english
    fun name(k: Kind) = t(k.sk, k.en)
    fun name(g: Group) = t(g.sk, g.en)
}
