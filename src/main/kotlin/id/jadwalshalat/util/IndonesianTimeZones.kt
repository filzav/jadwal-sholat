package id.jadwalshalat.util

import java.time.ZoneId

/**
 * Maps Indonesian province/region names returned by Kemenag/myQuran to the corresponding
 * Indonesian time zone (WIB, WITA, or WIT).
 */
object IndonesianTimeZones {
    val ZONE_WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    val ZONE_WITA: ZoneId = ZoneId.of("Asia/Makassar")
    val ZONE_WIT: ZoneId = ZoneId.of("Asia/Jayapura")

    private val BALI_WORD_REGEX = Regex("\\bBALI\\b")

    private val WIT_KEYWORDS = listOf(
        "PAPUA",
        "MALUKU",
        "MALUT",
    )

    private val WITA_KEYWORDS = listOf(
        "NUSA TENGGARA",
        "NTB",
        "NTT",
        "SULAWESI",
        "GORONTALO",
        "SULUT",
        "SULTENG",
        "SULSEL",
        "SULTRA",
        "SULBAR",
        "KALIMANTAN SELATAN",
        "KALIMANTAN TIMUR",
        "KALIMANTAN UTARA",
        "KALSEL",
        "KALTIM",
        "KALTARA",
    )

    fun zoneIdForRegion(region: String?): ZoneId {
        val normalized = region.orEmpty().trim().uppercase()
        if (normalized.isEmpty()) {
            return ZONE_WIB
        }
        if (WIT_KEYWORDS.any { normalized.contains(it) }) {
            return ZONE_WIT
        }
        if (WITA_KEYWORDS.any { normalized.contains(it) } || BALI_WORD_REGEX.containsMatchIn(normalized)) {
            return ZONE_WITA
        }
        return ZONE_WIB
    }

    fun shortLabel(zoneId: ZoneId): String = when (zoneId) {
        ZONE_WIT -> "WIT"
        ZONE_WITA -> "WITA"
        ZONE_WIB -> "WIB"
        else -> zoneId.id
    }
}
