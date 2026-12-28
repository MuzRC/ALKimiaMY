package com.muzrc.alkimiamy.core.craft

import java.util.Locale

/**
 * Deterministic US-English text normalization, anti-duplicate matching,
 * category sanitization, and Android 8 (API 26) safe emoji validation.
 */
object TextNormalizer {

    val VALID_CATEGORIES: Set<String> = setOf(
        "water", "fire", "earth", "wind", "life", "human", "tech", "cosmic", "misc"
    )

    private val LEADING_ARTICLES = listOf("the ", "a ", "an ")

    // Unambiguous UK -> US spelling normalization and direct duplicate aliases
    private val WORD_ALIASES: Map<String, String> = mapOf(
        "vapour" to "vapor",
        "colour" to "color",
        "colours" to "colors",
        "aeroplane" to "airplane",
        "aluminium" to "aluminum",
        "armour" to "armor",
        "harbour" to "harbor",
        "humour" to "humor",
        "labour" to "labor",
        "neighbour" to "neighbor",
        "odour" to "odor",
        "rumour" to "rumor",
        "savour" to "savor",
        "valour" to "valor",
        "vigour" to "vigor",
        "centre" to "center",
        "fibre" to "fiber",
        "litre" to "liter",
        "metre" to "meter",
        "theatre" to "theater",
        "defence" to "defense",
        "licence" to "license",
        "offence" to "offense",
        "grey" to "gray",
        "tyre" to "tire",
        "plough" to "plow",
        "mould" to "mold",
        "sulphur" to "sulfur",
        "artefact" to "artifact",
        "jewellery" to "jewelry",
        "marvellous" to "marvelous",
        "traveller" to "traveler",
        "woollen" to "woolen",
        "doughnut" to "donut",
        "flames" to "fire",
        "flame" to "fire",
        "h2o" to "water"
    )

    private val KNOWN_ACRONYMS: Set<String> = setOf(
        "AI", "DNA", "RNA", "UFO", "CPU", "GPU", "LED", "LCD", "VR", "AR",
        "TV", "GPS", "USB", "EMP", "TNT", "BBQ", "DJ", "IQ", "UV", "CO2"
    )

    // Words ending in 's' that must never be stripped to a broken stem
    private val SINGULAR_EXCEPTIONS: Set<String> = setOf(
        "gas", "glass", "grass", "bus", "lens", "news", "mars", "venus", "uranus",
        "atlas", "chaos", "cosmos", "cactus", "octopus", "virus", "fungus", "moss",
        "chess", "boss", "cross", "dress", "press", "stress", "compass", "canvas",
        "oasis", "iris", "ibis", "axis", "basis", "crisis", "thesis", "species",
        "series", "physics", "optics", "robotics", "electronics", "genetics",
        "mathematics", "economics", "politics", "ethics", "acoustics", "hydraulics",
        "aerodynamics", "thermodynamics", "jeans", "scissors", "pliers", "binoculars",
        "sunglasses", "glasses", "pants", "shorts", "stairs", "woods", "goods",
        "hummus", "citrus", "lotus", "walrus", "platypus", "hippopotamus",
        "rhinoceros", "albatross", "pegasus", "cerberus", "icarus", "zeus", "hades",
        "ares", "hermes", "helios", "chronos", "thanatos", "anubis", "osiris",
        "horus", "isis", "polaris", "sirius", "antares", "deimos", "phobos", "abyss"
    )

    fun canonicalPairKey(idA: String, idB: String): String {
        val a = idA.trim().lowercase(Locale.US)
        val b = idB.trim().lowercase(Locale.US)
        return if (a <= b) "$a::$b" else "$b::$a"
    }

    fun sortedPair(idA: String, idB: String): Pair<String, String> {
        val a = idA.trim().lowercase(Locale.US)
        val b = idB.trim().lowercase(Locale.US)
        return if (a <= b) a to b else b to a
    }

