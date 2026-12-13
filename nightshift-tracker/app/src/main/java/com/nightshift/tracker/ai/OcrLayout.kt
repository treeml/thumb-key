package com.nightshift.tracker.ai

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One line of text the camera read, with where it sat in the photo (pixels). */
data class OcrLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val height: Int get() = max(1, bottom - top)
    val centreY: Int get() = (top + bottom) / 2
}

/**
 * The photo's text, put back in reading order.
 *
 * [text] is row by row, left to right, so "MRN 1234567" and "Bed 12" printed
 * side by side stay on one line instead of coming out as separate blocks.
 * [pairs] are labels whose value is printed underneath them, like a table
 * header ("MRN" over "1234567"), written out as "MRN: 1234567". Pairs are only
 * for reading who and where on the phone; they are never part of what is sent.
 */
data class OcrRead(
    val text: String,
    val pairs: String = "",
)

private val LABEL_ONLY =
    Regex(
        """(?i)(?:MRN|URN|UR|UR\s*No|MRN\s*No|Hosp(?:ital)?\s*No|Patient\s+ID|PID|Bed|Bed\s*No|Ward|Wd|Room|Rm|""" +
            """Location|Loc|Current\s+location|Bed\s+location|Name|Patient|Patient\s+name|Pt\s+name|""" +
            """Surname|Family\s+name|Given\s+names?|First\s+name|DOB|D\.O\.B|Date\s+of\s+birth|Age)\s*[:#.]?""",
    )

/**
 * Several photos for one job read as one page: their text one after another,
 * each photo's label pairs kept. Who and where come from the first photo that
 * has them, because the parser takes the first match.
 */
fun mergeReads(reads: List<OcrRead>): OcrRead =
    when (reads.size) {
        0 -> OcrRead("")
        1 -> reads.first()
        else ->
            OcrRead(
                reads.map { it.text.trim() }.filter { it.isNotBlank() }.joinToString("\n\n"),
                reads.map { it.pairs.trim() }.filter { it.isNotBlank() }.joinToString("\n"),
            )
    }

fun layoutOcr(lines: List<OcrLine>): OcrRead {
    val clean = lines.filter { it.text.isNotBlank() }
    if (clean.isEmpty()) return OcrRead("")

    // Rows: lines whose middles sit within half a line height of each other.
    val rows = mutableListOf<MutableList<OcrLine>>()
    for (line in clean.sortedBy { it.centreY }) {
        val row = rows.lastOrNull()
        if (row != null) {
            val rowCentre = row.map { it.centreY }.average()
            val rowHeight = row.maxOf { it.height }
            if (abs(line.centreY - rowCentre) <= 0.5 * max(line.height, rowHeight)) {
                row += line
                continue
            }
        }
        rows += mutableListOf(line)
    }
    val text = rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString("   ") { it.text.trim() } }

    // A label alone in its box, with its value in the box straight below it.
    val pairs =
        clean.mapNotNull { label ->
            if (!LABEL_ONLY.matches(label.text.trim())) return@mapNotNull null
            val below =
                clean
                    .filter { it !== label && it.top >= label.centreY && it.top - label.bottom <= 3 * label.height }
                    .filter { min(it.right, label.right + label.height) - max(it.left, label.left - label.height) > 0 }
                    .minByOrNull { it.top }
                    ?: return@mapNotNull null
            if (LABEL_ONLY.matches(below.text.trim())) return@mapNotNull null
            "${label.text.trim().trimEnd(':', '#', '.')}: ${below.text.trim()}"
        }
    return OcrRead(text, pairs.joinToString("\n"))
}
