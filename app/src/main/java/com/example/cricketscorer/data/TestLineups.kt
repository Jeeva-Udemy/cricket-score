package com.example.cricketscorer.data

import android.content.Context
import com.example.cricketscorer.stats.Lineup
import com.example.cricketscorer.stats.NameCase
import org.json.JSONArray
import org.json.JSONObject

/** Players chosen for a test match. Only on this phone: test matches never touch the real lists. */
object TestLineups {
    private fun prefs(c: Context) = c.getSharedPreferences("test_lineups", Context.MODE_PRIVATE)

    fun save(c: Context, matchId: Long, lineup: Lineup) = prefs(c).edit().putString(
        "$matchId", JSONObject().put("a", JSONArray(lineup.teamA.orEmpty())).put("b", JSONArray(lineup.teamB.orEmpty())).toString()
    ).apply()

    fun get(c: Context, matchId: Long): Lineup? = prefs(c).getString("$matchId", null)?.let { text ->
        runCatching {
            val json = JSONObject(text)
            fun names(side: String) = json.getJSONArray(side).let { l -> (0 until l.length()).map { NameCase.of(l.getString(it)) }.distinct() }
            Lineup(names("a"), names("b"))
        }.getOrNull()
    }
}
