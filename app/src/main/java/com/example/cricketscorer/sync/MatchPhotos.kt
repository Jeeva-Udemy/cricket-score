package com.example.cricketscorer.sync

import com.google.firebase.firestore.DocumentSnapshot
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.example.cricketscorer.backup.DrivePhotos
import com.example.cricketscorer.data.CloudDeviceIdStore
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.data.isTest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Photos of a match. The pictures are in the Google Drive of whoever added them (see
 * [DrivePhotos]); Firestore only holds which Drive file belongs to which match:
 *
 *  match_photos/{id}   matchKey, fileId, size, who added it and when (test_match_photos for tests)
 */
object MatchPhotos {

    data class Photo(
        val id: String, val fileId: String, val width: Int, val height: Int,
        val addedBy: String, val deviceId: String, val addedAt: Long
    )

    /** Photos of one match still on their way. */
    data class Upload(val done: Int, val total: Int, val error: String? = null) {
        val running: Boolean get() = done < total
    }

    fun keyOf(match: MatchEntity): String = TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName)

    private fun photos(match: MatchEntity) =
        FirebaseFirestore.getInstance().collection(if (match.isTest) "test_match_photos" else "match_photos")

    fun listen(match: MatchEntity, onUpdate: (List<Photo>) -> Unit, onError: (Exception) -> Unit): ListenerRegistration =
        photos(match).whereEqualTo("matchKey", keyOf(match)).addSnapshotListener { snap, error ->
            if (error != null) { onError(error); return@addSnapshotListener }
            if (snap != null) onUpdate(snap.documents.mapNotNull { it.toPhoto() }.sortedBy { it.addedAt })
        }

    private fun DocumentSnapshot.toPhoto(): Photo? {
        val file = getString("fileId") ?: return null
        return Photo(
            id = id, fileId = file,
            width = getLong("width")?.toInt() ?: 0, height = getLong("height")?.toInt() ?: 0,
            addedBy = getString("addedBy").orEmpty(), deviceId = getString("deviceId").orEmpty(),
            addedAt = getLong("addedAt") ?: 0L
        )
    }

    // ---------- adding ----------

    /** Not tied to a screen: photos keep uploading when the user goes back to scoring. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val oneAtATime = Mutex()
    private val _uploads = MutableStateFlow<Map<String, Upload>>(emptyMap())
    val uploads: StateFlow<Map<String, Upload>> = _uploads.asStateFlow()

    fun add(context: Context, match: MatchEntity, pictures: List<Uri>) {
        val app = context.applicationContext
        val key = keyOf(match)
        if (pictures.isEmpty() || _uploads.value[key]?.running == true) return
        val drive = DrivePhotos(app)
        val account = drive.account() ?: return
        _uploads.update { it + (key to Upload(0, pictures.size)) }
        scope.launch {
            var failed = 0
            var reason: Throwable? = null
            pictures.forEachIndexed { i, uri ->
                oneAtATime.withLock {
                    runCatching {
                        val file = drive.upload(account, uri, "${match.teamAName} vs ${match.teamBName} ${System.currentTimeMillis()}")
                        try {
                            photos(match).document().set(
                                mapOf(
                                    "matchKey" to key, "fileId" to file.fileId, "width" to file.width, "height" to file.height,
                                    "addedBy" to UserProfileStore.get(app).name, "deviceId" to CloudDeviceIdStore.getDeviceId(app),
                                    "addedAt" to System.currentTimeMillis(), "updatedAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                        } catch (e: Exception) {
                            // Not listed anywhere, so it would only fill up the Drive.
                            runCatching { drive.delete(account, file.fileId) }
                            throw e
                        }
                    }.onFailure { failed++; reason = it }
                }
                val error = if (failed == 0) null else "$failed of ${pictures.size} not added. ${describe(reason)}"
                _uploads.update { it + (key to Upload(i + 1, pictures.size, error)) }
            }
        }
    }

    private fun describe(e: Throwable?): String {
        val text = e?.message.orEmpty()
        return when {
            "PERMISSION_DENIED" in text -> "Firebase is blocking match photos. Publish firestore.rules in the Firebase console."
            "storageQuota" in text -> "Your Google Drive is full."
            "accessNotConfigured" in text -> "The Google Drive API is switched off in Google Cloud Console."
            e is IllegalArgumentException -> text
            e is java.io.IOException && text.isBlank() -> "Check your internet and try again."
            else -> text.lineSequence().firstOrNull()?.take(120)?.ifBlank { null } ?: "Check your internet and try again."
        }
    }

    fun clearMessage(match: MatchEntity) = _uploads.update { it - keyOf(match) }

    // ---------- removing ----------

    fun isMine(context: Context, photo: Photo): Boolean = photo.deviceId == CloudDeviceIdStore.getDeviceId(context)

    /** Every photo of [match], for a match that is deleted itself. */
    suspend fun deleteAll(context: Context, match: MatchEntity) {
        photos(match).whereEqualTo("matchKey", keyOf(match)).get().await().documents.mapNotNull { it.toPhoto() }
            .forEach { p -> runCatching { delete(context, match, p) } }
    }

    /** Takes the photo off the match for everyone, and out of the Drive when it is this user's own. */
    suspend fun delete(context: Context, match: MatchEntity, photo: Photo) {
        photos(match).document(photo.id).delete().await()
        val drive = DrivePhotos(context.applicationContext)
        if (isMine(context, photo)) drive.account()?.let { runCatching { drive.delete(it, photo.fileId) } }
    }

    // ---------- showing ----------

    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun cached(fileId: String, width: Int): Bitmap? = memory.get("${fileId}_$width")

    /**
     * The picture, [width] pixels wide at most. Downloaded once, then kept in the app's cache, which
     * Android empties when the phone runs out of space. Throws when it can't be loaded.
     */
    suspend fun load(context: Context, fileId: String, width: Int): Bitmap = withContext(Dispatchers.IO) {
        val name = "${fileId}_$width"
        memory.get(name)?.let { return@withContext it }
        val folder = File(context.cacheDir, "match_photos").apply { mkdirs() }
        val file = File(folder, "$name.jpg")
        if (!file.exists()) {
            val part = File.createTempFile("photo", ".part", folder)
            try {
                val connection = URL("https://drive.google.com/thumbnail?id=${Uri.encode(fileId)}&sz=w$width").openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                try {
                    check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                    connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
                } finally {
                    connection.disconnect()
                }
                part.renameTo(file)
            } finally {
                part.delete()
            }
        }
        val bitmap = BitmapFactory.decodeFile(file.path)
        if (bitmap == null) {
            file.delete() // not a picture, e.g. a sign-in page: ask again next time
            error("not a picture")
        }
        memory.put(name, bitmap)
        bitmap
    }
}
