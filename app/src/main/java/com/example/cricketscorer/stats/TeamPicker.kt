package com.example.cricketscorer.stats

import com.example.cricketscorer.data.PlayerMergeEntity

/**
 * Choosing the players of a team before the match, from everyone on the Players page.
 *
 * Someone whose own team is another one can be chosen too. In the scorecard they play for [team];
 * a link ("Jeeva of Team B is Jeeva of Team A", an ordinary [PlayerMergeEntity]) makes everything
 * they do count for the one player, in the app and on the web page.
 */
object TeamPicker {

    data class Option(
        /** Key of the person, see [PlayerIdentity]. */
        val key: String,
        val name: String,
        /** Their own team. */
        val home: String,
        val isGuest: Boolean,
        val thumbnail: String = "",
        /** Why this one can't be chosen for the team; null = can. */
        val blocked: String? = null,
        /** The link that has to be made when a guest plays for the team for the first time. */
        val link: PlayerMergeEntity? = null
    )

    /**
     * [picked]: names already chosen for [team], [otherSide]: keys of who plays for the opponent.
     * The team's own players come first.
     */
    fun options(
        players: List<PlayerDirectory.Player>, merges: List<PlayerMergeEntity>, team: String,
        picked: Map<String, String> = emptyMap(), otherSide: Set<String> = emptySet(), otherTeam: String = ""
    ): List<Option> {
        val resolver = PlayerMergeResolver(merges)
        val known = players.map { it.key }.toSet()
        val teamKey = PlayerIdentity.keyPart(team)
        val takenNames = picked.entries.associate { (key, name) -> PlayerIdentity.keyPart(name) to key }
        return players.map { p ->
            val guest = p.team.isNotBlank() && PlayerIdentity.keyPart(p.team) != teamKey
            // Whom this name means when it is written in a match of this team.
            val here = resolver.resolve(p.name, team)
            val linkNeeded = guest && here.key != p.key
            val taken = linkNeeded && (here.wasMerged || here.key in known)
            val sameName = takenNames[PlayerIdentity.keyPart(p.name)]
            Option(
                key = p.key, name = p.name, home = p.team, isGuest = guest, thumbnail = p.profile?.thumbnail.orEmpty(),
                blocked = when {
                    p.key in otherSide -> if (otherTeam.isBlank()) "In the other team" else "Plays for $otherTeam"
                    taken -> "$team has its own ${p.name}"
                    sameName != null && sameName != p.key -> "Another ${p.name} is chosen"
                    else -> null
                },
                link = if (linkNeeded && !taken)
                    PlayerMergeEntity(fromName = p.name, fromTeam = PlayerIdentity.clean(team), toName = p.name, toTeam = p.team)
                else null
            )
        }.sortedWith(compareBy({ it.isGuest }, { it.name.lowercase() }, { it.home.lowercase() }))
    }

    /** [options] by their own team: [team] first, then the others by name, then those without a team. */
    fun byTeam(options: List<Option>, team: String): List<Pair<String, List<Option>>> =
        options.groupBy { PlayerIdentity.keyPart(it.home) }.toList()
            .sortedWith(compareBy({ it.first != PlayerIdentity.keyPart(team) }, { it.first.isEmpty() }, { it.first }))
            .map { (_, players) -> PlayerIdentity.clean(players.first().home) to players }

    /** Known players whose name looks like [typed], to stop "Jeeva IT" being added beside "Jeeva". */
    fun lookalikes(options: List<Option>, typed: String): List<Option> =
        options.filter { DuplicateNameSuggester.looksLikeSamePerson(it.name, typed) || firstWord(it.name) == firstWord(typed) }

    private fun firstWord(name: String) = PlayerIdentity.keyPart(name).substringBefore(' ')
}
