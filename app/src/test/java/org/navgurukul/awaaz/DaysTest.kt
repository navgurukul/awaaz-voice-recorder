package org.navgurukul.awaaz

import org.junit.Assert.assertEquals
import org.junit.Test
import org.navgurukul.awaaz.data.Day
import org.navgurukul.awaaz.data.Days
import org.navgurukul.awaaz.data.Recording
import java.time.LocalDateTime
import java.time.ZoneId

class DaysTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).atZone(ist).toInstant().toEpochMilli()
    private val now = at(20, 9)

    @Test fun headingsFollowTheCalendarDayNotTwentyFourHours() {
        assertEquals(Day.TODAY, Days.of(at(20, 0, 5), now, ist))
        assertEquals(Day.YESTERDAY, Days.of(at(19, 23, 59), now, ist)) // last night, though under 24 hours ago
        assertEquals(Day.YESTERDAY, Days.of(at(19, 0, 1), now, ist))
        assertEquals(Day.THIS_WEEK, Days.of(at(14, 12), now, ist))
        assertEquals(Day.EARLIER, Days.of(at(13, 12), now, ist))
        assertEquals(Day.TODAY, Days.of(at(20, 10), now, ist)) // a clock a little ahead still counts as today
    }

    @Test fun groupsKeepNewestFirstAndSkipEmptyHeadings() {
        val items = listOf(at(20, 8), at(20, 7), at(10, 7)).mapIndexed { i, t -> Recording("r$i", "R$i", t) }
        val g = Days.group(items, now, ist)
        assertEquals(listOf(Day.TODAY, Day.EARLIER), g.map { it.first })
        assertEquals(listOf("r0", "r1"), g[0].second.map { it.id })
    }
}
