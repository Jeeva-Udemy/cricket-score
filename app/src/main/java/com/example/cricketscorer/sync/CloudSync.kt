package com.example.cricketscorer.sync

import com.example.cricketscorer.data.TestMode
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.Executors
import android.os.Looper
import android.os.Handler
import com.example.cricketscorer.backup.BackupSerializer
import com.example.cricketscorer.data.BackupSnapshot
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.example.cricketscorer.model.ExtraType
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await

/**
 * Cloud Sync (req: Mobile1/TeamA + Mobile2/TeamB scoring the same match).
 *
 * How it works:
 *  - A device creates or joins a Room (Home > Room — see [createRoom]/[joinRoom] and
 *    [com.example.cricketscorer.data.RoomStore]), which hands out a short, easy-to-read
 *    [generateShareCode]-style room code shared between (at most two) devices, one per team.
 *    That code doubles as the Firestore document id under the top-level "liveMatches"
 *    collection for whichever match is currently being played in the room.
 *  - Every time the match/innings/ball_events for the room's current match change locally,
 *    the owning ViewModel pushes a fresh JSON snapshot (built by [BackupSerializer], reusing
 *    the same format as the Google Drive backup feature) to that document via [pushSnapshot].
 *  - Starting the *next* match in the same room (req: several matches back-to-back without
 *    re-sharing a code) simply reuses the room code as that new match's share code too — it
 *    overwrites the previous match's mirror at the same document, which is fine since that
 *    finished match already lives safely in each device's local database; only the *live*
 *    mirror ever needs to point at the room's current match.
 *  - The other device enters the code once ("Join Room" on Home), fetches the current
 *    snapshot with [fetchSnapshot] (done automatically by the room listener — see
 *    [joinRoom]/[listen]), and copies it into its own local Room database (preserving row ids
 *    — see CricketRepository.applyMatchSnapshot). From then on both devices call [listen] and
 *    apply whatever the other device pushes.
 *  - Each write is tagged with a stable per-device [deviceId] (see
 *    [com.example.cricketscorer.data.CloudDeviceIdStore]) so a device that receives its own
 *    update echoed back from Firestore can ignore it instead of re-applying/re-pushing.
 *
 * This is a "last write wins" full-state mirror, not a field-level merge: if both phones
 * score a ball within the same instant, one of them wins and the other's ball is overwritten
 * on the next sync round. For a two-person scorer app (one ball at a time, seconds apart)
 * this is an acceptable, simple, and easy-to-reason-about trade-off — it re-uses the exact
 * same "replace rows by id" logic already trusted for Drive Backup & Resync, rather than
 * inventing a new operational-transform / CRDT merge strategy.
 */
object CloudSync {

    private const val COLLECTION = "liveMatches"
    private const val FIELD_PAYLOAD = "payload"
    private const val FIELD_UPDATED_AT = "updatedAt"
    private const val FIELD_UPDATED_BY = "updatedBy"

    // A live match is one JSON text that grows with every ball. Reading it takes long enough to
    // make the screen stutter, so it is read on this thread (one thread: updates stay in order)
    // and only the result is handed to the main thread.
    private val readerThread = Executors.newSingleThreadExecutor()
    private val mainThread by lazy { Handler(Looper.getMainLooper()) }
    private fun onMain(block: () -> Unit) { mainThread.post { block() } }

    /** Test matches live in their own test_... collections, so they never mix with real ones. */
    private fun named(collection: String, code: String) = if (TestMode.isTestCode(code)) "test_$collection" else collection

    private fun matches(code: String) = FirebaseFirestore.getInstance().collection(named(COLLECTION, code))

