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
import androidx.compose.material3.MaterialTheme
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
import com.nightshift.tracker.ui.MainViewModel
import com.nightshift.tracker.ui.capture.bedLabel
import com.nightshift.tracker.ui.design.NsAction
import com.nightshift.tracker.ui.design.Space
import com.nightshift.tracker.ui.theme.Ink
import com.nightshift.tracker.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every photo taken this shift, with the job it belongs to. They stay until
 * End shift and are deleted then, like every other clinical photo here.
 */
@Composable
fun ShiftPhotos(
    vm: MainViewModel,
    generation: Int,
    onDismiss: () -> Unit,
) {
    val photos by vm.shiftPhotos.collectAsStateWithLifecycle()
    var viewingId by rememberSaveable { mutableStateOf<String?>(null) }
    val clock = SimpleDateFormat("HH:mm", Locale.getDefault())

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("Photos this shift (${photos.size})", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Kept on this phone until End shift, then deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (photos.isEmpty()) {
                        item { Text("No photos yet.", color = TextSecondary, modifier = Modifier.padding(vertical = Space.lg)) }
                    }
                    items(photos, key = { it.first.id }) { (photo, job) ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.md),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { viewingId = photo.id },
                        ) {
                            Thumbnail(photo = photo, onClick = { viewingId = photo.id })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    job.text.ifBlank { "Job" },
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOf(job.bed.takeIf { it.isNotBlank() }?.let(::bedLabel), clock.format(Date(photo.createdAt)))
                                        .filterNotNull().joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary,
                                )
                            }
                            NsAction("Open job", {
                                onDismiss()
                                vm.openJob(job)
                            })
                        }
                    }
                }
                NsAction("Close", onDismiss, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    viewingId?.let { id ->
        val photo = photos.firstOrNull { it.first.id == id }?.first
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
