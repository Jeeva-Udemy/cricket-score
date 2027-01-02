package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.data.PlayerMergeEntity

/**
 * "Update names in all matches" (Admin): writes the name chosen while combining players into the
 * saved matches themselves. Combining alone ([PlayerMergeEntity]) only adds the stats up; the
 * scorecards keep the name that was typed.
 *
 * The corrections are one list shared by all phones (sync/NameFixHub), applied in the order they
 * were made. Applying the list again changes nothing, so every phone may do it at any time.
 */
object NameFixer {

    /** In matches of [team] up to [at], the player written as [from] is called [to]. */
    data class Fix(val team: String, val from: String, val to: String, val at: Long) {
        /** [to] as names are written everywhere; the shared list can hold older corrections in capitals. */
        val name: String = NameCase.of(to)
    }

    /** One line on the Admin's page. */
    data class Item(
        val fix: Fix,
        /** matchIds in which the name will change. */
        val matches: Set<Long>,
        /** Matches left alone: both names batted in the same innings, so they can't be one person there. */
        val skipped: Int,
        val inSquad: Boolean,
        /** Needed as well when the player belongs to another team, so the new name still counts for them. */
        val link: PlayerMergeEntity?,
        /** Why this one can't be updated; null = it can. */
        val problem: String?
    ) {
        val id: String get() = PlayerIdentity.key(fix.from, fix.team)
    }

    private const val DAY_MS = 24 * 3600_000L

    /** Being played right now: names in it are left alone, the scorer's phone still works with them. */
    private fun isOpen(m: MatchEntity, now: Long) = !m.isCompleted && now - m.createdAt < DAY_MS
    private fun covers(m: MatchEntity, fix: Fix) = m.createdAt <= fix.at && !isOpen(m, fix.at)

    /** keyPart() of every spelling, worked out once: there are thousands of balls and few names. */
    private class Keys {
        private val known = HashMap<String, String>()
        operator fun invoke(s: String): String = known.getOrPut(s) { PlayerIdentity.keyPart(s) }
    }

    /** [s] with the names corrected. Works for one match as well as for a whole phone. */
    fun apply(s: BackupSnapshot, fixes: List<Fix>): BackupSnapshot {
        if (fixes.isEmpty()) return s
        val key = Keys()
        val inningsOf = s.innings.groupBy { it.matchId }.mapValues { (_, l) -> l.map { it.inningsId } }
        val innings = s.innings.associateBy { it.inningsId }.toMutableMap()
        val balls = s.ballEvents.groupBy { it.inningsId }.toMutableMap()
        var players = s.players
        fixes.sortedBy { it.at }.forEach { fix ->
            val team = key(fix.team)
            val from = key(fix.from)
            fun name(raw: String) = if (key(raw) == from) fix.name else raw
            s.matches.filter { covers(it, fix) && (key(it.teamAName) == team || key(it.teamBName) == team) }.forEach { m ->
                val own = inningsOf[m.matchId].orEmpty().map { innings.getValue(it) }
                if (own.any { bothBatted(it, balls[it.inningsId].orEmpty(), fix, key) }) return@forEach
                own.forEach { i ->
                    val batting = key(i.battingTeam) == team
                    val bowling = key(i.bowlingTeam) == team
                    if (batting) innings[i.inningsId] = i.copy(strikerName = name(i.strikerName), nonStrikerName = name(i.nonStrikerName))
                    if (bowling) innings[i.inningsId] = innings.getValue(i.inningsId).copy(currentBowlerName = name(i.currentBowlerName))
                    balls[i.inningsId]?.let { list ->
                        balls[i.inningsId] = list.map { b ->
                            var x = b
                            if (batting) x = x.copy(
                                strikerName = name(x.strikerName), dismissedPlayerName = name(x.dismissedPlayerName),
                                preStrikerName = name(x.preStrikerName), preNonStrikerName = name(x.preNonStrikerName)
                            )
                            if (bowling) x = x.copy(
                                bowlerName = name(x.bowlerName), fielderName = name(x.fielderName), fielder2Name = name(x.fielder2Name)
                            )
                            x
                        }
                    }
                }
            }
            // Saved teams: the corrected name, once.
            val squadIds = s.squads.filter { key(it.teamName) == team }.map { it.squadId }.toSet()
            if (players.any { it.squadId in squadIds && key(it.name) == from && it.name != fix.name && it.createdAt <= fix.at }) {
                val seen = mutableSetOf<Pair<Long, String>>()
                players = players.map { p ->
                    if (p.squadId in squadIds && p.createdAt <= fix.at) p.copy(name = name(p.name)) else p
                }.filter { it.squadId !in squadIds || seen.add(it.squadId to key(it.name)) }
            }
        }
        return s.copy(
            innings = s.innings.map { innings.getValue(it.inningsId) },
            ballEvents = s.ballEvents.let { old ->
                val next = balls.mapValues { it.value.iterator() }
                old.map { next.getValue(it.inningsId).next() } // same order as before
            },
            players = players
        )
    }