    /**
     * Cleans an AI or user-provided element name into a crisp US-English title.
     * Returns null if empty, malformed, or excessively long.
     */
    fun sanitizeDisplayName(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("[`*_#\"\\[\\]{}<>|~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ',', '!', '?', ':', ';', '-')
            .trim()

        if (cleaned.isEmpty() || cleaned.length > 32) return null

        val words = cleaned.split(" ").filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 4) return null

        val normalizedWords = words.mapIndexed { idx, token ->
            val lower = token.lowercase(Locale.US)
            val replaced = WORD_ALIASES[lower] ?: token
            val upper = replaced.uppercase(Locale.US)
            when {
                KNOWN_ACRONYMS.contains(upper) -> upper
                idx > 0 && lower in setOf("of", "and", "in", "on", "the") -> lower
                else -> replaced.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                }
            }
        }
        val result = normalizedWords.joinToString(" ").trim()
        return if (result.length in 1..32) result else null
    }

    /**
     * Produces the strict deduplication key stored with a UNIQUE index in Room.
     * Examples: "The Moon" -> "moon", "Ice-Cream" / "Ice Cream" -> "icecream",
     * "Water Vapour" -> "watervapor".
     */
    fun normalizeKey(name: String): String {
        var text = name.trim().lowercase(Locale.US)
        for (article in LEADING_ARTICLES) {
            if (text.startsWith(article) && text.length > article.length + 1) {
                text = text.removePrefix(article).trim()
                break
            }
        }
        val mappedWords = text
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map { WORD_ALIASES[it] ?: it }

        return mappedWords.joinToString("")
    }

    /**
     * Produces a clean canonical element ID slug (e.g. "Black Hole" -> "black_hole").
     */
    fun toSlugId(name: String): String {
        var text = name.trim().lowercase(Locale.US)
        for (article in LEADING_ARTICLES) {
            if (text.startsWith(article) && text.length > article.length + 1) {
                text = text.removePrefix(article).trim()
                break
            }
        }
        val slug = text
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map { WORD_ALIASES[it] ?: it }
            .joinToString("_")
            .take(40)
            .trim('_')

        return slug.ifEmpty { "element_${System.currentTimeMillis()}" }
    }

    /**
     * Generates safe candidate singular normalizedKeys to check against existing DB rows.
     * A singular match is only adopted if that singular element already exists in Room.
     */
    fun candidateSingularKeys(normalizedKey: String): List<String> {
        if (normalizedKey.length < 4 || SINGULAR_EXCEPTIONS.contains(normalizedKey)) {
            return emptyList()
        }
        val candidates = LinkedHashSet<String>()

        if (normalizedKey.endsWith("ies") && normalizedKey.length >= 5) {
            candidates.add(normalizedKey.dropLast(3) + "y")
        }
        if (normalizedKey.endsWith("ves") && normalizedKey.length >= 5) {
            candidates.add(normalizedKey.dropLast(3) + "f")
            candidates.add(normalizedKey.dropLast(3) + "fe")
        }
        if (normalizedKey.endsWith("ches") ||
            normalizedKey.endsWith("shes") ||
            normalizedKey.endsWith("xes") ||
            normalizedKey.endsWith("zes") ||
            normalizedKey.endsWith("oes")
        ) {
            if (normalizedKey.length >= 5) {
                candidates.add(normalizedKey.dropLast(2))
            }
        }
        if (normalizedKey.endsWith("s") &&
            !normalizedKey.endsWith("ss") &&
            !normalizedKey.endsWith("us") &&
            !normalizedKey.endsWith("is")
        ) {
            candidates.add(normalizedKey.dropLast(1))
        }
        candidates.remove(normalizedKey)
        return candidates.toList()
    }

    fun sanitizeCategory(raw: String?): String {
        val clean = raw?.trim()?.lowercase(Locale.US) ?: return "misc"
        if (VALID_CATEGORIES.contains(clean)) return clean
        return when (clean) {
            "ocean", "sea", "ice", "liquid", "aqua", "rain" -> "water"
            "heat", "lava", "energy", "flame", "plasma", "magma" -> "fire"
            "rock", "stone", "mineral", "metal", "ground", "geo", "land" -> "earth"
            "air", "sky", "weather", "storm", "gas", "cloud" -> "wind"
            "nature", "plant", "animal", "biology", "creature", "organic", "forest" -> "life"
            "food", "culture", "tool", "building", "society", "history", "art", "myth" -> "human"
            "science", "machine", "digital", "cyber", "invention", "vehicle", "physics" -> "tech"
            "space", "astronomy", "planet", "star", "galaxy", "universe", "magic" -> "cosmic"
            else -> "misc"
        }
    }

    fun categoryFallbackEmoji(category: String): String = when (sanitizeCategory(category)) {
        "water" -> "\uD83D\uDCA7"
        "fire" -> "\uD83D\uDD25"
        "earth" -> "\uD83C\uDF0D"
        "wind" -> "\uD83D\uDCA8"
        "life" -> "\uD83C\uDF3F"
        "human" -> "\uD83C\uDFDB\uFE0F"
        "tech" -> "\u2699\uFE0F"
        "cosmic" -> "\u2B50"
        else -> "\u2728"
    }

    /**
     * Validates that the supplied emoji is a single classic symbol supported by Android 8.0 (API 26)
     * without ZWJ sequences or newer Emoji 12+ codepoints that render as missing boxes.
     */
    fun sanitizeEmojiForAndroid8(raw: String?, category: String): String {
        if (raw.isNullOrBlank()) return categoryFallbackEmoji(category)
        val trimmed = raw.trim()
        // Reject ZWJ composite sequences (often split or show boxes on Android 8)
        if (trimmed.contains('\u200D')) {
            return categoryFallbackEmoji(category)
        }

        val firstCp = trimmed.codePointAt(0)
        // Reject plain ASCII letters, numbers, punctuation
        if (firstCp < 0x2000) {
            return categoryFallbackEmoji(category)
        }
        if (!isAndroid8SafeEmojiCodePoint(firstCp)) {
            return categoryFallbackEmoji(category)
        }

        val sb = StringBuilder()
        sb.appendCodePoint(firstCp)
        val firstLen = Character.charCount(firstCp)
        // Preserve optional FE0F variation selector right after base symbol
        if (trimmed.length > firstLen && trimmed[firstLen] == '\uFE0F') {
            sb.append('\uFE0F')
        }
        return sb.toString()
    }

    private fun isAndroid8SafeEmojiCodePoint(cp: Int): Boolean {
        return when (cp) {
            in 0x231A..0x23FA -> true
            in 0x2600..0x27BF -> true
            0x2B50, 0x2B55 -> true
            in 0x1F300..0x1F5FF -> true // Classic Weather, Earth, Nature, Food, Objects
            in 0x1F600..0x1F64F -> true // Classic Smileys
            in 0x1F680..0x1F6FF -> true // Transport & Map
            in 0x1F910..0x1F96B -> true // Safe Unicode 9/10 subset present in Android 8
            in 0x1F980..0x1F997 -> true // Classic animals added by Emoji 5.0
            else -> false // Excludes Emoji 11-15 (0x1FA00+) and skin-tone modifiers
        }
    }

    /**
     * Validates and sanitizes a one-time player nickname (3..18 printable ASCII/basic chars).
     */
    fun sanitizeNickname(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val clean = raw
            .replace(Regex("[^a-zA-Z0-9 _.-]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (clean.length in 3..18) clean else null
    }
}