    /** Human-friendly 6-character code (no 0/O/1/I ambiguity) to read aloud or type. */
    fun generateShareCode(test: Boolean = false): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        if (test) return TestMode.PREFIX + (1..4).map { chars.random() }.joinToString("")
        return (1..6).map { chars.random() }.joinToString("")
    }

    /** What happened to a push — see [pushSnapshot]. */
    enum class PushResult { SENT, NOT_SCORER, OLDER_MATCH }

    /**
     * Pushes the current local state of one match up to Firestore — unless this phone shouldn't:
     *  - another phone has taken over the scoring of this match ([claimScoring]). Without this
     *    check, a phone that died mid-match and is switched on again would overwrite the
     *    newer score with its old one.
     *  - the shared code has already moved on to a newer match (opening an old match from
     *    history must not replace the one being played).
     *
     * Runs as a transaction, so check and write can't be split by another phone's update. It
     * throws when offline; callers retry (see ScoringViewModel.scheduleCloudPush).
     */
    suspend fun pushSnapshot(shareCode: String, snapshot: BackupSnapshot, deviceId: String): PushResult {
        val match = snapshot.matches.firstOrNull() ?: return PushResult.SENT
        val json = BackupSerializer.toJson(snapshot)
        val roomRef = rooms(shareCode).document(shareCode)
        val result = FirebaseFirestore.getInstance().runTransaction { t ->
            val room = t.get(roomRef)
            val liveCreatedAt = room.getLong(FIELD_LIVE_CREATED_AT) ?: 0L
            val scorer = room.getString(FIELD_SCORER_DEVICE)
            when {
                liveCreatedAt > match.createdAt -> PushResult.OLDER_MATCH.name
                scorer != null && scorer != deviceId &&
                    room.getLong(FIELD_SCORER_MATCH) == match.createdAt -> PushResult.NOT_SCORER.name
                else -> {
                    t.set(
                        matches(shareCode).document(shareCode),
                        mapOf(
                            FIELD_PAYLOAD to json,
                            FIELD_UPDATED_AT to FieldValue.serverTimestamp(),
                            FIELD_UPDATED_BY to deviceId
                        )
                    )
                    if (liveCreatedAt < match.createdAt) {
                        t.set(roomRef, mapOf(FIELD_LIVE_CREATED_AT to match.createdAt), SetOptions.merge())
                    }
                    PushResult.SENT.name
                }
            }
        }.await().let { PushResult.valueOf(it) }
        // Live Match tab: publish a tiny public summary for every phone that has the app.
        // Best-effort — a failure here must never break scoring/sync of the real match.
        if (result == PushResult.SENT) runCatching { publishLiveSummary(shareCode, snapshot, deviceId) }
        return result
    }

    // ---------- Continue scoring from another phone ----------
    // The scoring phone's battery can die mid-match. Everything it scored (while online) is at
    // liveMatches/{code}, so any other phone can carry on: it claims the scoring in the code's
    // rooms/{code} document, which works for shared matches and one-phone matches alike.

    private const val FIELD_LIVE_CREATED_AT = "liveCreatedAt"
    private const val FIELD_SCORER_DEVICE = "scorerDeviceId"
    private const val FIELD_SCORER_NAME = "scorerName"
    private const val FIELD_SCORER_MATCH = "scorerMatchCreatedAt"

    /** Shown to the user as is. */
    class TakeoverException(message: String) : Exception(message)

    /**
     * Makes [deviceId] the only phone allowed to score the match live at [code], and returns
     * the match's latest state (null if it was never uploaded). One transaction: any ball
     * uploaded before the claim is in the result, any later one from the old phone is refused.
     */
    suspend fun claimScoring(
        code: String,
        deviceId: String,
        scorerName: String,
        expectedCreatedAt: Long?
    ): BackupSnapshot? {
        // Problems are returned, not thrown: Firestore wraps exceptions thrown inside.
        val outcome = FirebaseFirestore.getInstance().runTransaction { t ->
            val payload = t.get(matches(code).document(code)).getString(FIELD_PAYLOAD)
            val live = payload?.let { BackupSerializer.fromJson(it).matches.firstOrNull() }
            val createdAt = live?.createdAt ?: expectedCreatedAt
            when {
                createdAt == null -> "!This match is no longer available online."
                live != null && expectedCreatedAt != null && live.createdAt != expectedCreatedAt ->
                    "!A newer match is already being played with this code."
                live?.isCompleted == true -> "!This match has already finished."
                else -> {
                    t.set(
                        rooms(code).document(code),
                        mapOf(
                            FIELD_SCORER_DEVICE to deviceId,
                            FIELD_SCORER_NAME to scorerName,
                            FIELD_SCORER_MATCH to createdAt,
                            FIELD_LIVE_CREATED_AT to createdAt
                        ),
                        SetOptions.merge()
                    )
                    payload.orEmpty()
                }
            }
        }.await()
        if (outcome.startsWith("!")) throw TakeoverException(outcome.drop(1))
        return if (outcome.isBlank()) null else BackupSerializer.fromJson(outcome)
    }

    /** Streams who may score (and which phones are in the shared match) for [code]. */
    fun listenRoom(code: String, onChange: (RoomInfo?) -> Unit): ListenerRegistration =
        rooms(code).document(code).addSnapshotListener { snap, error ->
            if (error != null || snap == null) return@addSnapshotListener
            onChange(if (snap.exists()) snap.toRoomInfo(code) else null)
        }

    // ---------- Live Match tab (every installed phone can see matches being played) ----------
    // A small summary doc (no ball-by-ball payload) lives at live_scores/{roomCode}, so the
    // Live Match list stays cheap to download. It is rewritten on every push and flagged
    // isCompleted when the match ends; the list shows only matches that are not completed and
    // were updated recently (see [LIVE_WINDOW_MS]).

    private const val LIVE_COLLECTION = "live_scores"

    /** Live-list document id for a match that is NOT in a Room (so it has no share code). */
    fun localLiveCode(deviceId: String, matchId: Long, test: Boolean = false): String =
        (if (test) TestMode.PREFIX else "") + "L${deviceId.filter { it.isLetterOrDigit() }.take(8)}_$matchId"

    /** Removes a local match's Live Match entry (summary + snapshot). Best-effort. */
    suspend fun deleteLiveSummary(code: String) {
        runCatching { FirebaseFirestore.getInstance().collection(named(LIVE_COLLECTION, code)).document(code).delete().await() }
        runCatching { matches(code).document(code).delete().await() }
        runCatching { rooms(code).document(code).delete().await() }
    }

    /** Removes only the live copy of a shared match; the shared match itself (its code) stays. */
    suspend fun deleteLiveCopy(code: String) {
        runCatching { FirebaseFirestore.getInstance().collection(named(LIVE_COLLECTION, code)).document(code).delete().await() }
        runCatching { matches(code).document(code).delete().await() }
    }

    /** Read-only stream of a live match's full snapshot, for the Live Match detail screen.
     *  Unlike [listen] it does not skip this device's own writes. */
    fun listenLiveSnapshot(
        code: String,
        onUpdate: (BackupSnapshot) -> Unit,
        onError: (String) -> Unit
    ): ListenerRegistration {
        return matches(code).document(code).addSnapshotListener(readerThread) { snap, error ->
            if (error != null) { onMain { onError(error.message ?: "Couldn't load match") }; return@addSnapshotListener }
            if (snap == null || !snap.exists()) { onMain { onError("This match is no longer live.") }; return@addSnapshotListener }
            val payload = snap.getString(FIELD_PAYLOAD) ?: run { onMain { onError("Scorecard not available yet.") }; return@addSnapshotListener }
            runCatching { BackupSerializer.fromJson(payload) }
                .onSuccess { match -> onMain { onUpdate(match) } }
                .onFailure { onMain { onError("Couldn't read match data.") } }
        }
    }

    /** A match not updated for this long is treated as abandoned and hidden from Live Match. */
    const val LIVE_WINDOW_MS = 12L * 60 * 60 * 1000

    data class LiveInnings(
        val number: Int,
        val team: String,
        val runs: Int,
        val wickets: Int,
        val overs: String,
        val isSuperOver: Boolean
    )

    data class LiveMatchSummary(
        val code: String,
        val teamA: String,
        val teamB: String,
        val totalOvers: Int,
        val isCompleted: Boolean,
        val result: String?,
        val innings: List<LiveInnings>,
        val striker: String,
        val nonStriker: String,
        val bowler: String,
        val target: Int?,
        val recentBalls: List<String>,
        val updatedAtMs: Long,
        /** [TeamHub.matchKey]: the same for every phone's entry of one match. Null = written by an
         *  older app version, see [fetchMatchKey]. */
        val matchKey: String? = null,
        /** Phone that wrote the entry. */
        val deviceId: String = ""
    )

    private fun ballLabel(b: com.example.cricketscorer.data.BallEventEntity): String = when {
        b.isWicket -> "W"
        b.extraType == ExtraType.WIDE -> "Wd"
        b.extraType == ExtraType.NO_BALL -> "Nb"
        b.extraType == ExtraType.BYE -> "${b.runsScored}b"
        b.extraType == ExtraType.LEG_BYE -> "${b.runsScored}lb"
        else -> b.runsScored.toString()
    }

    private suspend fun publishLiveSummary(code: String, snapshot: BackupSnapshot, deviceId: String) {
        val match = snapshot.matches.firstOrNull() ?: return
        val inns = snapshot.innings.filter { it.matchId == match.matchId }.sortedBy { it.inningsNumber }
        val current = inns.lastOrNull { !it.isCompleted } ?: inns.lastOrNull()
        val recent = current?.let { cur ->
            // Only the over in progress (overNumber == completedOvers), not the previous over's balls.
            snapshot.ballEvents.filter { it.inningsId == cur.inningsId && it.overNumber == cur.completedOvers }
                .sortedBy { it.ballId }.map { ballLabel(it) }
        } ?: emptyList()
        val data = mapOf(
            "matchKey" to TeamHub.matchKey(match.createdAt, match.teamAName, match.teamBName),
            "teamA" to match.teamAName,
            "teamB" to match.teamBName,
            "totalOvers" to match.totalOvers,
            "isCompleted" to match.isCompleted,
            "result" to match.resultSummary,
            "innings" to inns.map {
                mapOf(
                    "number" to it.inningsNumber,
                    "team" to it.battingTeam,
                    "runs" to it.totalRuns,
                    "wickets" to it.wickets,
                    "overs" to "${it.completedOvers}.${it.ballsThisOver}",
                    "superOver" to it.isSuperOver
                )
            },
            "striker" to (current?.strikerName ?: ""),
            "nonStriker" to (current?.nonStrikerName ?: ""),
            "bowler" to (current?.currentBowlerName ?: ""),
            "target" to current?.target,
            "recentBalls" to recent,
            FIELD_UPDATED_AT to FieldValue.serverTimestamp(),
            FIELD_UPDATED_BY to deviceId
        )
        FirebaseFirestore.getInstance().collection(named(LIVE_COLLECTION, code)).document(code).set(data).await()
    }

    @Suppress("UNCHECKED_CAST")
    private fun DocumentSnapshot.toLiveSummary(): LiveMatchSummary? {
        val a = getString("teamA") ?: return null
        val b = getString("teamB") ?: return null
        val innings = (get("innings") as? List<Map<String, Any?>>).orEmpty().map {
            LiveInnings(
                number = (it["number"] as? Number)?.toInt() ?: 1,
                team = it["team"] as? String ?: "",
                runs = (it["runs"] as? Number)?.toInt() ?: 0,
                wickets = (it["wickets"] as? Number)?.toInt() ?: 0,
                overs = it["overs"] as? String ?: "0.0",
                isSuperOver = it["superOver"] as? Boolean ?: false
            )
        }
        return LiveMatchSummary(
            code = id,
            teamA = a,
            teamB = b,
            totalOvers = getLong("totalOvers")?.toInt() ?: 0,
            isCompleted = getBoolean("isCompleted") ?: false,
            result = getString("result"),
            innings = innings,
            striker = getString("striker").orEmpty(),
            nonStriker = getString("nonStriker").orEmpty(),
            bowler = getString("bowler").orEmpty(),
            target = getLong("target")?.toInt(),
            recentBalls = (get("recentBalls") as? List<String>).orEmpty(),
            updatedAtMs = getTimestamp(FIELD_UPDATED_AT)?.toDate()?.time ?: System.currentTimeMillis(),
            matchKey = getString("matchKey"),
            deviceId = getString(FIELD_UPDATED_BY).orEmpty()
        )
    }

    /**
     * Streams every live entry (any phone, any room), newest first. Listens to the whole small
     * summary collection and filters client-side, so no Firestore index is needed. Stale entries
     * (> [LIVE_WINDOW_MS]) are dropped. Finished ones are included: they tell that other phones'
     * entries of the same match are out of date (see LiveMatchesViewModel).
     */
    fun listenLiveMatches(
        onUpdate: (List<LiveMatchSummary>) -> Unit,
        onError: (String) -> Unit,
        /** The test matches instead of the real ones (Admins only see these). */
        test: Boolean = false
    ): ListenerRegistration {
        return FirebaseFirestore.getInstance().collection(if (test) "test_$LIVE_COLLECTION" else LIVE_COLLECTION)
            .addSnapshotListener { snap, error ->
                if (error != null) { onError(error.message ?: "Couldn't load live matches"); return@addSnapshotListener }
                if (snap == null) return@addSnapshotListener
                val cutoff = System.currentTimeMillis() - LIVE_WINDOW_MS
                onUpdate(
                    snap.documents.mapNotNull { it.toLiveSummary() }
                        .filter { it.updatedAtMs >= cutoff }
                        .sortedByDescending { it.updatedAtMs }
                )
            }
    }

    /** Which match is live at [code], for entries that don't say so themselves. */
    suspend fun fetchMatchKey(code: String): String? =
        fetchSnapshot(code)?.matches?.firstOrNull()?.let { TeamHub.matchKey(it.createdAt, it.teamAName, it.teamBName) }

    /** One-off fetch, used when a device first joins a shared match by code. */
    suspend fun fetchSnapshot(shareCode: String): BackupSnapshot? {
        val doc = matches(shareCode).document(shareCode).get().await()
        if (!doc.exists()) return null
        val payload = doc.getString(FIELD_PAYLOAD) ?: return null
        return withContext(Dispatchers.Default) { BackupSerializer.fromJson(payload) }
    }

    /**
     * Subscribes to live changes for [shareCode]. [onRemoteSnapshot] is invoked with the new
     * snapshot every time the *other* device pushes an update (updates tagged with our own
     * [deviceId] are skipped). Call [ListenerRegistration.remove] (e.g. from onCleared) to stop.
     */
    fun listen(
        shareCode: String,
        deviceId: String,
        onRemoteSnapshot: (BackupSnapshot) -> Unit
    ): ListenerRegistration {
        return matches(shareCode).document(shareCode).addSnapshotListener(readerThread) { snap, error ->
            if (error != null || snap == null || !snap.exists()) return@addSnapshotListener
            if (snap.metadata.hasPendingWrites()) return@addSnapshotListener // our own optimistic write
            if (snap.getString(FIELD_UPDATED_BY) == deviceId) return@addSnapshotListener
            val payload = snap.getString(FIELD_PAYLOAD) ?: return@addSnapshotListener
            val snapshot = BackupSerializer.fromJson(payload)
            onMain { onRemoteSnapshot(snapshot) }
        }
    }

    // ---------- Rooms (req: play several matches back-to-back without a new code each time) ----------
    // A room is a lightweight, separate Firestore document from the match mirror above — it
    // only tracks which two devices currently hold its (at most two) slots, and which team
    // name each of those slots is scoring for in the room's *current* match. It deliberately
    // does not duplicate any match/innings/ball data — that still lives solely at
    // liveMatches/{roomCode}, exactly as before rooms existed.

    private const val ROOMS_COLLECTION = "rooms"
    private const val FIELD_SLOT_DEVICE_PREFIX = "slot"
    private const val FIELD_SLOT_DEVICE_SUFFIX = "DeviceId"
    private const val FIELD_SLOT_TEAM_SUFFIX = "Team"

    private fun rooms(code: String) = FirebaseFirestore.getInstance().collection(named(ROOMS_COLLECTION, code))

    /** Snapshot of one room's membership/config. [slotsFilled] tells the UI whether the room
     *  is full (req: "only 2 device should be able to join the room"). */
    data class RoomInfo(
        val roomCode: String,
        val slot1DeviceId: String?,
        val slot2DeviceId: String?,
        val slot1Team: String?,
        val slot2Team: String?,
        /** Phone that took over all scoring of the match created at [scorerMatchCreatedAt]. */
        val scorerDeviceId: String? = null,
        val scorerName: String? = null,
        val scorerMatchCreatedAt: Long? = null
    ) {
        val slotsFilled: Int get() = listOfNotNull(slot1DeviceId, slot2DeviceId).size
        fun hasDevice(deviceId: String): Boolean = slot1DeviceId == deviceId || slot2DeviceId == deviceId
        fun deviceInSlot(slot: Int): String? = if (slot == 1) slot1DeviceId else slot2DeviceId
        fun teamOfSlot(slot: Int): String? = if (slot == 1) slot1Team else slot2Team
    }

    sealed class JoinRoomResult {
        data class Joined(val slot: Int, val info: RoomInfo) : JoinRoomResult()
        /** Both places are taken; [info] lets the user pick a dead phone to replace. */
        data class Full(val info: RoomInfo) : JoinRoomResult()
        object NotFound : JoinRoomResult()
    }

    private fun DocumentSnapshot.toRoomInfo(code: String) = RoomInfo(
        roomCode = code,
        slot1DeviceId = getString("slot1DeviceId"),
        slot2DeviceId = getString("slot2DeviceId"),
        slot1Team = getString("slot1Team"),
        slot2Team = getString("slot2Team"),
        scorerDeviceId = getString(FIELD_SCORER_DEVICE),
        scorerName = getString(FIELD_SCORER_NAME),
        scorerMatchCreatedAt = getLong(FIELD_SCORER_MATCH)
    )

    /** Creates a brand-new room and claims slot 1 for [deviceId] (the creating device). */
    suspend fun createRoom(deviceId: String, test: Boolean = false): String {
        val code = generateShareCode(test)
        rooms(code).document(code).set(
            mapOf(
                "slot1DeviceId" to deviceId,
                "slot2DeviceId" to null,
                FIELD_UPDATED_AT to FieldValue.serverTimestamp()
            )
        ).await()
        return code
    }

    /**
     * Claims a free slot in room [code] for [deviceId] — or, if this device already holds a
     * slot (e.g. re-opening the app), just returns that same one. Fails with [JoinRoomResult.Full]
     * once both slots belong to *other* devices (req: "only 2 device should be able to join
     * the room 1 for each team ... if 3rd person wants to join than someone has to exit").
     * This is enforced only app-side, matching the app's existing no-login security model —
     * see firestore.rules.
     *
     * [replaceSlot]: take that slot even though another phone holds it — for a phone that died
     * and so can't tap Exit itself. The replaced phone becomes view-only if it comes back.
     */
    suspend fun joinRoom(code: String, deviceId: String, replaceSlot: Int? = null): JoinRoomResult {
        val docRef = rooms(code).document(code)
        val snap = docRef.get().await()
        if (!snap.exists()) return JoinRoomResult.NotFound

        val slot1 = snap.getString("slot1DeviceId")
        val slot2 = snap.getString("slot2DeviceId")
        val mySlot = when {
            slot1 == deviceId -> 1
            slot2 == deviceId -> 2
            slot1 == null -> 1
            slot2 == null -> 2
            else -> replaceSlot
        } ?: return JoinRoomResult.Full(snap.toRoomInfo(code))

        val alreadyMine = (mySlot == 1 && slot1 == deviceId) || (mySlot == 2 && slot2 == deviceId)
        if (!alreadyMine) {
            docRef.set(
                mapOf(
                    "$FIELD_SLOT_DEVICE_PREFIX$mySlot$FIELD_SLOT_DEVICE_SUFFIX" to deviceId,
                    FIELD_UPDATED_AT to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            ).await()
        }
        val fresh = docRef.get().await()
        return JoinRoomResult.Joined(mySlot, fresh.toRoomInfo(code))
    }

    /** One-off fetch of a room's current membership/config, e.g. right after [listen] delivers
     *  a new/updated match so the receiving device can look up which team it's now scoring
     *  for (see [setSlotTeams]). Returns null if the room doesn't exist (or was never a room —
     *  e.g. a code typo). */
    suspend fun fetchRoom(code: String): RoomInfo? {
        val snap = rooms(code).document(code).get().await()
        if (!snap.exists()) return null
        return snap.toRoomInfo(code)
    }

    /**
     * Records which team each slot is scoring for in the room's *current* match (req: "select
     * who's going to update the score for the 1st innings while creating the match"). Called
     * once by the creating device right after it starts a match in the room — the OTHER
     * device then reads this back (via [fetchRoom]) to learn its own team automatically,
     * instead of being asked to pick one after the fact.
     */
    suspend fun setSlotTeams(code: String, mySlot: Int, myTeam: String, otherTeam: String) {
        val otherSlot = if (mySlot == 1) 2 else 1
        rooms(code).document(code).set(
            mapOf(
                "$FIELD_SLOT_DEVICE_PREFIX$mySlot$FIELD_SLOT_TEAM_SUFFIX" to myTeam,
                "$FIELD_SLOT_DEVICE_PREFIX$otherSlot$FIELD_SLOT_TEAM_SUFFIX" to otherTeam,
                FIELD_UPDATED_AT to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()
    }

    /** Releases [slot] so a different device can claim it (req: an Exit button for the "had to
     *  leave the ground" case). Best-effort — the caller clears the device's own local
     *  membership ([com.example.cricketscorer.data.RoomStore.clearActiveRoom]) either way, so
     *  a failure here (e.g. offline) never leaves the device stuck thinking it's still in the
     *  room. */
    suspend fun exitRoom(code: String, deviceId: String, slot: Int) {
        // If this phone was replaced meanwhile, the slot belongs to the new phone: leave it.
        val holder = rooms(code).document(code).get().await()
            .getString("$FIELD_SLOT_DEVICE_PREFIX$slot$FIELD_SLOT_DEVICE_SUFFIX")
        if (holder != null && holder != deviceId) return
        rooms(code).document(code).set(
            mapOf(
                "$FIELD_SLOT_DEVICE_PREFIX$slot$FIELD_SLOT_DEVICE_SUFFIX" to null,
                FIELD_UPDATED_AT to FieldValue.serverTimestamp()
            ),
            SetOptions.merge()
        ).await()
    }

    /** req #1: "delete the Room and Matches inside it and it should reflect everywhere" — wipes
     *  both Firestore documents a room ever touches: its own membership doc (so a stale code
     *  can't be rejoined) and the live-match mirror at the same code (so a device that still
     *  has the code cached can't pull down a "ghost" match for a room that no longer exists).
     *  Best-effort on each half independently — a room doc that was already gone (or a room
     *  that never started a match, so it has no live-match mirror) is not an error. */
    suspend fun deleteRoom(code: String) {
        runCatching { rooms(code).document(code).delete().await() }
        runCatching { matches(code).document(code).delete().await() }
        runCatching { FirebaseFirestore.getInstance().collection(named(LIVE_COLLECTION, code)).document(code).delete().await() }
    }
}
