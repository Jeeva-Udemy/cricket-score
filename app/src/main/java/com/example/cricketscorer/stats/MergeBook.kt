package com.example.cricketscorer.stats

import com.example.cricketscorer.data.PlayerMergeEntity

/**
 * The rules for keeping "Merge players" the same on every phone and on the web page.
 *
 * One list is shared by everyone (see sync/PlayerMergeHub). A phone adds its own merges to it and
 * takes over what others merged. Reverting leaves a note ([Revert]) in the list: without it, a
 * phone that still has the merge would simply bring it back.
 */
object MergeBook {

    data class Revert(
        val fromName: String, val fromTeam: String, val toName: String, val toTeam: String, val at: Long
    ) {
        val id: String get() = idOf(fromName, fromTeam, toName, toTeam)
    }

    /** [since]: when the shared list was started. Merges older than that and not in it were
     *  reverted before the list existed. */
    data class Shared(val merges: List<PlayerMergeEntity>, val reverts: List<Revert>, val since: Long)

    fun idOf(m: PlayerMergeEntity): String = idOf(m.fromName, m.fromTeam, m.toName, m.toTeam)

    private fun idOf(fromName: String, fromTeam: String, toName: String, toTeam: String) =
        PlayerIdentity.key(fromName, fromTeam) + ">" + PlayerIdentity.key(toName, toTeam)

    /**
     * What everyone should have, given this phone's merges and reverts and the [shared] list
     * (null = not started yet). [canMerge]: Admin / Manager, whose own merges are always added.
     */
    fun combine(
        local: List<PlayerMergeEntity>,
        localReverts: List<Revert>,
        shared: Shared?,
        canMerge: Boolean,
        now: Long
    ): Shared {
        val since = shared?.since ?: now
        val reverts = (shared?.reverts.orEmpty() + localReverts)
            .groupBy { it.id }.map { (_, same) -> same.maxBy { it.at } }
        val revertedAt = reverts.associate { it.id to it.at }
        val merges = (shared?.merges.orEmpty() + local.filter { canMerge || it.createdAt > since })
            .groupBy { idOf(it) }.map { (_, same) -> same.maxBy { it.createdAt } }
            .filter { it.createdAt > (revertedAt[idOf(it)] ?: Long.MIN_VALUE) }
            .sortedWith(compareBy({ it.createdAt }, { idOf(it) }))
        return Shared(merges, reverts.sortedBy { it.id }, since)
    }

    /** Rows of [local] to delete and merges to add so that it holds exactly [wanted]. */
    fun changes(local: List<PlayerMergeEntity>, wanted: List<PlayerMergeEntity>): Pair<List<Long>, List<PlayerMergeEntity>> {
        val createdAt = wanted.associate { idOf(it) to it.createdAt }
        val kept = mutableSetOf<String>()
        val remove = local.filterNot { createdAt[idOf(it)] == it.createdAt && kept.add(idOf(it)) }.map { it.mergeId }
        return remove to wanted.filter { idOf(it) !in kept }.map { it.copy(mergeId = 0) }
    }
}
