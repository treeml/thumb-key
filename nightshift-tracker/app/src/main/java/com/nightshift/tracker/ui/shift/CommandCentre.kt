package com.nightshift.tracker.ui.shift

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nightshift.tracker.data.Shift
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.Screen
import com.nightshift.tracker.ui.board.BoardItem
import com.nightshift.tracker.ui.board.boardOrder
import com.nightshift.tracker.ui.capture.CaptureBar
import com.nightshift.tracker.ui.components.BackupStatusLine
import com.nightshift.tracker.ui.capture.bedLabel
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.NsChip
import com.nightshift.tracker.ui.design.Radius
import com.nightshift.tracker.ui.design.SectionLabel
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.design.dueColor
import com.nightshift.tracker.ui.design.dueText
import com.nightshift.tracker.ui.design.isOverdue
import com.nightshift.tracker.ui.design.rememberNow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nightshift.tracker.ui.jobs.collectAsStateValue
import com.nightshift.tracker.ui.settings.AppSettings
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.SoonYellow
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.TextSecondary
import com.nightshift.tracker.ui.theme.UrgentRed
import java.util.concurrent.TimeUnit

/**
 * Where the shift stands, in one screen.
 *
 * The board tells you everything; this tells you the next thing. It exists
 * because at 3 am the question is never "show me all forty items" — it is
 * "what is about to blow up, how long have I been here, and have I eaten".
 * Everything on it is a way into somewhere else.
 */
