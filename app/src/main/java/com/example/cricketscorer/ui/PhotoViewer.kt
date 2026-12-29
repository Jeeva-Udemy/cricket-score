package com.example.cricketscorer.ui

import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.cricketscorer.backup.PhotoUtils
import com.example.cricketscorer.data.PlayerProfile
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.AppData
import com.example.cricketscorer.sync.PlayerProfileHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the viewer shows for one photo. [bitmap] null and not [failed] = still loading. */
internal class ViewerPhoto(val bitmap: ImageBitmap?, val failed: Boolean = false)

/**
 * The whole photo on a black screen, like in WhatsApp: pinch or double tap to zoom, swipe for the
 * next one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PhotoViewer(
    count: Int,
    start: Int = 0,
    title: (Int) -> String,
    subtitle: (Int) -> String = { "" },
    onDismiss: () -> Unit,
    actions: @Composable RowScope.(Int) -> Unit = {},
    photo: @Composable (Int) -> ViewerPhoto
) {
    if (count <= 0) return
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Box(Modifier.fillMaxSize()) {
                val pager = rememberPagerState(initialPage = start.coerceIn(0, count - 1)) { count }
                var zoomed by remember { mutableStateOf(false) }
                HorizontalPager(state = pager, userScrollEnabled = !zoomed, modifier = Modifier.fillMaxSize()) { page ->
                    ZoomablePhoto(photo(page), title(page), shown = page == pager.currentPage) { if (page == pager.currentPage) zoomed = it }
                }
                val page = pager.currentPage.coerceIn(0, count - 1)
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopStart).padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close") }
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        Text(title(page), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val more = subtitle(page)
                        if (more.isNotBlank()) Text(more, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    actions(page)
                }
            }
        }
    }
}

@Composable
private fun ZoomablePhoto(photo: ViewerPhoto, description: String, shown: Boolean, onZoomed: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(shown) { if (!shown) { scale = 1f; offset = Offset.Zero } }
    LaunchedEffect(scale > 1f, shown) { onZoomed(shown && scale > 1f) }
    val bitmap = photo.bitmap
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    offset = Offset.Zero
                    scale = if (scale > 1f) 1f else 2.5f
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        // One finger on an unzoomed photo is a swipe to the next one: leave it alone.
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            val maxX = size.width * (scale - 1f) / 2f
                            val maxY = size.height * (scale - 1f) / 2f
                            val moved = offset + event.calculatePan()
                            offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap, contentDescription = description, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
            )
            photo.failed -> Text("Couldn't load this photo. Check your internet and try again.", Modifier.padding(32.dp))
            else -> CircularProgressIndicator(color = Color.White)
        }
    }
}

// ------------------------------------------------------------------ profile pictures

/** Decoded photos, so scrolling back up doesn't decode them again. Up to 8 MB. */
private val photoCache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

@Composable
private fun decodedPhoto(base64: String?): ImageBitmap? {
    val text = base64?.takeIf { it.isNotBlank() }
    val bitmap by produceState(text?.let { photoCache.get(it) }, text) {
        value = text?.let { t ->
            photoCache.get(t) ?: withContext(Dispatchers.Default) { PhotoUtils.decode(t)?.asImageBitmap() }?.also { photoCache.put(t, it) }
        }
    }
    return bitmap
}

/** Round photo, or the player's initials when there is none (or until it is decoded). */
@Composable
internal fun PlayerPhoto(base64: String?, name: String, size: Dp, onClick: (() -> Unit)? = null) {
    val tap = if (onClick == null) Modifier else
        Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Show the photo", onClick = onClick)
    Box(tap) { PhotoCircle(decodedPhoto(base64), name, size) }
}

@Composable
internal fun PhotoCircle(bitmap: ImageBitmap?, name: String, size: Dp) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "Photo of $name",
            contentScale = ContentScale.Crop,
            modifier = Modifier.profileRing(size)
        )
    } else {
        Initials(name, size.value.toInt())
    }
}

/** A player's whole photo. The small one shows at once, the full one as soon as it has arrived. */
@Composable
internal fun ProfilePhotoDialog(profile: PlayerProfile, onDismiss: () -> Unit) {
    val full by produceState<String?>(null, profile.id, profile.updatedAtMs) {
        value = runCatching { PlayerProfileHub.photo(profile.id) }.getOrNull()
    }
    PhotoViewer(count = 1, title = { profile.name }, onDismiss = onDismiss) {
        ViewerPhoto(decodedPhoto(full) ?: decodedPhoto(profile.thumbnail))
    }
}

/** The profile of whoever is logged in on this phone, always up to date; null when there is none. */
@Composable
internal fun rememberMyProfile(): PlayerProfile? {
    val context = LocalContext.current
    val me = remember { UserProfileStore.get(context) }
    // Known since the app opened, so the picture doesn't appear a moment late.
    var mine by remember { mutableStateOf(AppData.profiles.value?.let { PlayerProfileHub.mineOf(it, me.mobile, me.name) }) }
    DisposableEffect(me) {
        val listener = runCatching { PlayerProfileHub.listenMine(me.mobile, me.name) { mine = it } }.getOrNull()
        onDispose { listener?.remove() }
    }
    return mine
}
