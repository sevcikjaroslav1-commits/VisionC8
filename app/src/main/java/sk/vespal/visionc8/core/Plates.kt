package sk.vespal.visionc8.core

/**
 * ŠPZ jedného sledovaného vozidla. Žije iba v pamäti spolu s vozidlom:
 * keď vozidlo zmizne z obrazu, zmizne aj ŠPZ. Nikam sa neukladá ani nezapisuje.
 */
class PlateVote {
    private val seen = HashMap<String, Int>()
    var lastTryMs = 0L
    /** ukáže sa, až keď sa rovnako prečítala aspoň dvakrát a jasne prevažuje */
    var text: String? = null; private set
    val sure get() = (seen.values.maxOrNull() ?: 0) >= 4

    fun add(raw: String) {
        if (!valid(raw)) return
        seen[raw] = (seen[raw] ?: 0) + 1
        val top = seen.maxByOrNull { it.value }!!
        val second = seen.filter { it.key != top.key }.values.maxOrNull() ?: 0
        text = if (top.value >= 2 && top.value >= 2 * second) pretty(top.key) else null
    }

    companion object {
        private val sk = Regex("([A-Z]{2})(\\d{3})([A-Z]{2})")
        fun valid(s: String) = s.length in 5..9 && s.any { it.isDigit() } && s.any { it.isLetter() }
        fun pretty(s: String): String = sk.matchEntire(s)?.let { "${it.groupValues[1]} ${it.groupValues[2]} ${it.groupValues[3]}" } ?: s
    }
}
