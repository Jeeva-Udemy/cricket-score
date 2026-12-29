package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.PlayerProfile

/**
 * Everyone on the Players page: players from the squads, from the scored matches and from saved
 * profiles, joined into one entry per person. A person is name + team, after "Merge players" —
 * the same identity Player Stats and Rankings use (see [PlayerIdentity]).
 */
object PlayerDirectory {

    data class Player(
        val key: String,
        val name: String,
        val team: String,
        val profile: PlayerProfile?,
        val stats: PlayerStatsCalculator.PlayerCareerStats?
    )

    fun keyOf(snapshot: BackupSnapshot?, name: String, team: String): String =
        PlayerMergeResolver(snapshot?.playerMerges.orEmpty()).resolve(name, team).key

    fun build(
        snapshot: BackupSnapshot, profiles: List<PlayerProfile>,
        /** The numbers of [snapshot], when they are known already. */
        known: List<PlayerStatsCalculator.PlayerCareerStats>? = null
    ): List<Player> {
        val resolver = PlayerMergeResolver(snapshot.playerMerges)
        val stats = (known ?: PlayerStatsCalculator.computePlayerStats(
            snapshot.matches, snapshot.innings, snapshot.ballEvents, snapshot.playerMerges, superOvers = false,
            lineups = snapshot.lineups
        )).filterNot { isPlaceholder(it.playerName) }.associateBy { it.playerKey }

        val players = linkedMapOf<String, Player>()
        stats.forEach { (key, s) -> players[key] = Player(key, s.playerName, s.team, null, s) }

        val teamBySquad = snapshot.squads.associate { it.squadId to it.teamName }
        snapshot.players.forEach { p ->
            val r = resolver.resolve(p.name, teamBySquad[p.squadId].orEmpty())
            if (r.key !in players && !isPlaceholder(r.name)) players[r.key] = Player(r.key, r.name, r.team, null, null)
        }

        // Two profiles of one combined player: the one that carries the chosen name goes last and wins.
        profiles.sortedWith(
            compareBy({ resolver.resolve(it.name, it.team).key == PlayerIdentity.key(it.name, it.team) }, { it.updatedAtMs })
        ).forEach { profile ->
            val r = resolver.resolve(profile.name, profile.team)
            // No team filled in: use the only player with that name, if there is exactly one.
            val key = if (r.key in players || profile.team.isNotBlank()) r.key
            else players.values.filter { PlayerIdentity.keyPart(it.name) == PlayerIdentity.keyPart(profile.name) }
                .singleOrNull()?.key ?: r.key
            val existing = players[key]
            players[key] = Player(
                key,
                // After combining or renaming, the profile may still carry the old name.
                if (r.wasMerged) r.name else profile.name,
                if (r.wasMerged) r.team else profile.team.ifBlank { existing?.team.orEmpty() },
                profile, existing?.stats
            )
        }
        return players.values.sortedWith(compareBy({ it.name.lowercase() }, { it.team.lowercase() }))
    }

    private val PLACEHOLDER = Regex("^(Batsman|Bowler) \\d+$")
    private fun isPlaceholder(name: String) = PLACEHOLDER.matches(name.trim())
}
