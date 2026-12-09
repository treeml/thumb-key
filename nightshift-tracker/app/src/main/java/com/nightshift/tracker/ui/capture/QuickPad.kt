package com.nightshift.tracker.ui.capture

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightshift.tracker.BuildConfig
import com.nightshift.tracker.data.Job
import com.nightshift.tracker.data.PhraseUse
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.design.rememberTick
import com.nightshift.tracker.ui.isQuickPhrase
import com.nightshift.tracker.ui.theme.Outline
import com.nightshift.tracker.ui.theme.SoonYellow
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.Surface2
import com.nightshift.tracker.ui.theme.TextSecondary
import com.nightshift.tracker.ui.theme.UrgentRed

/** How many buttons the pad holds: six rows of three, with no scrolling. */
private const val PAD_SIZE = 18

/** Typed this many times, a phrase has earned a button of its own. */
private const val PAD_LEARN_AFTER = 3

/** What the pad offers before it knows anything about its owner. */
private val NIGHT_DEFAULTS =
    listOf(
        "Chase bloods", "Chase K", "Chase Mg",
        "Chase trop", "Chase gas", "Chase CXR",
        "ECG", "Cannula", "IDC",
        "Take bloods", "Chart fluids", "Rechart meds",
        "Analgesia", "Antiemetic", "Review patient",
        "Call family", "Discuss with reg", "Warfarin dose",
    )

private val URO_DEFAULTS =
    listOf(
        "Chase bloods", "Chase creatinine", "Chase MSU",
        "Chase CT", "Bladder scan", "TOV",
        "IDC change", "Flush catheter", "CBI check",
        "Take bloods", "Chart fluids", "Rechart meds",
        "Analgesia", "Discharge summary", "Scripts",
        "Book clinic", "Call family", "Discuss with reg",
    )

/**
 * The pad's buttons, most-used first.
 *
 * Starts as the default set in its printed order. Every job ever written
 * counts towards a button's rank — tapped from the pad or typed in the bar —
 * so the things done every night drift to the top, and a phrase typed three
 * times earns a button and pushes out a default that has never been used.
 * Only short, reusable phrases qualify, on the same rule as the chip row:
 * nothing long, and nothing carrying a patient's number.
 */
internal fun buildPadButtons(history: List<PhraseUse>): List<String> {
    val uses = history.associate { it.text.trim().lowercase() to it.uses }
    val defaults = if (BuildConfig.URO) URO_DEFAULTS else NIGHT_DEFAULTS
    val learned =
        history
            .filter { it.uses >= PAD_LEARN_AFTER }
            .map { it.text.trim() }
            .filter { isQuickPhrase(it) }
    return (defaults + learned)
        .distinctBy { it.lowercase() }
        .withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<String>> { uses[it.value.lowercase()] ?: 0 }
                .thenBy { it.index },
        ).map { it.value }
        .take(PAD_SIZE)
}

private val PAD_BED_PREFIX = Regex("""^(?:bed\s*|b)(?=\d)""", RegexOption.IGNORE_CASE)

/** "b56" and "bed 56" are bed 56, the same as they are in the capture bar. */
internal fun padBedLabel(input: String): String = input.trim().replace(PAD_BED_PREFIX, "").uppercase()

/**
 * Tap instead of type.
 *
 * Most of a night is the same dozen jobs for different people, and the slow
 * half of writing one down is the job, not the bed. So the patient is chosen
 * first — already, if the pad was opened from a bed — and then every tap is one
 * job for them. The pad stays open: "chase K, ECG, cannula" is three taps.
 *
 * Holding a button offers urgent or a deadline before adding. Everything added
 * is listed at the bottom with an undo, because a pad of buttons is the easiest
 * thing in the app to hit by accident.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickPad(
    initialBed: String,
    beds: List<String>,
    buttons: List<String>,
    added: List<Job>,
    onAdd: (bed: String, text: String, priority: Int, minutes: Int?) -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    var bed by remember { mutableStateOf(initialBed) }
    var armed by remember { mutableStateOf<String?>(null) }
    // Frozen while the pad is open. The ranking moves as jobs are added, and a
    // button that changes place under a thumb mid-run is a wrong job filed.
    val frozen = remember { buttons }
    val tick = rememberTick()
    val target = padBedLabel(bed)

    fun add(text: String, priority: Int = 2, minutes: Int? = null) {
        tick()
        onAdd(bed, text, priority, minutes)
        armed = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Surface1,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.lg)
                .padding(bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(
                if (target.isBlank()) "No bed chosen — jobs will go under NO BED" else "Adding to ${bedLabel(target)}",
                style = MaterialTheme.typography.titleSmall,
                color = if (target.isBlank()) SoonYellow else MaterialTheme.colorScheme.primary,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                OutlinedTextField(
                    value = bed,
                    onValueChange = { bed = it },
                    label = { Text("Bed") },
                    singleLine = true,
                    modifier = Modifier.width(104.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                ) {
                    beds.forEach { label ->
                        val selected = label.trim().equals(target, ignoreCase = true)
                        NsAction(
                            label = bedLabel(label),
                            onClick = { bed = label },
                            tone = if (selected) MaterialTheme.colorScheme.primary else null,
                            filled = selected,
                        )
                    }
                }
            }

            val holding = armed
            if (holding == null) {
                Text(
                    "Tap to add. Hold a button for urgent or a time.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            } else {
                Text(
                    "$holding — add as",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    NsAction("Urgent", { add(holding, priority = 1) }, tone = UrgentRed, filled = true, haptic = false)
                    NsAction("In 30 min", { add(holding, minutes = 30) }, haptic = false)
                    NsAction("In 1 h", { add(holding, minutes = 60) }, haptic = false)
                    NsAction("In 2 h", { add(holding, minutes = 120) }, haptic = false)
                    NsAction("In 4 h", { add(holding, minutes = 240) }, haptic = false)
                    NsAction("Cancel", { armed = null })
                }
            }

            frozen.chunked(3).forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    row.forEach { label ->
                        PadButton(
                            label = label,
                            held = armed == label,
                            onTap = { add(label) },
                            onHold = {
                                tick()
                                armed = label
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                }
            }

            if (added.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    Text(
                        "Added ${added.size}: " + added.takeLast(3).joinToString(" · ") { it.text },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    NsAction("Undo last", onUndo)
                }
            }

            NsAction(
                label = "Done",
                onClick = onDismiss,
                tone = MaterialTheme.colorScheme.primary,
                filled = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PadButton(
    label: String,
    held: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val edge = if (held) MaterialTheme.colorScheme.primary else Outline
    Box(
        modifier
            .defaultMinSize(minHeight = 60.dp)
            .background(Surface2, RoundedCornerShape(Radius.md))
            .border(1.dp, edge, RoundedCornerShape(Radius.md))
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .padding(horizontal = 6.dp, vertical = Space.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