    /** A team selected on "Who's playing?", with the names corrected. */
    fun applyToLineup(match: MatchEntity, lineup: Lineup, fixes: List<Fix>): Lineup {
        fun side(names: List<String>?, team: String): List<String>? {
            var list = names ?: return null
            fixes.sortedBy { it.at }.filter { covers(match, it) && PlayerIdentity.keyPart(it.team) == PlayerIdentity.keyPart(team) }.forEach { fix ->
                list = list.map { if (PlayerIdentity.keyPart(it) == PlayerIdentity.keyPart(fix.from)) fix.name else it }
                    .distinctBy { PlayerIdentity.keyPart(it) }
            }
            return list
        }
        return Lineup(side(lineup.teamA, match.teamAName), side(lineup.teamB, match.teamBName))
    }

    private fun batters(i: InningsEntity, balls: List<BallEventEntity>): List<String> =
        balls.flatMap { b -> if (b.isWicket) listOf(b.strikerName, ScorecardCalculator.dismissedName(b)) else listOf(b.strikerName) } +
            i.strikerName + i.nonStrikerName

    private fun bothBatted(i: InningsEntity, balls: List<BallEventEntity>, fix: Fix, key: Keys): Boolean {
        val from = key(fix.from)
        val to = key(fix.to)
        if (from == to || key(i.battingTeam) != key(fix.team)) return false
        val names = batters(i, balls).map { key(it) }.toSet()
        return from in names && to in names
    }

    private class Raw(val name: String, val team: String) {
        val spellings = mutableSetOf<String>()
        val matches = linkedSetOf<Long>()
        var inSquad = false
    }

    /**
     * Every name that differs from the one chosen while combining. [s] = all matches of all phones
     * with this phone's teams and the combined players; [picks] = selected teams by matchId.
     */
    fun plan(s: BackupSnapshot, picks: Map<Long, Lineup>, at: Long): List<Item> {
        val key = Keys()
        val resolver = PlayerMergeResolver(s.playerMerges)
        val balls = s.ballEvents.groupBy { it.inningsId }
        val inningsOf = s.innings.groupBy { it.matchId }
        val raws = linkedMapOf<String, Raw>()
        fun add(name: String, team: String, matchId: Long?) {
            if (name.isBlank()) return
            val raw = raws.getOrPut(key(name) + "|" + key(team)) { Raw(PlayerIdentity.clean(name), PlayerIdentity.clean(team)) }
            raw.spellings += name
            if (matchId != null) raw.matches += matchId else raw.inSquad = true
        }
        s.matches.filter { !isOpen(it, at) }.forEach { m ->
            inningsOf[m.matchId].orEmpty().forEach { i ->
                val b = balls[i.inningsId].orEmpty()
                batters(i, b).forEach { add(it, i.battingTeam, m.matchId) }
                add(i.currentBowlerName, i.bowlingTeam, m.matchId)
                b.forEach { x -> listOf(x.bowlerName, x.fielderName, x.fielder2Name).forEach { add(it, i.bowlingTeam, m.matchId) } }
            }
            picks[m.matchId]?.let { p ->
                p.teamA.orEmpty().forEach { add(it, m.teamAName, m.matchId) }
                p.teamB.orEmpty().forEach { add(it, m.teamBName, m.matchId) }
            }
        }
        val teamOf = s.squads.associate { it.squadId to it.teamName }
        s.players.forEach { p -> teamOf[p.squadId]?.let { add(p.name, it, null) } }

        return raws.values.mapNotNull { raw ->
            val person = resolver.resolve(raw.name, raw.team)
            if (!person.wasMerged || person.name.isBlank() || raw.spellings.all { it == person.name }) return@mapNotNull null
            val fix = Fix(raw.team, raw.name, person.name, at)
            // Whom the corrected name would mean in this team.
            val then = resolver.resolve(person.name, raw.team)
            val taken = then.key != person.key && (then.wasMerged || PlayerIdentity.key(person.name, raw.team) in raws)
            val link = if (then.key == person.key || taken) null else
                PlayerMergeEntity(fromName = person.name, fromTeam = raw.team, toName = person.name, toTeam = person.team, createdAt = at)
            val skipped = raw.matches.filter { id ->
                inningsOf[id].orEmpty().any { bothBatted(it, balls[it.inningsId].orEmpty(), fix, key) }
            }.toSet()
            val changing = raw.matches - skipped
            Item(
                fix, changing, skipped.size, raw.inSquad, link,
                problem = when {
                    taken -> "Another ${person.name} plays for ${raw.team}. Give one of them a different name first."
                    changing.isEmpty() && !raw.inSquad -> "Both names batted in the same innings, so these can't be one person."
                    else -> null
                }
            )
        }.sortedWith(compareBy({ it.problem != null }, { it.fix.to.lowercase() }, { it.fix.from.lowercase() }))
    }

    /** The same name in two teams and not combined: maybe one person who also played for the other team. */
    data class SameName(val home: PlayerDirectory.Player, val other: PlayerDirectory.Player)

    fun sameNames(players: List<PlayerDirectory.Player>): List<SameName> =
        players.filter { it.team.isNotBlank() }.groupBy { PlayerIdentity.keyPart(it.name) }.values.filter { it.size > 1 }.flatMap { same ->
            // The team in the profile is the player's own team; without a profile, the one played for most.
            val home = same.sortedWith(compareBy({ it.profile == null }, { -(it.stats?.matches ?: 0) })).first()
            same.filter { it !== home }.map { SameName(home, it) }
        }
}
