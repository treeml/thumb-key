package com.nightshift.tracker.ui.photos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nightshift.tracker.data.Job
import com.nightshift.tracker.data.Photo
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.capture.bedLabel
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.theme.Accent
import com.nightshift.tracker.ui.theme.Ink
import com.nightshift.tracker.ui.theme.Surface1
import com.nightshift.tracker.ui.theme.UrgentRed
import com.nightshift.tracker.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One row in the Photos screen, from this shift or the archive. */
private data class PhotoRow(
    val photo: Photo,
    val job: Job,
    val title: String,
    val detail: String,
)

/**
 * Every job photo: this shift's, and an Archive of shifts you have ended.
 * All of it stays on this phone; nothing here is sent anywhere.
 */
@Composable
fun ShiftPhotos(
    vm: MainViewModel,
    generation: Int,
    onDismiss: () -> Unit,
) {
    val current by vm.shiftPhotos.collectAsStateWithLifecycle()
    val archived by vm.archivedPhotos.collectAsStateWithLifecycle()
    var archive by rememberSaveable { mutableStateOf(false) }
    var viewingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    val day = SimpleDateFormat("EEE d MMM", Locale.getDefault())

    fun where(job: Job) = job.bed.takeIf { it.isNotBlank() }?.let(::bedLabel)

    val rows =
        if (archive) {
            archived.map { a ->
                PhotoRow(
                    a.photo,
                    a.job,
                    a.job.text.ifBlank { "Job" },
                    listOfNotNull(day.format(Date(a.photo.createdAt)), a.shift.label.takeIf { it.isNotBlank() }, where(a.job))
                        .joinToString(" · "),
                )
            }
        } else {
            current.map { (photo, job) ->
                PhotoRow(photo, job, job.text.ifBlank { "Job" }, listOfNotNull(where(job), clock.format(Date(photo.createdAt))).joinToString(" · "))
            }
        }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("Photos", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    NsAction("This shift (${current.size})", { archive = false }, tone = Accent, filled = !archive)
                    NsAction("Archive (${archived.size})", { archive = true }, tone = Accent, filled = archive)
                }
                Text(
                    if (archive) {
                        "From shifts you have ended. Kept only on this phone until you delete them."
                    } else {
                        "Kept with each job. At End shift they move to the Archive."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (rows.isEmpty()) {
                        item {
                            Text(
                                if (archive) "Nothing archived yet." else "No photos yet.",
                                color = TextSecondary,
                                modifier = Modifier.padding(vertical = Space.lg),
                            )
                        }
                    }
                    items(rows, key = { it.photo.id }) { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.md),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { viewingId = row.photo.id },
                        ) {
                            Thumbnail(photo = row.photo, onClick = { viewingId = row.photo.id })
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(row.detail, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                            }
                            NsAction("Open job", {
                                onDismiss()
                                vm.openJob(row.job)
                            })
                        }
                    }
                }
                if (archive && archived.isNotEmpty()) {
                    NsAction("Delete archive", { confirmDelete = true }, tone = UrgentRed, modifier = Modifier.fillMaxWidth())
                }
                NsAction("Close", onDismiss, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${archived.size} archived photos?") },
            text = { Text("They are deleted from this phone for good. The jobs and notes stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteArchivedPhotos()
                }) { Text("Delete", color = UrgentRed) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            containerColor = Surface1,
        )
    }

    viewingId?.let { id ->
        val photo = rows.firstOrNull { it.photo.id == id }?.photo
        if (photo == null) {
            viewingId = null
        } else {
            PhotoViewer(
                photo = photo,
                generation = generation,
                onCaption = { vm.setPhotoCaption(photo, it) },
                onDelete = {
                    vm.deletePhotoWithUndo(photo)
                    viewingId = null
                },
                onDismiss = { viewingId = null },
            )
        }
    }
}
