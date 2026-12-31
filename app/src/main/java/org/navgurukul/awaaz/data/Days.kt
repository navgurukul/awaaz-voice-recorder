package org.navgurukul.awaaz.data

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Which heading a recording goes under on the home screen. Pure, so it is tested. */
enum class Day { TODAY, YESTERDAY, THIS_WEEK, EARLIER }

object Days {
    fun of(createdAt: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): Day {
        val d = Instant.ofEpochMilli(createdAt).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val ago = ChronoUnit.DAYS.between(d, today)
        return when {
            ago <= 0 -> Day.TODAY
            ago == 1L -> Day.YESTERDAY
            ago < 7 -> Day.THIS_WEEK
            else -> Day.EARLIER
        }
    }

    /** Recordings (newest first) split under their headings, keeping their order. Empty groups are left out. */
    fun group(items: List<Recording>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Day, List<Recording>>> =
        items.groupBy { of(it.createdAt, now, zone) }.toList().sortedBy { it.first.ordinal }
}
