package com.nightshift.tracker.ai

/**
 * Where the patient is, read on the phone from the photo. Never sent.
 *
 * Canberra Hospital writes locations a few ways, and these are the ones read here:
 * - "B05 7A B6": building 5 (the new building), ward 7A, bed 6. A "B0" code
 *   before the ward is the building; a "B" code after the ward is the bed, so
 *   "7A B06" is still bed 6.
 *   "TCHB05" and "TCH B05" are the same building ("TCH" is the hospital).
 * - "5A B6": ward 5A, bed 6, main building.
 * - "12B-R03-B02", "12B Rm 3 Bed 2": ward, room, bed.
 * - "Location: 12B/03/02", "Ward 9B Bed 12", "Rm 3 Bed 2".
 */
data class Where(
    val building: String = "",
    val ward: String = "",
    val room: String = "",
    val bed: String = "",
)

private const val SEP = """[\s\-/.,|]+"""
private const val END = """(?![A-Za-z0-9])"""
private const val START = """(?<![A-Za-z0-9])"""

/** "B05", "Bldg 5", "Building 5", but not a "B06" straight after a ward code, which is a bed. */
internal val BUILDING =
    Regex("""$START(?<!\d[A-Z][\s\-/.,|])(?<!\d[A-Z]{2}[\s\-/.,|])(?:(?:TCH[\s\-]?)?B0\d|(?i:bldg|building)\s*\.?\s*\d{1,2})$END""")

/** One ward, optional room, bed code: "B05 7A B6", "12B-R03-B02", "5A Rm 3 Bed 2". */
internal val LOCATION_CODE =
    Regex(
        """$START(?:(?:TCH[\s\-]?)?(B0\d)$SEP)?(\d{1,2}[A-Z]{1,2})$SEP""" +
            """(?:(?:R|(?i:rm|room))\s*\.?\s*(\d{1,3}[A-Z]?)$SEP)?""" +
            """(?:(?:(?i:bed)|Bd)\s*\.?\s*(\d{1,3}[A-Z]?)|B(\d{1,3}[A-Z]?))$END""",
    )

private const val TOK_CODE = """(?:[A-Za-z]{0,4}\d{1,3}[A-Za-z]{0,2}|(?i:bed|rm|room|ward|wd|bldg|building))"""

/** A letters-only ward ("ICU") only as the first word, so a following "SOB" stays clinical text. */
private const val TOK_FIRST = """(?:$TOK_CODE|[A-Z]{2,5})"""

/** "Location: 12B-R03-B02": the value is read token by token. */
internal val LOCATION_LABEL =
    Regex("""(?i:\b(?:current\s+|bed\s+)?(?:location|loc))\s*[:\-]\s*($TOK_FIRST(?:[\s\-/.,]+$TOK_CODE){0,5})""")

/**
 * "Ward 9B", and DHR's "Ward:TCH 10A" or "Ward:TCHB05 7A": "TCH" is the hospital
 * and "B05" the building, so neither is ever the ward.
 */
private val WARD_LABEL =
    Regex(
        """(?i:\b(?:ward|wd))\s*[:.#\-]?\s*(?:TCH[\s\-]?)?(?:(B0\d)[\s\-]?)?""" +
            """(?!TCH$END)([A-Za-z]{0,3}\d{1,2}[A-Za-z]{0,2}|[A-Z]{2,5})$END""",
    )
private val ROOM_LABEL = Regex("""(?i:\b(?:room|rm))\s*[:.#\-]?\s*(\d{1,3}[A-Za-z]?)$END""")
/** "Bd" counts as bed only written that way: "bd" and "BD" are twice daily on a drug chart. */
private val BED_LABEL = Regex("""(?:(?i:\bbed)|\bBd)\s*[:.#\-]?\s*(\d{1,3}[A-Za-z]?)$END""")

/**
 * Every way a location is written, for the scrub: the labels with their values.
 * This takes "bd 2" out too, even though that is often twice daily: a lost
 * dose count is better than a bed number going out.
 */
internal val LOCATION_WORDS =
    Regex(
        """(?i:\b(?:ward|wd|bed|bd|room|rm))\s*[:.#\-]?\s*(?:TCH[\s\-]?)?(?:B0\d[\s\-]?)?""" +
            """(?:[A-Za-z]{0,3}\d{1,3}[A-Za-z]{0,2}|[A-Z]{2,5})$END""",
    )

