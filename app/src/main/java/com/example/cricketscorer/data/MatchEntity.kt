package com.example.cricketscorer.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.cricketscorer.model.TossDecision

/**
 * One row per match created from the Match Setup screen.
 */
@Entity(tableName = "matches")
data class MatchEntity(
    @PrimaryKey(autoGenerate = true) val matchId: Long = 0,
    val teamAName: String,
    val teamBName: String,
    val totalOvers: Int,
    /** Players per side for this match. Local games rarely field a full 11, so this is
     *  configurable per match and drives the "all out" threshold (playersPerTeam - 1). */
    val playersPerTeam: Int = 11,
    /** Saved squad each team was picked from, if any (nullable — teams can still be typed ad-hoc). */
    val teamASquadId: Long? = null,
    val teamBSquadId: Long? = null,
    val tossWinnerTeam: String,
    val tossDecision: TossDecision,
    val currentInningsNumber: Int = 1,
    val isCompleted: Boolean = false,
    val resultSummary: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Cloud Sync (Firestore): short code the other device enters via "Join Shared Match"
     *  to mirror this match live. Null means the match has never been shared. See
     *  [com.example.cricketscorer.sync.CloudSync]. */
    val shareCode: String? = null,
    /** req #3: true once a Super Over has been played on this match (win/loss decided by it,
     *  or the Super Over itself tied and another was needed) — set the moment one is started,
     *  kept true even if it's later undone, so Match History can badge it either way. */
    val wasSuperOver: Boolean = false,
    /** Name of the person who created this match (their login name). Travels with the match, so
     *  the Admin's "All phones" history can show who entered it. Null for older matches. */
    val enteredBy: String? = null,
    /** Where this match is mirrored live in Firestore: the shared-match code, or a private
     *  "L<device>_<id>" code for a match scored on one phone. Travels with the match, so any
     *  other phone that has a copy can find the live score and continue scoring it. */
    val liveCode: String? = null,
    /** [CloudDeviceIdStore] id of the phone that created the match. A phone holding a copy of
     *  someone else's match shows it view-only until it takes over the scoring. */
    val originDeviceId: String? = null
) {
    /**
     * Is this a copy of a match that another phone created? Matches from older app versions don't
     * say who created them. Their copies are recognised by the id: [UniqueId] contains the time
     * the row was made, which for a downloaded copy is later than the match itself.
     */
    fun isFromAnotherPhone(myDeviceId: String): Boolean = when {
        originDeviceId != null -> originDeviceId != myDeviceId
        matchId < FIRST_UNIQUE_ID -> false // numbered 1, 2, 3...: can't tell
        else -> (matchId shr 10) - createdAt > 60_000L
    }

    private companion object {
        const val FIRST_UNIQUE_ID = 1L shl 40
    }
}
