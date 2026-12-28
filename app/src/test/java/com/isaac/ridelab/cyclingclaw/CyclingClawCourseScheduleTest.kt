package com.isaac.ridelab.cyclingclaw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CyclingClawCourseScheduleTest {
    private val today = LocalDate.of(2026, 12, 28)
    private fun course(id: String, date: String, time: String = "08:00", completed: Boolean = false,
                       description: String = "- 10m 50%", type: String = "IndoorRide") =
        CyclingClawCourse(id, date, time, "Course $id", description, type, 30, null, null, completed)

    @Test fun onlyTodaysIncompleteCyclingCoursesCanStart() {
        val completedToday = course("done", "2026-12-28", completed = true)
        val past = course("past", "2026-12-27")
        val future = course("future", "2026-12-29")
        val todayCourse = course("today", "2026-12-28")
        assertTrue(todayCourse.canStartOn(today))
        assertFalse(completedToday.canStartOn(today))
        assertFalse(past.canStartOn(today))
        assertFalse(future.canStartOn(today))
        assertFalse(course("empty", "2026-12-28", description = "").canStartOn(today))
        assertFalse(course("road", "2026-12-28", type = "Ride").canStartOn(today))
        assertFalse(course("strength", "2026-12-28", type = "Strength").canStartOn(today))
        assertFalse(course("stretch", "2026-12-28", type = "Stretch").canStartOn(today))
        assertFalse(course("run", "2026-12-28", type = "Run").canStartOn(today))
    }

    @Test fun homeShowsOnlyTodayUnfinishedSortedByTime() {
        val all = listOf(
            course("late", "2026-12-28", time = "18:00"),
            course("done", "2026-12-28", completed = true),
            course("early", "2026-12-28", time = "06:30"),
            course("tomorrow", "2026-12-29"),
        )
        assertEquals(listOf("early", "late"), todayPendingCourses(all, today).map { it.id })
    }

    @Test fun calendarOrdersTodayThenUpcomingThenRecentPast() {
        val all = listOf(
            course("past-old", "2026-12-20"),
            course("future-late", "2027-01-02"),
            course("past-new", "2026-12-27"),
            course("today", "2026-12-28", time = "09:00"),
            course("future-soon", "2026-12-30"),
        )
        assertEquals(
            listOf("today", "future-soon", "future-late", "past-new", "past-old"),
            calendarOrderedCourses(all, today).map { it.id },
        )
    }
}
