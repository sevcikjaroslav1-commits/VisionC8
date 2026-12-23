package sk.vespal.visionc8.core

/** Skupina objektov = jeden prepínač v nastaveniach a jedna farba rámčeka. */
enum class Group(val sk: String, val en: String, val color: Int) {
    CAR("Autá", "Cars", 0xFF4ADE6A.toInt()),
    TRUCK("Nákladiaky", "Trucks", 0xFF4ADE6A.toInt()),
    MOTO("Motorky", "Motorbikes", 0xFF4ADE6A.toInt()),
    PERSON("Ľudia", "People", 0xFFFF5A47.toInt()),
    BIKE("Bicykle", "Bicycles", 0xFF5CD0F0.toInt()),
    ANIMAL("Zvieratá", "Animals", 0xFFFFFFFF.toInt()),
    ROAD("Semafory a stopky", "Lights and stop signs", 0xFF5CD0F0.toInt()),
    THING("Veci v dome", "Household items", 0xFF5CD0F0.toInt())
}

/**
 * @param id číslo triedy v dátach COCO
 * @param height bežná skutočná výška v metroch – z nej sa odhaduje vzdialenosť
 * @param fixed vec, ktorá sa sama nehýbe (vždy 0 km/h)
 */
class Kind(val id: Int, val group: Group, val sk: String, val en: String, val height: Float, val fixed: Boolean = false)

object Kinds {
    val all = listOf(
        Kind(0, Group.PERSON, "Človek", "Person", 1.70f),
        Kind(1, Group.BIKE, "Bicykel", "Bicycle", 1.05f),
        Kind(2, Group.CAR, "Auto", "Car", 1.50f),
        Kind(3, Group.MOTO, "Motorka", "Motorbike", 1.20f),
        Kind(5, Group.TRUCK, "Autobus", "Bus", 3.10f),
        Kind(6, Group.TRUCK, "Vlak", "Train", 3.80f),
        Kind(7, Group.TRUCK, "Nákladiak", "Truck", 2.90f),
        Kind(9, Group.ROAD, "Semafor", "Traffic light", 0.90f, true),
        Kind(11, Group.ROAD, "Stopka", "Stop sign", 0.75f, true),
        Kind(13, Group.THING, "Lavička", "Bench", 0.85f, true),
        Kind(14, Group.ANIMAL, "Vták", "Bird", 0.22f),
        Kind(15, Group.ANIMAL, "Mačka", "Cat", 0.30f),
        Kind(16, Group.ANIMAL, "Pes", "Dog", 0.55f),
        Kind(17, Group.ANIMAL, "Kôň", "Horse", 1.80f),
        Kind(18, Group.ANIMAL, "Ovca", "Sheep", 0.85f),
        Kind(19, Group.ANIMAL, "Krava", "Cow", 1.45f),
        Kind(21, Group.ANIMAL, "Medveď", "Bear", 1.10f),
        Kind(24, Group.THING, "Batoh", "Backpack", 0.45f, true),
        Kind(28, Group.THING, "Kufor", "Suitcase", 0.65f, true),
        Kind(32, Group.THING, "Lopta", "Ball", 0.22f),
        Kind(39, Group.THING, "Fľaša", "Bottle", 0.27f, true),
        Kind(41, Group.THING, "Hrnček", "Cup", 0.10f, true),
        Kind(56, Group.THING, "Stolička", "Chair", 0.90f, true),
        Kind(57, Group.THING, "Gauč", "Couch", 0.85f, true),
        Kind(58, Group.THING, "Kvet", "Plant", 0.55f, true),
        Kind(59, Group.THING, "Posteľ", "Bed", 0.80f, true),
        Kind(60, Group.THING, "Stôl", "Table", 0.75f, true),
        Kind(62, Group.THING, "Televízor", "TV", 0.65f, true),
        Kind(63, Group.THING, "Notebook", "Laptop", 0.24f, true),
        Kind(67, Group.THING, "Mobil", "Phone", 0.15f, true),
        Kind(72, Group.THING, "Chladnička", "Fridge", 1.75f, true),
        Kind(74, Group.THING, "Hodiny", "Clock", 0.30f, true)
    )
    private val byId = arrayOfNulls<Kind>(80).also { a -> all.forEach { a[it.id] = it } }
    operator fun get(id: Int): Kind? = byId.getOrNull(id)
}
