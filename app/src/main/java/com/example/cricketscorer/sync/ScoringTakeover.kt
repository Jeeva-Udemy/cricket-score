package com.example.cricketscorer.sync

import android.content.Context
import com.example.cricketscorer.data.CloudDeviceIdStore
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.DeviceMatchRoleStore
import com.example.cricketscorer.data.UserProfileStore
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Score from this phone": continue a match whose scoring phone died (or was lost, or has to
 * leave). Works from Live Match, Match History and the scoring screen, for shared matches and
 * for matches scored on a single phone.
 *
 * The other phone becomes view-only as soon as it is online again, and can take the scoring
 * back the same way. Only balls it scored while online can be continued from.
 */
class ScoringTakeover(
    private val repository: CricketRepository,
    private val context: Context
) {
    /** Returns the local match id to open for scoring. Throws with a message for the user. */
    suspend fun takeOver(code: String, expectedCreatedAt: Long? = null): Long {
        val name = UserProfileStore.get(context).name.ifBlank { "another phone" }
        val deviceId = CloudDeviceIdStore.getDeviceId(context)
        val result = withTimeoutOrNull(TIMEOUT_MS) {
            runCatching { CloudSync.claimScoring(code, deviceId, name, expectedCreatedAt) }
        } ?: throw CloudSync.TakeoverException(NO_INTERNET)
        val snapshot = result.getOrElse { e ->
            throw if (e is CloudSync.TakeoverException) e else CloudSync.TakeoverException(NO_INTERNET)
        }
        val matchId = if (snapshot != null) {
            repository.applyMatchSnapshot(snapshot)
            snapshot.matches.first().matchId
        } else {
            // Never uploaded: carry on from the copy on this phone.
            expectedCreatedAt?.let { repository.getMatchesCreatedAt(it).firstOrNull()?.matchId }
                ?: throw CloudSync.TakeoverException("This match is no longer available online.")
        }
        DeviceMatchRoleStore.markTakenOver(context, matchId)
        return matchId
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val NO_INTERNET =
            "Couldn't take over the scoring. Check this phone's internet connection and try again."
    }
}
