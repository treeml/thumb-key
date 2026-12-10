package com.nightshift.tracker.ui.capture

import com.nightshift.tracker.data.Bed

/**
 * What a capture did to a bed, so it can be put back.
 *
 * [before] is the bed as it was — or null if this capture created it. Only the
 * patient name and MRN are ever restored from it, because those are the only
 * fields a capture writes.
 */
data class BedUndo(
    val bedId: String,
    val before: Bed?,
)

/**
 * The receipt for one send from the capture bar.
 *
 * A typed line is taken apart — bed here, MRN there, the rest into a task —
 * and for a long time none of that was shown, so a number filed on the wrong
 * bed or under the wrong heading was only found later, if at all. The receipt
 * says where each piece went, at the moment it went there, and carries enough
 * to take the whole send back.
 */
data class CaptureReceipt(
    val id: Long,
    val summary: String,
    /** The line exactly as typed, handed back to the bar on undo. */
    val raw: String,
    val jobIds: List<String>,
    val beds: List<BedUndo>,
)
