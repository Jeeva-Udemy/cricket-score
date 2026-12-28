package com.example.cricketscorer.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.DrivePhotos
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.sync.MatchPhotos
import com.example.cricketscorer.viewmodel.describeCloudError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val MAX_AT_ONCE = 10
private const val SMALL = 400
private const val LARGE = 1600

/** Photos of one match: everyone's, and a button to add more. The same list is on the web page. */
@Composable
internal fun MatchPhotosTab(match: MatchEntity) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val matchKey = remember(match.matchId) { MatchPhotos.keyOf(match) }
    var photos by remember(matchKey) { mutableStateOf<List<MatchPhotos.Photo>?>(null) }
    var error by remember(matchKey) { mutableStateOf<String?>(null) }
    val uploads by MatchPhotos.uploads.collectAsState()
    val upload = uploads[matchKey]
    var open by remember(matchKey) { mutableIntStateOf(-1) }
    var deleting by remember { mutableStateOf<MatchPhotos.Photo?>(null) }
    var explain by remember { mutableStateOf(false) }
    val drive = remember { DrivePhotos(context.applicationContext) }

    DisposableEffect(matchKey) {
        val listener = runCatching {
            MatchPhotos.listen(match, onUpdate = { photos = it; error = null }, onError = { error = describeCloudError(it) })
        }.getOrNull()
        onDispose { listener?.remove() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_AT_ONCE)) { chosen ->
        MatchPhotos.add(context, match, chosen)
    }
    fun pick() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val problem = if (result.resultCode == Activity.RESULT_OK || result.data != null) drive.signInProblem(result.data) else "Sign-in was cancelled."
        error = problem
        if (problem == null) pick()
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp), modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "add", span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val running = upload?.running == true
                WideButton(
                    if (running) "Adding ${(upload?.done ?: 0) + 1} of ${upload?.total}…" else "Add photos", enabled = !running,
                    onClick = {
                        MatchPhotos.clearMessage(match)
                        error = null
                        if (drive.account() == null) explain = true else pick()
                    }
                )
                if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                (upload?.error ?: error)?.let { ErrorText(it) }
                val list = photos
                QuietText(
                    when {
                        list == null -> if (error == null) "Looking for photos…" else ""
                        list.isEmpty() -> "No photos of this match yet."
                        else -> "${list.size} ${if (list.size == 1) "photo" else "photos"}. Everyone sees them, here and on the web page."
                    }
                )
            }
        }
        itemsIndexed(photos.orEmpty(), key = { _, p -> p.id }) { index, photo ->
            val picture = drivePhoto(photo.fileId, SMALL)
            Box(
                Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(role = Role.Button, onClickLabel = "Show the photo") { open = index },
                contentAlignment = Alignment.Center
            ) {
                if (picture.bitmap != null) Image(
                    picture.bitmap, contentDescription = "Photo ${index + 1}" + if (photo.addedBy.isBlank()) "" else " by ${photo.addedBy}",
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                ) else if (picture.failed) Icon(Icons.Default.BrokenImage, contentDescription = "This photo can't be loaded")
            }
        }
    }

    val list = photos.orEmpty()
    if (open in list.indices) PhotoViewer(
        count = list.size, start = open,
        title = { i -> list.getOrNull(i)?.let { if (it.addedBy.isBlank()) "Photo" else it.addedBy }.orEmpty() },
        subtitle = { i -> list.getOrNull(i)?.let { "${dateOf(it.addedAt)}, ${timeOf(it.addedAt)}  •  ${i + 1} of ${list.size}" }.orEmpty() },
        onDismiss = { open = -1 },
        actions = { i ->
            val photo = list.getOrNull(i)
            if (photo != null && (MatchPhotos.isMine(context, photo) || TestMode.isAdmin(context)))
                IconButton(onClick = { deleting = photo }) { Icon(Icons.Default.Delete, contentDescription = "Delete this photo") }
        }
    ) { i ->
        val photo = list.getOrNull(i)
        if (photo == null) ViewerPhoto(null) else {
            // The small one is there already; the large one replaces it.
            val large = drivePhoto(photo.fileId, LARGE)
            if (large.bitmap != null) large else drivePhoto(photo.fileId, SMALL).let { if (it.bitmap != null) it else large }
        }
    }

    deleting?.let { photo ->
        ConfirmDialog(
            "Delete this photo?",
            if (MatchPhotos.isMine(context, photo)) "It is removed for everyone, and from your Google Drive."
            else "It is removed from the match for everyone. The file itself stays in the Google Drive of ${photo.addedBy.ifBlank { "whoever added it" }}.",
            confirm = "Delete", danger = true, onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                open = -1
                scope.launch { runCatching { MatchPhotos.delete(context, match, photo) }.onFailure { error = describeCloudError(it) } }
            }
        )
    }
    if (explain) ConfirmDialog(
        "Photos go to your Google Drive",
        "They are saved in a folder \"Wickt match photos\" in your own Drive. Everyone using the app or the web page can see them, " +
            "and so can anyone who has a photo's link. Wickt can't see any other file in your Drive.",
        confirm = "Choose account", onDismiss = { explain = false },
        onConfirm = {
            explain = false
            signIn.launch(drive.signInIntent())
        }
    )
}

/** One Drive photo, at most [width] pixels wide, loaded in the background. */
@Composable
private fun drivePhoto(fileId: String, width: Int): ViewerPhoto {
    val context = LocalContext.current
    // A different photo starts from nothing, never from the previous one's picture.
    val photo by key(fileId, width) { produceState(ViewerPhoto(MatchPhotos.cached(fileId, width)?.asImageBitmap()), fileId, width) {
        if (value.bitmap != null) return@produceState
        value = try {
            ViewerPhoto(MatchPhotos.load(context, fileId, width).asImageBitmap())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewerPhoto(null, failed = true)
        }
    } }
    return photo
}
