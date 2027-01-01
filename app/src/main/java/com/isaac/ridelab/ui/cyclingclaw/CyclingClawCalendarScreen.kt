package com.isaac.ridelab.ui.cyclingclaw

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.cyclingclaw.CyclingClawCourse
import com.isaac.ridelab.cyclingclaw.calendarOrderedCourses
import com.isaac.ridelab.cyclingclaw.canStartOn
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.RideLabTopBar
import com.isaac.ridelab.ui.theme.StatusPill
import com.isaac.ridelab.ui.screen.WorkoutProfileBar
import com.isaac.ridelab.workout.WorkoutStructureCodec
import java.time.LocalDate

/**
 * CyclingClaw's scheduled training calendar. Calendar courses are ephemeral;
 * the permanent CyclingClaw course import remains on its own tab.
 */
@Composable
internal fun CyclingClawCalendarScreen(
    state: CyclingClawUiState,
    today: LocalDate,
    startBlocked: Boolean,
    onBack: () -> Unit,
    onOpenCyclingClaw: () -> Unit,
    onSync: () -> Unit,
    onStartCourse: (CyclingClawCourse) -> Unit,
    onDeleteCourse: (CyclingClawCourse) -> Unit,
    onLoadStructure: (CyclingClawCourse) -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    // Entering the calendar is an explicit user action: fetch the live schedule.
    LaunchedEffect(state.initialized, state.signedIn) {
        if (state.initialized && state.signedIn) onSync()
    }
    val todayText = today.toString()
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingDelete = pendingDeleteId?.let { id -> state.courses.firstOrNull { it.id == id } }
    state.notice?.let { CyclingClawNoticeDialog(it, onDismissNotice) }
    pendingDelete?.let { course ->
        AlertDialog(
            onDismissRequest = { if (state.deletingCourseId == null) pendingDeleteId = null },
            title = { Text(stringResource(R.string.workout_delete)) },
            text = { Text(stringResource(R.string.cyclingclaw_calendar_delete_confirm, course.name)) },
            confirmButton = {
                TextButton(enabled = state.deletingCourseId == null, onClick = {
                    pendingDeleteId = null
                    onDeleteCourse(course)
                }) { Text(stringResource(R.string.erg_confirm)) }
            },
            dismissButton = {
                TextButton(enabled = state.deletingCourseId == null, onClick = { pendingDeleteId = null }) {
                    Text(stringResource(R.string.erg_cancel))
                }
            },
        )
    }
    Column(modifier.fillMaxSize()) {
        RideLabTopBar(
            title = { Text(stringResource(R.string.cyclingclaw_calendar_title), fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            },
            actions = {
                TextButton(
                    onClick = onSync,
                    enabled = state.initialized && state.signedIn && !state.busy &&
                        state.deletingCourseId == null && state.startingCourseId == null,
                ) { Text(stringResource(R.string.cyclingclaw_calendar_sync)) }
            },
        )
        when {
            !state.initialized -> CenteredMessage(stringResource(R.string.cyclingclaw_loading))
            !state.signedIn -> Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.cyclingclaw_calendar_login_required), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onOpenCyclingClaw) { Text(stringResource(R.string.cyclingclaw_connect)) }
            }
            state.busy && !state.coursesLoaded -> CenteredMessage(stringResource(R.string.cyclingclaw_loading))
            state.coursesLoaded && state.courses.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.cyclingclaw_calendar_empty), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.cyclingclaw_calendar_today_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.busy) item(key = "calendar-progress") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (startBlocked) item(key = "calendar-blocked") {
                    Text(
                        stringResource(R.string.workout_trainer_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                item(key = "calendar-hint") {
                    Text(
                        stringResource(R.string.cyclingclaw_calendar_today_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(calendarOrderedCourses(state.courses, today), key = { "calendar-${it.id}" }) { course ->
                    CalendarCourseCard(
                        course = course,
                        todayText = todayText,
                        startBlocked = startBlocked,
                        starting = state.startingCourseId == course.id,
                        deleting = state.deletingCourseId == course.id,
                        operationBusy = state.busy || state.deletingCourseId != null || state.startingCourseId != null,
                        onStart = { onStartCourse(course) },
                        onDelete = { pendingDeleteId = course.id },
                        structureJson = state.courseStructures[course.id],
                        structureLoading = course.id in state.courseStructureLoading,
                        structureRevision = state.courseStructureRevision,
                        onLoadStructure = { onLoadStructure(course) },
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun CalendarCourseCard(
    course: CyclingClawCourse,
    todayText: String,
    startBlocked: Boolean,
    starting: Boolean,
    deleting: Boolean,
    operationBusy: Boolean,
    onStart: () -> Unit,
    onDelete: () -> Unit,
    structureJson: String?,
    structureLoading: Boolean,
    structureRevision: Int,
    onLoadStructure: () -> Unit,
) {
    val today = course.date == todayText
    val canStart = course.canStartOn(LocalDate.parse(todayText))
    LaunchedEffect(course.id, structureRevision) { onLoadStructure() }
    val structure = remember(structureJson) { WorkoutStructureCodec.decode(structureJson) }
    RideLabCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    course.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    course.completed -> StatusPill(stringResource(R.string.history_completed), active = true)
                    today -> StatusPill(stringResource(R.string.cyclingclaw_calendar_today), active = true)
                }
            }
            Text(
                listOf(if (today) stringResource(R.string.cyclingclaw_calendar_today) else course.date, course.time)
                    .filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            course.durationMinutes?.let {
                Text(
                    stringResource(R.string.workout_duration, it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (structure != null) {
                WorkoutProfileBar(structure.definition, Modifier.fillMaxWidth().height(42.dp))
            } else if (structureLoading) {
                Box(Modifier.fillMaxWidth().height(42.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
            if (course.description.isNotBlank()) {
                Text(
                    course.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                course.completed -> Text(
                    stringResource(R.string.history_completed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                course.date < todayText -> Text(
                    stringResource(R.string.cyclingclaw_calendar_expired),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                course.date > todayText -> Text(
                    stringResource(R.string.cyclingclaw_calendar_future),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                !course.importable -> Text(
                    stringResource(R.string.cyclingclaw_no_steps),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                else -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(
                        onClick = onStart,
                        enabled = canStart && !startBlocked && !operationBusy,
                    ) {
                        if (starting) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.cyclingclaw_loading))
                        } else {
                            Text(stringResource(R.string.cyclingclaw_calendar_start))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !operationBusy, onClick = onDelete) {
                    if (deleting) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.cyclingclaw_loading))
                    } else {
                        Text(stringResource(R.string.workout_delete))
                    }
                }
            }
        }
    }
}
