package com.example.cricketscorer.sync

import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.withTimeoutOrNull
import com.example.cricketscorer.stats.NameCase
import com.example.cricketscorer.stats.PlayerIdentity
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.data.PlayerProfile
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.tasks.await

/**
 * Player profiles in Firestore, shared by every phone.
 *
 *  player_profiles/{id}  details + a tiny photo for lists
 *  player_photos/{id}    the full photo (Base64 JPEG, well under Firestore's 1 MB limit), only
 *                        downloaded when a profile is opened
 *
 * Photos live in Firestore rather than Firebase Storage because Storage needs the paid plan.
 */
object PlayerProfileHub {

    private fun db() = FirebaseFirestore.getInstance()
    private fun profiles() = db().collection("player_profiles")
    private fun photos() = db().collection("player_photos")

    sealed class PhotoChange {
        object Keep : PhotoChange()
        object Remove : PhotoChange()
        data class Replace(val fullBase64: String, val thumbnailBase64: String) : PhotoChange()
    }

    fun listen(onUpdate: (List<PlayerProfile>) -> Unit, onError: (Exception) -> Unit): ListenerRegistration =
        profiles().addSnapshotListener { snap, error ->
            if (error != null) { onError(error); return@addSnapshotListener }
            if (snap != null) onUpdate(snap.documents.mapNotNull { it.toProfile() })
        }

    /** All profiles once; without internet (or a slow one) those already on this phone. */
    suspend fun all(): List<PlayerProfile> {
        val now = withTimeoutOrNull(6_000L) { runCatching { profiles().get(Source.SERVER).await() }.getOrNull() }
            ?: runCatching { profiles().get(Source.CACHE).await() }.getOrNull()
        return now?.documents.orEmpty().mapNotNull { it.toProfile() }
    }

    /** Only the name and team; photo and details stay. */
    suspend fun rename(id: String, name: String, team: String) {
        profiles().document(id).set(
            mapOf("name" to NameCase.of(name), "team" to team, "updatedAtMillis" to System.currentTimeMillis(), "updatedAt" to FieldValue.serverTimestamp()),
            SetOptions.merge()
        ).await()
    }

    /** Follows the profile of the person using this phone, see [mineOf]. */
    fun listenMine(mobile: String, name: String, onUpdate: (PlayerProfile?) -> Unit): ListenerRegistration =
        listen(onUpdate = { onUpdate(mineOf(it, mobile, name)) }, onError = {})

    /**
     * The profile with this login number; else the only one with this name, if it belongs to no
     * other number. A profile with a photo goes before one without.
     */
    internal fun mineOf(profiles: List<PlayerProfile>, mobile: String, name: String): PlayerProfile? {
        val own = profiles.filter { mobile.isNotBlank() && UserProfileStore.normalizeMobile(it.ownerMobile) == mobile }
        own.maxWithOrNull(compareBy({ it.thumbnail.isNotBlank() }, { it.updatedAtMs }))?.let { return it }
        return profiles.filter { name.isNotBlank() && PlayerIdentity.keyPart(it.name) == PlayerIdentity.keyPart(name) }
            .singleOrNull()?.takeIf { it.ownerMobile.isBlank() }
    }

    /** Saves [profile] as the one profile of its login number; other profiles lose that number. */
    suspend fun saveMine(profile: PlayerProfile, photo: PhotoChange) {
        save(profile, photo)
        profiles().whereEqualTo("ownerMobile", profile.ownerMobile).get().await().documents
            .filter { it.id != profile.id && (profile.id.isNotBlank() || it.getString("name") != NameCase.of(profile.name) || it.getString("team").orEmpty() != profile.team) }
            .forEach { it.reference.set(mapOf("ownerMobile" to ""), SetOptions.merge()).await() }
    }

    suspend fun save(profile: PlayerProfile, photo: PhotoChange) {
        val id = profile.id.ifBlank { profiles().document().id }
        val thumbnail = when (photo) {
            PhotoChange.Keep -> profile.thumbnail
            PhotoChange.Remove -> ""
            is PhotoChange.Replace -> photo.thumbnailBase64
        }
        val batch = db().batch()
        batch.set(
            profiles().document(id),
            mapOf(
                "name" to NameCase.of(profile.name),
                "team" to profile.team,
                "playingRole" to profile.playingRole,
                "battingStyle" to profile.battingStyle,
                "bowlingStyle" to profile.bowlingStyle,
                "jerseyNumber" to profile.jerseyNumber,
                "dateOfBirth" to profile.dateOfBirth,
                "birthPlace" to profile.birthPlace,
                "about" to profile.about,
                "ownerMobile" to profile.ownerMobile,
                "thumbnail" to thumbnail,
                "updatedBy" to profile.updatedBy,
                "updatedAtMillis" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
        when (photo) {
            PhotoChange.Keep -> Unit
            PhotoChange.Remove -> batch.delete(photos().document(id))
            is PhotoChange.Replace -> batch.set(photos().document(id), mapOf("jpeg" to photo.fullBase64))
        }
        batch.commit().await()
    }

    suspend fun delete(id: String) {
        db().batch().delete(profiles().document(id)).delete(photos().document(id)).commit().await()
    }

    suspend fun photo(id: String): String? = photos().document(id).get().await().getString("jpeg")

    private fun DocumentSnapshot.toProfile(): PlayerProfile? {
        val name = getString("name")?.takeIf { it.isNotBlank() }?.let { NameCase.of(it) } ?: return null
        return PlayerProfile(
            id = id,
            name = name,
            team = getString("team").orEmpty(),
            playingRole = getString("playingRole").orEmpty(),
            battingStyle = getString("battingStyle").orEmpty(),
            bowlingStyle = getString("bowlingStyle").orEmpty(),
            jerseyNumber = getString("jerseyNumber").orEmpty(),
            dateOfBirth = getString("dateOfBirth").orEmpty(),
            birthPlace = getString("birthPlace").orEmpty(),
            about = getString("about").orEmpty(),
            ownerMobile = getString("ownerMobile").orEmpty(),
            thumbnail = getString("thumbnail").orEmpty(),
            updatedBy = getString("updatedBy").orEmpty(),
            updatedAtMs = getLong("updatedAtMillis") ?: 0L
        )
    }
}
