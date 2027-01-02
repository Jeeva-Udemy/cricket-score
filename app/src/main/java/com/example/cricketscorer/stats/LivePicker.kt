package com.example.cricketscorer.stats

/**
 * Which live entries to show. Several phones can have a live entry for the same match: the one
 * scoring it, and phones that only hold a copy. Each match is shown once, with the copy that is
 * furthest on, and not at all once any phone has finished it.
 * The web page uses the same rules (pickLive in index.html): change one only with the other.
 */
object LivePicker {

    data class Score(val runs: Int, val wickets: Int, val overs: String)

    data class Copy(
        val code: String,
        /** TeamHub.matchKey; the code itself when it isn't known. */
        val key: String,
        /** Phone that wrote this copy. */
        val device: String,
        val completed: Boolean,
        val innings: List<Score>,
        val updatedAt: Long
    )

    private fun balls(overs: String) =
        (overs.substringBefore('.').toIntOrNull() ?: 0) * 6 + (overs.substringAfter('.', "0").toIntOrNull() ?: 0)

    /** Later innings > more balls > more runs > more wickets. */
    private val PROGRESS = compareBy<Copy>(
        { it.innings.size }, { c -> c.innings.sumOf { balls(it.overs) } },
        { c -> c.innings.sumOf { it.runs } }, { c -> c.innings.sumOf { it.wickets } }
    )
    private val BEST = PROGRESS.thenBy { it.updatedAt }

    /** [live] was going on when [done] had finished: a Super Over, or its own phone undid the last ball. */
    private fun goesOnAfter(live: Copy, done: Copy): Boolean = PROGRESS.compare(live, done) > 0 ||
        (live.updatedAt > done.updatedAt && (live.code == done.code || live.device == done.device))

    /**
     * Codes of the entries to show, newest first. [archived]: the same matches in the all-phones
     * history. [deleted]: keys of matches an Admin deleted.
     */
    fun pick(copies: List<Copy>, archived: List<Copy>, deleted: Set<String>): List<String> {
        val done = (copies + archived).filter { it.completed }.groupBy { it.key }
        return copies.filter { c -> !c.completed && c.key !in deleted && done[c.key].orEmpty().all { goesOnAfter(c, it) } }
            .groupBy { it.key }.values.mapNotNull { it.maxWithOrNull(BEST) }
            .sortedByDescending { it.updatedAt }.map { it.code }
    }
}
