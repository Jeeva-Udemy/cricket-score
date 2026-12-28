package com.example.cricketscorer.data

import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.random.Random

/**
 * Row ids that never clash between phones.
 *
 * Cloud Sync copies rows between phones with their ids unchanged. With plain auto-increment ids
 * every phone counts 1, 2, 3..., so a match arriving from another phone could land on — and
 * replace — an unrelated match already stored here. These ids are "current time in ms x 1024 +
 * random", always increasing on one phone, and small enough (< 2^53) for the web page's
 * JavaScript numbers.
 */
object UniqueId {
    private val last = AtomicLong(0)

    fun next(): Long = last.updateAndGet { prev ->
        max(prev + 1, (System.currentTimeMillis() shl 10) or Random.nextLong(1024))
    }
}
