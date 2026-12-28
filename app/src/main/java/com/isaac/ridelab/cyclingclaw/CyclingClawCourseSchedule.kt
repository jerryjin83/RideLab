package com.isaac.ridelab.cyclingclaw

import java.time.LocalDate

/** True only for today's unfinished cycling course with usable structured steps. */
internal fun CyclingClawCourse.canStartOn(today: LocalDate): Boolean =
    isIndoorTrainerCourse && !completed && date == today.toString() && importable

/** Home shows only today's unfinished courses; blank times sort first. */
internal fun todayPendingCourses(courses: List<CyclingClawCourse>, today: LocalDate): List<CyclingClawCourse> =
    courses.filter { it.isIndoorTrainerCourse && !it.completed && it.date == today.toString() }
        .sortedWith(compareBy<CyclingClawCourse> { it.time.ifBlank { "00:00" } }.thenBy { it.name })

/**
 * Calendar page ordering: today first, then upcoming nearest-first, then past
 * newest-first. Ties never depend on server discovery or map iteration order.
 */
internal fun calendarOrderedCourses(courses: List<CyclingClawCourse>, today: LocalDate): List<CyclingClawCourse> {
    val todayText = today.toString()
    return courses.sortedWith(
        compareBy<CyclingClawCourse> {
            when {
                it.date == todayText -> 0
                it.date > todayText -> 1
                else -> 2
            }
        }.thenBy {
            if (it.date > todayText) it.date else ""
        }.thenByDescending {
            if (it.date < todayText) it.date else ""
        }.thenBy {
            it.date
        }.thenBy { it.time }.thenBy { it.name }.thenBy { it.id }
    )
}