/** "02" is 2, "07A" is 7A. */
internal fun dropZeros(v: String): String {
    val m = Regex("""0*(\d+)([A-Za-z]*)""").matchEntire(v.trim()) ?: return v.trim().uppercase()
    return (m.groupValues[1] + m.groupValues[2]).uppercase()
}

/** "B05", "Bldg 5" and "building 05" are all "B05". */
internal fun buildingCode(v: String): String {
    val n = v.substringAfterLast('B', v).filter(Char::isDigit).toIntOrNull() ?: return v.trim().uppercase()
    return "B" + n.toString().padStart(2, '0')
}

fun parseLocation(raw: String): Where {
    var w = LOCATION_LABEL.find(raw)?.let { locationValue(it.groupValues[1]) } ?: Where()

    val code = LOCATION_CODE.find(raw)
    code?.let { m ->
        val g = m.groupValues
        w =
            w.copy(
                building = w.building.ifBlank { g[1].takeIf(String::isNotBlank)?.let(::buildingCode).orEmpty() },
                ward = w.ward.ifBlank { dropZeros(g[2]) },
                room = w.room.ifBlank { g[3].takeIf(String::isNotBlank)?.let(::dropZeros).orEmpty() },
                bed = w.bed.ifBlank { dropZeros(g[4].ifBlank { g[5] }) },
            )
    }
    if (w.ward.isBlank()) {
        WARD_LABEL.find(raw)?.let {
            w = w.copy(ward = dropZeros(it.groupValues[2]))
            if (w.building.isBlank() && it.groupValues[1].isNotBlank()) w = w.copy(building = buildingCode(it.groupValues[1]))
        }
    }
    if (w.room.isBlank()) ROOM_LABEL.find(raw)?.let { w = w.copy(room = dropZeros(it.groupValues[1])) }
    if (w.bed.isBlank()) BED_LABEL.find(raw)?.let { w = w.copy(bed = dropZeros(it.groupValues[1])) }
    // A "B02" inside a ward, room, bed code is that code's bed, never a building.
    if (w.building.isBlank()) {
        BUILDING.findAll(raw)
            .firstOrNull { b -> code == null || b.range.first > code.range.last || b.range.last < code.range.first }
            ?.let { w = w.copy(building = buildingCode(it.value)) }
    }
    return w
}

/** Reads "12B-R03-B02", "B05 7A B6" or "12B/03/02" after a "Location:" label. */
private fun locationValue(value: String): Where {
    val tokens = value.split(Regex(SEP)).filter { it.isNotBlank() }.map { it.uppercase() }
    var building = ""
    var ward = ""
    var letterWard = ""
    var room = ""
    var bed = ""
    val numbers = mutableListOf<String>()
    var next: String? = null
    for (t in tokens) {
        val pending = next
        next = null
        when {
            t == "TCH" -> Unit
            pending == "building" && t.all(Char::isDigit) -> building = buildingCode(t)
            pending == "room" && t.first().isDigit() -> room = dropZeros(t)
            pending == "bed" && t.first().isDigit() -> bed = dropZeros(t)
            pending == "ward" -> ward = dropZeros(t)
            t == "BLDG" || t == "BUILDING" -> next = "building"
            t == "RM" || t == "ROOM" -> next = "room"
            t == "BED" -> next = "bed"
            t == "WARD" || t == "WD" -> next = "ward"
            Regex("""(?:TCH)?B0\d""").matches(t) && ward.isBlank() && letterWard.isBlank() -> building = buildingCode(t)
            Regex("""R\d{1,3}[A-Z]?""").matches(t) -> room = dropZeros(t.drop(1))
            Regex("""B\d{1,3}[A-Z]?""").matches(t) -> bed = dropZeros(t.drop(1))
            Regex("""\d{1,2}[A-Z]{1,2}""").matches(t) && ward.isBlank() -> ward = dropZeros(t)
            Regex("""[A-Z]{2,5}""").matches(t) && letterWard.isBlank() -> letterWard = t
            t.all(Char::isDigit) -> numbers += dropZeros(t)
        }
    }
    if (ward.isBlank()) ward = letterWard
    if (bed.isBlank() && room.isBlank() && numbers.size >= 2) {
        room = numbers[numbers.size - 2]
        bed = numbers.last()
    } else if (bed.isBlank() && numbers.isNotEmpty()) {
        bed = numbers.last()
    }
    return Where(building, ward, room, bed)
}
