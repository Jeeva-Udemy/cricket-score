package com.example.cricketscorer.sync

import android.content.Context
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.isTest
import kotlinx.coroutines.withTimeoutOrNull

/** Removes test matches completely: from this phone, the web page's Admin view, and their photos. */
object TestMatches {

    /** Real matches in [matches] are ignored, whatever the caller passes. */
    suspend fun delete(context: Context, repository: CricketRepository, matches: List<MatchEntity>) {
        val tests = matches.filter { it.isTest }
        repository.deleteMatches(tests.map { it.matchId })
        // The rest is online. Without internet Firestore does the deletes later; don't wait for that.
        tests.forEach { m ->
            withTimeoutOrNull(15_000L) { runCatching { MatchPhotos.deleteAll(context, m) } }
            listOfNotNull(m.liveCode, m.shareCode).distinct().forEach { code ->
                withTimeoutOrNull(15_000L) {
                    runCatching {
                        if ('_' in code) CloudSync.deleteLiveSummary(code)
                        // A shared code may already be on its next match: only remove this one.
                        else if (CloudSync.fetchSnapshot(code)?.matches?.firstOrNull()?.createdAt == m.createdAt) CloudSync.deleteLiveCopy(code)
                    }
                }
            }
        }
    }
}
