package com.example.cricketscorer.stats

import com.example.cricketscorer.data.BackupSnapshot
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.data.PlayerEntity
import com.example.cricketscorer.data.PlayerMergeEntity

/**
 * One way of writing a player's name: every word starts with a capital, the rest is small.
 * "RAJA TEACHER", "raja teacher" and "Raja  teacher" are all saved as "Raja Teacher", so they can't
 * become two players in a scorecard.
 *
 * Done wherever a name comes in: when it is saved (CricketRepository), when a match is read from
 * another phone, the cloud or a backup (BackupSerializer, also from older app versions), and once
 * per app start for what is already on the phone (CricketDao.tidyNames). The web page does the same
 * (proper in index.html): change one only together with the other. Team names are left as typed.
 */
object NameCase {

    fun of(name: String): String = words(PlayerIdentity.clean(name))

    /** Keeps spaces and length, so it can be used while someone is typing. */
    fun words(text: String): String {
        val out = StringBuilder(text.length)
        var inWord = false
        for (c in text) {
            out.append(if (inWord) c.lowercaseChar() else c.uppercaseChar())
            // "(ODDA)" -> "(Odda)", "M.S" -> "M.S", "ravi's" -> "Ravi's"
            inWord = c.isLetterOrDigit() || (inWord && (c == '\'' || c == '’'))
        }
        return out.toString()
    }

    fun tidy(i: InningsEntity, name: (String) -> String = ::of): InningsEntity = i.copy(
        strikerName = name(i.strikerName), nonStrikerName = name(i.nonStrikerName), currentBowlerName = name(i.currentBowlerName)
    )

    fun tidy(b: BallEventEntity, name: (String) -> String = ::of): BallEventEntity = b.copy(
        strikerName = name(b.strikerName), dismissedPlayerName = name(b.dismissedPlayerName), bowlerName = name(b.bowlerName),
        fielderName = name(b.fielderName), fielder2Name = name(b.fielder2Name),
        preStrikerName = name(b.preStrikerName), preNonStrikerName = name(b.preNonStrikerName)
    )

    fun tidy(p: PlayerEntity, name: (String) -> String = ::of): PlayerEntity = p.copy(name = name(p.name))

    fun tidy(m: PlayerMergeEntity, name: (String) -> String = ::of): PlayerMergeEntity =
        m.copy(fromName = name(m.fromName), toName = name(m.toName))

    /** Every name in [s]. There are thousands of balls and few names: each is worked out once. */
    fun tidy(s: BackupSnapshot): BackupSnapshot {
        val name = remembering()
        return s.copy(
            innings = s.innings.map { tidy(it, name) }, ballEvents = s.ballEvents.map { tidy(it, name) },
            players = s.players.map { tidy(it, name) }, playerMerges = s.playerMerges.map { tidy(it, name) }
        )
    }

    fun remembering(): (String) -> String {
        val known = HashMap<String, String>()
        return { raw -> known.getOrPut(raw) { of(raw) } }
    }
}
