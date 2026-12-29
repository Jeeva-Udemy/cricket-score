package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.PlayerMergeEntity

/** Players an Admin deleted. Scorecards are never touched: the runs and wickets belong to the match. */
object RemovedPlayers {

    /** Added to a team again after [at] = wanted again. */
    data class Entry(val name: String, val team: String, val at: Long) {
        val key: String get() = PlayerIdentity.key(name, team)
    }

    /** [s] with the deleted players taken out of the saved teams, whatever spelling they have there. */
    fun apply(s: BackupSnapshot, removed: List<Entry>, merges: List<PlayerMergeEntity>): BackupSnapshot {
        if (removed.isEmpty()) return s
        val resolver = PlayerMergeResolver(merges)
        val at = removed.associate { resolver.resolve(it.name, it.team).key to it.at }
        val teams = s.squads.associate { it.squadId to it.teamName }
        return s.copy(players = s.players.filter { p ->
            val team = teams[p.squadId] ?: return@filter true
            p.createdAt > (at[resolver.resolve(p.name, team).key] ?: Long.MIN_VALUE)
        })
    }

    /** True when the player is in a scorecard; false = never played, or only ticked as playing. */
    fun inScorecards(stats: PlayerStatsCalculator.PlayerCareerStats?): Boolean =
        stats != null && (stats.batting.innings > 0 || stats.bowling.inningsBowled > 0 || stats.fielding.total > 0)

    fun fromLineup(names: List<String>?, team: String, removed: Entry, merges: List<PlayerMergeEntity>): List<String>? {
        val resolver = PlayerMergeResolver(merges)
        val key = resolver.resolve(removed.name, removed.team).key
        return names?.filter { resolver.resolve(it, team).key != key }
    }
}