@Composable
fun CommandCentre(
    vm: MainViewModel,
    onOpenBoard: () -> Unit,
) {
    val shift = vm.activeShift.collectAsStateValue() ?: return
    val jobs = vm.jobs.collectAsStateValue()
    val reviews = vm.reviews.collectAsStateValue()
    val beds = vm.beds.collectAsStateValue()
    val now = rememberNow(10_000L)
    val expandRows by AppSettings.expandRows.collectAsStateWithLifecycle()

    val items =
        jobs.filter { it.status != 2 }.map { BoardItem.JobItem(it) } +
            reviews.filter { !it.done }.map { BoardItem.ReviewItem(it) }
    val overdue = items.count { isOverdue(it.dueAt, now) }
    val urgent = items.count { it.priority == 1 }
    val openReviews = reviews.count { !it.done }
    val next = boardOrder(items.filter { it.dueAt != null || it.priority == 1 }, now).take(4)
    // The thing that gets people in trouble is a review with no plan written.
    val unplanned = reviews.count { !it.done && it.impression.isBlank() && it.plan.isBlank() }

    val seed = vm.captureSeed.collectAsStateValue()
    val target = vm.captureTarget.collectAsStateValue()
    val phrases = vm.quickPhrases.collectAsStateValue()
    val receipt = vm.captureReceipt.collectAsStateValue()

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Space.md),
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            item { ClockCard(shift = shift, now = now, onBreak = { vm.recordBreak() }) }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), modifier = Modifier.fillMaxWidth()) {
                    Stat("${items.size}", "on the list", if (items.isEmpty()) TextSecondary else Accent, onOpenBoard, Modifier.weight(1f))
                    Stat("$overdue", "overdue", if (overdue > 0) UrgentRed else TextSecondary, onOpenBoard, Modifier.weight(1f))
                    Stat("$urgent", "urgent", if (urgent > 0) UrgentRed else TextSecondary, onOpenBoard, Modifier.weight(1f))
                    Stat("$openReviews", "reviews", if (openReviews > 0) SoonYellow else TextSecondary, onOpenBoard, Modifier.weight(1f))
                }
            }

            val watched = beds.filter { it.watch }
            if (watched.isNotEmpty()) {
                item { SectionLabel("WATCHING") }
                items(watched.size) { i ->
                    val bed = watched[i]
                    val key = bed.label.trim().uppercase()
                    val theirs = items.filter { it.bedText.trim().uppercase() == key }
                    WatchRow(
                        bed = bed,
                        outstanding = theirs.size,
                        overdue = theirs.count { isOverdue(it.dueAt, now) },
                        onClick = onOpenBoard,
                    )
                }
            }

            if (next.isNotEmpty()) {
                item { SectionLabel("NEXT UP") }
                items(next.size) { i ->
                    val item = next[i]
                    NextRow(
                        item = item,
                        now = now,
                        expanded = expandRows,
                        onClick = {
                            when (item) {
                                is BoardItem.JobItem -> vm.openJob(item.job)
                                is BoardItem.ReviewItem -> vm.openReview(item.review)
                            }
                        },
                    )
                }
            }

            val loose = items.count { it.bedText.isBlank() }
            if (loose > 0) {
                item {
                    // Things filed against nobody sit at the bottom of the board
                    // where you do not look. That is an accuracy problem, not a
                    // tidiness one.
                    Text(
                        "$loose thing${if (loose == 1) "" else "s"} with no bed against ${
                            if (loose == 1) "it" else "them"
                        }.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SoonYellow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenBoard)
                                .padding(top = Space.sm, bottom = Space.sm),
                    )
                }
            }

            if (unplanned > 0) {
                item {
                    Text(
                        "$unplanned review${if (unplanned == 1) "" else "s"} with no impression or " +
                            "plan written yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SoonYellow,
                        modifier = Modifier.padding(top = Space.sm),
                    )
                }
            }

            item { SectionLabel("GO TO") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        NsAction(
                            label = "New review",
                            onClick = { vm.openNewReview() },
                            icon = Icons.Filled.Add,
                            tone = Accent,
                            filled = true,
                            modifier = Modifier.weight(1f),
                        )
                        NsAction(
                            label = "Handover",
                            onClick = { vm.openHandover() },
                            icon = Icons.AutoMirrored.Filled.Assignment,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        NsAction(
                            label = "Logbook",
                            onClick = { vm.screen.value = Screen.Logbook },
                            icon = Icons.Filled.MenuBook,
                            modifier = Modifier.weight(1f),
                        )
                        NsAction(
                            label = "End shift",
                            onClick = { vm.openEndShift() },
                            icon = Icons.Filled.DoneAll,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    NsAction(
                        label = "Export the whole shift",
                        onClick = { vm.openShiftExport() },
                        icon = Icons.Filled.Share,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item { BackupStatusLine(vm) }
        }

        // The fastest thing in the app should not be one tab away from where
        // it opens. The centre answers "what now"; most of the time the answer
        // is "write this down before you forget it", so it answers that here.
        CaptureBar(
            onCapture = { vm.captureJob(it) },
            seed = seed,
            onSeedConsumed = { vm.clearCaptureSeed() },
            targetLabel = target?.label,
            knownBeds = beds.map { it.label },
            onJump = { vm.focusBed(it) },
            quickPhrases = phrases,
            onScan = { line, body -> vm.captureScan(line, body) },
            onPad = { vm.openPad(target?.label) },
            receipt = receipt?.summary,
            onUndoReceipt = { vm.undoCapture() },
        )
    }
}

/** Hours on, and whether anyone has had a break. Tappable, because logging one should cost nothing. */
@Composable
private fun ClockCard(
    shift: Shift,
    now: Long,
    onBreak: () -> Unit,
) {
    val elapsed = now - shift.startedAt
    val hours = TimeUnit.MILLISECONDS.toHours(elapsed)
    val mins = TimeUnit.MILLISECONDS.toMinutes(elapsed) % 60
    val sinceBreak = shift.lastBreakAt?.let { TimeUnit.MILLISECONDS.toHours(now - it) }
    val breakOverdue = (sinceBreak ?: hours) >= 6

    // One line. The hours on shift are reassurance, not a headline — the list
    // underneath is what the screen is for, and this used to eat the top of it.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(Surface1, RoundedCornerShape(Radius.md))
                .clickable(onClick = onBreak)
                .padding(horizontal = Space.md, vertical = Space.sm),
    ) {
        Text(
            "${hours}h ${mins}m on",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            when {
                sinceBreak == null -> "no break yet — tap to log"
                breakOverdue -> "${sinceBreak}h since a break — tap to log"
                else -> "break ${sinceBreak}h ago — tap to log"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (breakOverdue) SoonYellow else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** A patient you flagged: who, where, and how much is still open on them. */
@Composable
private fun WatchRow(
    bed: com.nightshift.tracker.data.Bed,
    outstanding: Int,
    overdue: Int,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(SoonYellow.copy(alpha = 0.08f), RoundedCornerShape(Radius.sm))
                .border(1.dp, SoonYellow.copy(alpha = 0.35f), RoundedCornerShape(Radius.sm))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Icon(Icons.Filled.Star, contentDescription = null, tint = SoonYellow, modifier = Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text(bedLabel(bed.label), style = MaterialTheme.typography.bodyMedium)
            val who = listOf(bed.patientName, bed.mrn).filter { it.isNotBlank() }.joinToString(" · ")
            if (who.isNotBlank()) {
                Text(
                    who,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            when {
                overdue > 0 -> "$overdue overdue"
                outstanding > 0 -> "$outstanding open"
                else -> "nothing open"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (overdue > 0) UrgentRed else TextSecondary,
        )
    }
}

@Composable
private fun Stat(
    value: String,
    label: String,
    tone: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .background(Surface1, RoundedCornerShape(Radius.md))
            .border(1.dp, tone.copy(alpha = 0.35f), RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick)
            .padding(vertical = Space.md, horizontal = Space.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = tone)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NextRow(
    item: BoardItem,
    now: Long,
    onClick: () -> Unit,
    expanded: Boolean = false,
) {
    val due = item.dueAt
    val urgency = dueColor(due, item.priority, now)
    Row(
        verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    if (due != null) urgency.copy(alpha = 0.10f) else Surface1,
                    RoundedCornerShape(Radius.sm),
                ).border(1.dp, urgency.copy(alpha = 0.30f), RoundedCornerShape(Radius.sm))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (item is BoardItem.ReviewItem) NsChip("REVIEW", Accent)
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
            if (item.bedText.isNotBlank()) {
                Text(
                    bedLabel(item.bedText),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }
        // Same P as the board. The Centre is the screen you glance at, so a
        // thing you have already started has to say so here too.
        if (item.inProgress) {
            NsChip("P", MaterialTheme.colorScheme.primary, strong = true)
        }
        Text(
            if (due != null) dueText(due, now) else "URGENT",
            style = MaterialTheme.typography.labelSmall,
            color = urgency,
        )
    }
}

