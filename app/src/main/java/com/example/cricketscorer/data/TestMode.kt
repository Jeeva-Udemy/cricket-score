package com.example.cricketscorer.data

import android.content.Context

/**
 * Test matches: an Admin can try anything in the app without touching the real matches.
 *
 * A match is a test match when its live / shared code starts with TEST. The code travels with the
 * match to every phone, so nothing else has to be stored. A test match
 *  - is kept on this phone, and mirrored only to the test_... collections in Firestore, which the
 *    real live list, the web page's history and older app versions never read;
 *  - is left out of stats, rankings, dashboards, team sharing, the archive and backups. All of
 *    those read matches through [CricketRepository.getFullBackupSnapshot], which leaves it out.
 */
object TestMode {
    const val PREFIX = "TEST"

    /** Normal shared codes have 6 characters, so "TEST" plus 4 more can never be one of them. */
    fun isTestCode(code: String?): Boolean = code != null && code.length >= 8 && code.startsWith(PREFIX)

    /** Only Admins can start a test match (anyone with its code can join it). */
    fun isAdmin(context: Context): Boolean =
        UserProfileStore.isAdminSession(context) || UserProfileStore.cachedRole(context) == TeamRole.ADMIN
}

val MatchEntity.isTest: Boolean get() = TestMode.isTestCode(liveCode) || TestMode.isTestCode(shareCode)
