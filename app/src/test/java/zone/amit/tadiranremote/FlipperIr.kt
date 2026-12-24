package zone.amit.tadiranremote

/**
 * Parses a Flipper "IR signals file" into a map from signal name to mark/space durations in µs.
 * Only `type: raw` signals are supported; that is all the SmartIR fixture contains.
 */
fun parseFlipperIr(text: String): Map<String, IntArray> {
    val signals = LinkedHashMap<String, IntArray>()
    var name: String? = null
    for (line in text.lineSequence()) {
        val value = line.substringAfter(':', "").trim()
        when (line.substringBefore(':').trim()) {
            "name" -> name = value
            "data" -> {
                val pattern = value.split(' ').filter { it.isNotEmpty() }.map { it.toInt() }
                signals[requireNotNull(name) { "data line before any name" }] = pattern.toIntArray()
                name = null
            }
        }
    }
    return signals
}
