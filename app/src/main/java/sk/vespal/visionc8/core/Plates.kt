package sk.vespal.visionc8.core

/**
 * ŠPZ jedného sledovaného vozidla. Žije iba v pamäti spolu s vozidlom:
 * keď vozidlo zmizne z obrazu, zmizne aj ŠPZ. Nikam sa neukladá ani nezapisuje.
 */
class PlateVote {
    private val seen = HashMap<String, Int>()
    private var near = false
    var lastTryMs = 0L
    /** ukáže sa, až keď sa rovnako prečítala aspoň dvakrát a jasne prevažuje */
    var text: String? = null; private set
    val sure get() = (seen.values.maxOrNull() ?: 0) >= 4

    /** @param tiny malá tabuľka z diaľky: potrebuje viac rovnakých prečítaní */
    fun add(raw: String, tiny: Boolean = false) {
        if (!valid(raw)) return
        if (!tiny && !near) { near = true; seen.clear() }      // zblízka je čítanie presnejšie, začni odznova
        if (tiny && near) return
        seen[raw] = (seen[raw] ?: 0) + 1
        val top = seen.maxByOrNull { it.value }!!
        val second = seen.filter { it.key != top.key }.values.maxOrNull() ?: 0
        text = if (top.value >= (if (near) 2 else 3) && top.value >= 2 * second) pretty(top.key) else if (seen.size == 1) text else null
    }

    companion object {
        private val sk = Regex("([A-Z]{2})(\\d{3})([A-Z]{2})")
        fun valid(s: String) = s.length in 5..9 && s.any { it.isDigit() } && s.any { it.isLetter() }
        fun pretty(s: String): String = sk.matchEntire(s)?.let { "${it.groupValues[1]} ${it.groupValues[2]} ${it.groupValues[3]}" } ?: s
    }
}
