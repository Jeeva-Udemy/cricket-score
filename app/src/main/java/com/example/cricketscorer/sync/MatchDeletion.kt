package com.example.cricketscorer.sync

import android.content.Context
import com.example.cricketscorer.data.CloudDeviceIdStore
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.data.isTest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * An Admin deletes a match, from whatever page: this phone's copy, the team's shared one, the web
 * page, all stats and the live list. Phones that have the match keep their copy, but the "deleted"
 * marker in the archive stops it from counting or coming back.
 */
object MatchDeletion {

    /** Throws when a real match couldn't be marked as deleted (offline): it would come back. */
    suspend fun delete(context: Context, repository: CricketRepository, match: MatchEntity) {
        if (!TestMode.isAdmin(context)) return
        val key = keyOf(match)
        // Another phone's match has another id here, or isn't on this phone at all.
        val local = repository.getMatchesCreatedAt(match.createdAt).filter { keyOf(it) == key }
        if (match.isTest) {
            TestMatches.delete(context, repository, (local + match).distinctBy { it.matchId })
            return
        }
        withTimeoutOrNull(20_000L) {
            MatchArchive.delete(key)
            TeamHub.deleteMatch(key)
        } ?: error("offline")
        AllMatches.forget(context, key)
        repository.deleteMatches(local.map { it.matchId })
        AppData.touch()
        UserProfileStore.setPublishedFingerprints(context, UserProfileStore.publishedFingerprints(context) - key)

        val own = local.map { CloudSync.localLiveCode(CloudDeviceIdStore.getDeviceId(context), it.matchId) }
        (own + (local + match).flatMap { listOfNotNull(it.liveCode, it.shareCode) }).distinct().forEach { code ->
            withTimeoutOrNull(15_000L) {
                runCatching {
                    if ('_' in code) CloudSync.deleteLiveSummary(code)
                    // A shared code may already be on its next match: only remove this one.
                    else if (CloudSync.fetchSnapshot(code)?.matches?.firstOrNull()?.createdAt == match.createdAt) CloudSync.deleteLiveCopy(code)
                }
            }
        }
    }

    private fun keyOf(m: MatchEntity) = TeamHub.matchKey(m.createdAt, m.teamAName, m.teamBName)
}
