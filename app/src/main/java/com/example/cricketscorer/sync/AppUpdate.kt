package com.example.cricketscorer.sync

import com.example.cricketscorer.BuildConfig
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Compares this app with the build the web page offers, before anything is downloaded.
 *
 * The Admin chooses on the web page which branch it offers (`team_squads/app_channel`). Builds of
 * main are the newest GitHub release and `app_release/latest`; any other branch has one release of
 * its own with the tag `build-<branch>` (see .github/workflows/build-apk.yml).
 */
object AppUpdate {
    private const val RELEASES = "https://api.github.com/repos/Jeeva-Udemy/cricket-score/releases/"
    private const val APK = "Wickt.apk"
    private const val EVERY_MS = 10 * 60_000L
    private val BRANCH_TAG = Regex("build-[A-Za-z0-9._-]{1,100}")
    private val VERSION = Regex("""1\.0\.(\d+)""")

    private val lock = Mutex()
    private var checkedAt = 0L

    /** The build on offer, also when this phone already has it. Null = not known. */
    private val _offered = MutableStateFlow<TeamHub.Release?>(null)
    val offered: StateFlow<TeamHub.Release?> = _offered.asStateFlow()

    fun isNewer(release: TeamHub.Release?) = release != null && release.versionCode > BuildConfig.VERSION_CODE

    /** Asks again at most every ten minutes: GitHub answers only 60 questions an hour. */
    suspend fun check(force: Boolean = false): TeamHub.Release? = lock.withLock {
        val now = System.currentTimeMillis()
        if (!force && now - checkedAt < EVERY_MS) return@withLock _offered.value
        val found = runCatching { find() }.getOrNull()
        if (found != null) {
            _offered.value = found
            checkedAt = now
        }
        _offered.value
    }

    private suspend fun find(): TeamHub.Release? {
        val tag = FirebaseFirestore.getInstance().collection("team_squads").document("app_channel").get().await()
            .getString("tag")?.takeIf { BRANCH_TAG.matches(it) }
        if (tag != null) {
            val (code, release) = github("tags/$tag")
            // 404: that build was deleted, so the web page offers main again.
            if (code != HttpURLConnection.HTTP_NOT_FOUND) return release
        }
        val listed = runCatching { TeamHub.latestRelease() }.getOrNull()
        val published = runCatching { github("latest").second }.getOrNull()
        return if (listed != null && listed.versionCode >= (published?.versionCode ?: 0)) listed else published
    }

    private suspend fun github(path: String): Pair<Int, TeamHub.Release?> = withContext(Dispatchers.IO) {
        val connection = URL(RELEASES + path).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) code to null
            else code to parse(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(text: String): TeamHub.Release? {
        val json = JSONObject(text)
        val number = VERSION.find(json.optString("tag_name") + " " + json.optString("name"))?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        val url = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name") == APK }?.optString("browser_download_url") ?: return null
        return TeamHub.Release(versionCode = number, versionName = "1.0.$number", notes = json.optString("body"), url = url)
    }
}
