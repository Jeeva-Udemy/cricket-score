package com.example.cricketscorer.data

/**
 * A player's profile page (photo + personal details). Career numbers are not stored here: they
 * are always worked out from the scored matches (see stats/PlayerStatsCalculator).
 */
data class PlayerProfile(
    /** Firestore document id; blank = not saved yet. */
    val id: String = "",
    val name: String = "",
    val team: String = "",
    val playingRole: String = "",
    val battingStyle: String = "",
    val bowlingStyle: String = "",
    val jerseyNumber: String = "",
    /** dd/MM/yyyy, optional. */
    val dateOfBirth: String = "",
    val birthPlace: String = "",
    val about: String = "",
    /** Login number of the player, who may then edit this profile. */
    val ownerMobile: String = "",
    /** Small JPEG as Base64 for lists; the full photo is stored separately. */
    val thumbnail: String = "",
    val updatedBy: String = "",
    val updatedAtMs: Long = 0L
) {
    companion object {
        val PLAYING_ROLES = listOf("Batter", "Bowler", "Batting All-rounder", "Bowling All-rounder", "WK-Batter")
        val BATTING_STYLES = listOf("Right-hand bat", "Left-hand bat")
        val BOWLING_STYLES = listOf(
            "Right-arm fast", "Right-arm medium", "Right-arm off-break", "Right-arm leg-break",
            "Left-arm fast", "Left-arm medium", "Left-arm orthodox", "Left-arm wrist-spin", "Doesn't bowl"
        )

        /** Age in full years for a dd/MM/yyyy date, or null when it isn't a real past date. */
        fun ageOf(dateOfBirth: String, today: java.util.Calendar = java.util.Calendar.getInstance()): Int? {
            val parts = dateOfBirth.trim().split("/", "-", ".").mapNotNull { it.trim().toIntOrNull() }
            if (parts.size != 3 || parts[2] < 1900) return null
            val birth = java.util.Calendar.getInstance().apply {
                clear()
                isLenient = false
                set(parts[2], parts[1] - 1, parts[0])
            }
            if (runCatching { birth.timeInMillis }.isFailure || birth.after(today)) return null
            var age = today.get(java.util.Calendar.YEAR) - parts[2]
            val monthDay = (today.get(java.util.Calendar.MONTH) + 1) * 100 + today.get(java.util.Calendar.DAY_OF_MONTH)
            if (monthDay < parts[1] * 100 + parts[0]) age--
            return age
        }
    }
}
