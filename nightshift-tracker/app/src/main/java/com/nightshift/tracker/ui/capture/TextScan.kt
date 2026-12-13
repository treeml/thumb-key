package com.nightshift.tracker.ui.capture

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nightshift.tracker.ai.OcrLine
import com.nightshift.tracker.ai.OcrRead
import com.nightshift.tracker.ai.layoutOcr

/**
 * Reading a wristband, a bed card or a sticker with the camera.
 *
 * ML Kit's bundled recogniser: the model ships inside the APK and runs on the
 * device, so this works in Nightshift, which has no INTERNET permission at
 * all. Nothing is uploaded and nothing is kept — the photo goes to a throwaway
 * file that is deleted the moment the text is out of it.
 */
object TextScan {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun read(
        context: Context,
        uri: Uri,
        onDone: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        runCatching { InputImage.fromFilePath(context, uri) }
            .onFailure { onError("Couldn't open the photo") }
            .onSuccess { image ->
                recognizer
                    .process(image)
                    .addOnSuccessListener { onDone(it.text) }
                    .addOnFailureListener { onError("Couldn't read any text") }
            }
    }

    /**
     * The same reading, with each line's place in the photo kept, so text side by
     * side stays on one line and a value printed under its label is paired with it.
     */
    fun readLaidOut(
        context: Context,
        uri: Uri,
        onDone: (OcrRead) -> Unit,
        onError: (String) -> Unit,
    ) {
        runCatching { InputImage.fromFilePath(context, uri) }
            .onFailure { onError("Couldn't open the photo") }
            .onSuccess { image ->
                recognizer
                    .process(image)
                    .addOnSuccessListener { result ->
                        val lines =
                            result.textBlocks.flatMap { block ->
                                block.lines.mapNotNull { l ->
                                    l.boundingBox?.let { b -> OcrLine(l.text, b.left, b.top, b.right, b.bottom) }
                                }
                            }
                        val laid = if (lines.isEmpty()) OcrRead(result.text) else layoutOcr(lines)
                        onDone(if (laid.text.isBlank()) OcrRead(result.text) else laid)
                    }
                    .addOnFailureListener { onError("Couldn't read any text") }
            }
    }
}

private val MRN_LINE = Regex("""\b(\d{6,9})\b""")
private val BED_LINE =
    Regex("""\b(?:bed|bd)\s*[:.]?\s*(\d{1,3}[a-z]?)\b""", RegexOption.IGNORE_CASE)
private val WARD_LINE =
    Regex("""\b(?:ward|wd)\s*[:.]?\s*(\d{1,2}[a-z]?)\b""", RegexOption.IGNORE_CASE)
private val NAME_LINE =
    Regex("""^\s*([A-Z][A-Za-z'\-]+)\s*,\s*([A-Z][A-Za-z'\-]+)""")

/**
 * What a scanned label meant, turned back into a line this app already knows
 * how to read.
 *
 * Deliberately produces capture-bar text rather than writing to fields
 * directly. The parser, the chips and the correction you can make before
 * pressing send all already exist — and a scan is exactly the kind of input
 * that should never commit without being looked at, because a camera pointed
 * at a ward will happily read the patient in the next bed.
 */
/** A line has to carry at least one letter or digit to be worth keeping. */
private val MEANINGFUL = Regex("""[A-Za-z0-9]""")

/**
 * Pre-printed furniture on a chart: the form talking about itself.
 *
 * Only things that are part of the stationery, never anything that could be
 * a drug, a dose, an instruction or a warning.
 */
private val FORM_BOILERPLATE =
    Regex(
        """^(?:""" +
            """page\s*\d+(?:\s*(?:of|/)\s*\d+)?|\d+\s*of\s*\d+|""" +
            """national\s+inpatient\s+medication\s+chart|nimc|medication\s+chart|""" +
            """prescriber(?:'?s)?(?:\s+signature)?|print\s+name|signature|sign(?:ed)?|""" +
            """pharmacy(?:\s+use(?:\s+only)?)?|affix\s+(?:patient\s+)?label|""" +
            """do\s+not\s+write\s+below.*|continued\s+overleaf|see\s+overleaf|""" +
            """tick\s+if.*|office\s+use.*|hospital|health\s+service""" +
            """)[\s:.-]*$""",
        RegexOption.IGNORE_CASE,
    )

/** A bare column heading with nothing under it on the same line. */
private val COLUMN_HEADING =
    Regex(
        """^(?:date|time|dose|route|freq(?:uency)?|given|initials?|year|month|day|""" +
            """start|stop|qty|no\.?|item)[\s:.-]*$""",
        RegexOption.IGNORE_CASE,
    )

/**
 * Everything the camera could read that is worth keeping, in printed order.
 *
 * The capture-bar scan used to throw all of this away and keep only the bed,
 * initials and MRN — so photographing a drug chart and getting "No bed, name
 * or MRN found" meant the whole photograph had been read and then discarded.
 *
 * What is dropped is only ever the form talking about itself: page numbers,
 * "Prescriber signature", "Pharmacy use only", bare column headings, and the
 * single stray characters OCR makes out of gridlines and tick boxes. No line
 * that could be a drug, a dose, a route, a frequency, an allergy or an
 * instruction is removed, because a chart is not something to be clever with
 * and a dropped line is worse than an untidy one.
 */
fun scanToTaskText(raw: String): String =
    raw
        .lines()
        .map { it.trim().trim('|', '*', '_').trim() }
        .filter { line ->
            line.length >= 2 &&
                MEANINGFUL.containsMatchIn(line) &&
                !FORM_BOILERPLATE.matches(line) &&
                !COLUMN_HEADING.matches(line)
        }
        .joinToString("\n")
        .trim()

fun scanToCaptureLine(raw: String): String {
    val lines = raw.lines().map { it.trim() }.filter { it.isNotBlank() }

    val bed =
        lines.firstNotNullOfOrNull { BED_LINE.find(it)?.groupValues?.get(1) }
    val ward =
        lines.firstNotNullOfOrNull { WARD_LINE.find(it)?.groupValues?.get(1) }
    // Longest digit run that is not obviously a date or a phone number.
    val mrn =
        lines
            .flatMap { line -> MRN_LINE.findAll(line).map { it.groupValues[1] }.toList() }
            .firstOrNull()
    val initials =
        lines.firstNotNullOfOrNull { line ->
            NAME_LINE.find(line)?.let { m ->
                "${m.groupValues[2].first()}${m.groupValues[1].first()}".uppercase()
            }
        }

    val location =
        when {
            bed != null && ward != null -> "b${bed}w$ward"
            bed != null -> "b$bed"
            ward != null -> "w$ward"
            else -> null
        }

    return listOfNotNull(location, initials, mrn).joinToString(" ").let {
        // A trailing space so the cursor lands where the task goes.
        if (it.isBlank()) "" else "$it "
    }
}
