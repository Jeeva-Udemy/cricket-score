package com.example.cricketscorer.sync

import android.content.Context
import com.example.cricketscorer.data.CricketRepository
import com.example.cricketscorer.data.PlayerMergeEntity
import com.example.cricketscorer.stats.PlayerDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everyone on the Players page, for choosing a team. Works without internet, with what is on the phone. */
object PlayerPool {
    data class Pool(val players: List<PlayerDirectory.Player>, val merges: List<PlayerMergeEntity>)

    suspend fun load(repository: CricketRepository, context: Context): Pool {
        // Normally ready since the app opened.
        val known = AppData.directory.value
        val stats = AppData.stats.value
        if (known != null && stats != null) return Pool(known, stats.snapshot.playerMerges)
        val snapshot = AllMatches.snapshot(repository, context)
        val profiles = PlayerProfileHub.all()
        return withContext(Dispatchers.Default) { Pool(PlayerDirectory.build(snapshot, profiles), snapshot.playerMerges) }
    }
}
