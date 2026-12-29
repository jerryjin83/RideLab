package com.isaac.ridelab.ui.cyclingclaw

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.analytics.BodyWeight
import com.isaac.ridelab.analytics.TrainingAnalytics
import com.isaac.ridelab.cyclingclaw.CyclingClawAccount
import com.isaac.ridelab.cyclingclaw.CyclingClawClient
import com.isaac.ridelab.cyclingclaw.CyclingClawCourse
import com.isaac.ridelab.cyclingclaw.CyclingClawEndpointPolicy
import com.isaac.ridelab.cyclingclaw.CyclingClawError
import com.isaac.ridelab.cyclingclaw.canStartOn
import com.isaac.ridelab.cyclingclaw.CyclingClawResult
import com.isaac.ridelab.data.model.StoredRideStatus
import com.isaac.ridelab.data.repository.WorkoutImportResult
import com.isaac.ridelab.workout.WorkoutSource
import com.isaac.ridelab.workout.WorkoutStructureCodec
import com.isaac.ridelab.workout.ZwoParseError
import com.isaac.ridelab.workout.ZwoParseResult
import com.isaac.ridelab.workout.ZwoParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.time.LocalDate

sealed interface CyclingClawNotice {
    data class Imported(val name: String) : CyclingClawNotice
    data class ImportFailed(val error: ZwoParseError?) : CyclingClawNotice
    data class Failure(val error: CyclingClawError, val detail: String? = null) : CyclingClawNotice
    data class ProfileSynced(val ftp: Int?, val weightKg: Double?) : CyclingClawNotice
    data object InputRequired : CyclingClawNotice
}

data class CyclingClawUiState(
    val initialized: Boolean = false,
    val serverUrl: String = CyclingClawEndpointPolicy.DEFAULT_SERVER,
    val username: String = "",
    val allowLocalHttp: Boolean = false,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val coursesLoaded: Boolean = false,
    val courses: List<CyclingClawCourse> = emptyList(),
    val importingCourseId: String? = null,
    val deletingCourseId: String? = null,
    val startingCourseId: String? = null,
    /** Set after a today's calendar workout was downloaded and is ready to start. */
    val calendarStartKey: String? = null,
    /** Structured ZWO snapshots used to draw the profile of each calendar card. */
    val courseStructures: Map<String, String> = emptyMap(),
    val courseStructureLoading: Set<String> = emptySet(),
    val courseStructureRevision: Int = 0,
    val profileSyncing: Boolean = false,
    val profileRevision: Int = 0,
    val notice: CyclingClawNotice? = null
)

/**
 * Owns the CyclingClaw login session and course import. Network calls only run
 * after an explicit login/refresh/import action from the CyclingClaw screen.
 */
class CyclingClawViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RideLabApplication
    private val store = app.cyclingClawAccountStore
    private val client = CyclingClawClient()
    private val repository = app.workoutRepository

    private val mutableState = MutableStateFlow(CyclingClawUiState())
    val state: StateFlow<CyclingClawUiState> = mutableState.asStateFlow()

    private var account: CyclingClawAccount? = null
    private val structureLoading = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) { runCatching { store.read() }.getOrNull() }
            if (restored == null) {
                mutableState.update {
                    it.copy(initialized = true, notice = CyclingClawNotice.Failure(CyclingClawError.STORAGE))
                }
            } else {
                account = restored
                mutableState.update {
                    it.copy(
                        initialized = true,
                        serverUrl = restored.serverUrl,
                        username = restored.username,
                        allowLocalHttp = restored.allowLocalHttp,
                        signedIn = restored.signedIn
                    )
                }
            }
        }
    }

    fun login(serverUrl: String, username: String, password: String, allowLocalHttp: Boolean) {
        val url = serverUrl.trim()
        val name = username.trim()
        if (url.isEmpty() || name.isEmpty() || password.isEmpty()) {
            mutableState.update { it.copy(notice = CyclingClawNotice.InputRequired) }
            return
        }
        if (mutableState.value.busy) return
        mutableState.update {
            it.copy(
                busy = true, notice = null, serverUrl = url, username = name,
                allowLocalHttp = allowLocalHttp
            )
        }
        viewModelScope.launch {
            when (val result = client.login(url, name, password, allowLocalHttp)) {
                is CyclingClawResult.Success -> {
                    val next = CyclingClawAccount(url, name, result.value, allowLocalHttp)
                    account = next
                    val saved = withContext(Dispatchers.IO) {
                        runCatching { store.save(next) }.isSuccess
                    }
                    mutableState.update {
                        it.copy(
                            busy = true, signedIn = true, coursesLoaded = false,
                            courses = emptyList(), courseStructures = emptyMap(),
                            courseStructureLoading = emptySet(), courseStructureRevision = it.courseStructureRevision + 1,
                            profileSyncing = true
                        )
                    }
                    // A fresh login refreshes the RideLab profile before the course list.
                    if (!syncProfileNow(next)) return@launch
                    mutableState.update { it.copy(busy = false) }
                    loadCourses(if (saved) null else CyclingClawNotice.Failure(CyclingClawError.STORAGE))
                }
                is CyclingClawResult.Failure -> mutableState.update {
                    it.copy(
                        busy = false,
                        notice = CyclingClawNotice.Failure(result.error, result.detail)
                    )
                }
            }
        }
    }

    fun logout() {
        val current = account ?: return
        if (mutableState.value.busy || mutableState.value.importingCourseId != null ||
            mutableState.value.deletingCourseId != null || mutableState.value.startingCourseId != null ||
            mutableState.value.profileSyncing) return
        val cleared = current.copy(token = "")
        account = cleared
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { store.save(cleared) } }
            mutableState.update {
                it.copy(
                    signedIn = false, courses = emptyList(), coursesLoaded = false,
                    deletingCourseId = null, startingCourseId = null, calendarStartKey = null,
                    courseStructures = emptyMap(), courseStructureLoading = emptySet(),
                    courseStructureRevision = it.courseStructureRevision + 1,
                    profileSyncing = false, notice = null
                )
            }
        }
    }

    fun refreshCourses(reportFailure: Boolean = true) {
        loadCourses(reportFailure = reportFailure)
    }

    /** Delete one calendar event; the permanent CyclingClaw course library is unaffected. */
    fun deleteCourse(course: CyclingClawCourse) {
        val current = account ?: return
        val state = mutableState.value
        if (current.token.isBlank() || state.busy || state.importingCourseId != null ||
            state.deletingCourseId != null || state.startingCourseId != null) return
        mutableState.update { it.copy(deletingCourseId = course.id, notice = null) }
        viewModelScope.launch {
            when (val result = client.deleteTrainingEvent(
                current.serverUrl, current.token, course.id, current.allowLocalHttp
            )) {
                is CyclingClawResult.Success -> mutableState.update {
                    it.copy(deletingCourseId = null,
                        courses = it.courses.filterNot { c -> c.id == course.id },
                        courseStructures = it.courseStructures - course.id,
                        courseStructureLoading = it.courseStructureLoading - course.id)
                }
                is CyclingClawResult.Failure -> if (result.error == CyclingClawError.UNAUTHORIZED) {
                    expireSession(result.detail)
                } else {
                    mutableState.update {
                        it.copy(deletingCourseId = null,
                            notice = CyclingClawNotice.Failure(result.error, result.detail))
                    }
                }
            }
        }
    }

    /**
     * Download today's scheduled ZWO into an ephemeral course, not the permanent
     * library. AppShell observes [CyclingClawUiState.calendarStartKey] and starts it.
     */
    fun startCalendarCourse(course: CyclingClawCourse, today: LocalDate = LocalDate.now()) {
        val current = account ?: return
        val state = mutableState.value
        if (current.token.isBlank() || !course.canStartOn(today) || state.busy ||
            state.importingCourseId != null || state.deletingCourseId != null ||
            state.startingCourseId != null) return
        mutableState.update { it.copy(startingCourseId = course.id, notice = null) }
        viewModelScope.launch {
            when (val result = client.downloadWorkout(
                current.serverUrl, current.token, course.id, current.allowLocalHttp
            )) {
                is CyclingClawResult.Success -> {
                    val imported = withContext(Dispatchers.IO) {
                        repository.importCalendarWorkout(
                            ByteArrayInputStream(result.value), course.name + ".zwo", course.id
                        )
                    }
                    mutableState.update {
                        it.copy(
                            startingCourseId = null,
                            calendarStartKey = (imported as? WorkoutImportResult.Imported)?.definition?.key,
                            notice = when (imported) {
                                is WorkoutImportResult.Imported -> null
                                is WorkoutImportResult.ParseFailed -> CyclingClawNotice.ImportFailed(imported.error)
                                WorkoutImportResult.IoFailed -> CyclingClawNotice.ImportFailed(null)
                            }
                        )
                    }
                }
                is CyclingClawResult.Failure -> if (result.error == CyclingClawError.UNAUTHORIZED) {
                    expireSession(result.detail)
                } else {
                    mutableState.update {
                        it.copy(startingCourseId = null,
                            notice = CyclingClawNotice.Failure(result.error, result.detail))
                    }
                }
            }
        }
    }

    /**
     * Load a calendar card's structured profile only when its row is composed.
     * The ZWO bytes never enter the persistent workbook library.
     */
    fun ensureCourseStructure(course: CyclingClawCourse) {
        val current = account ?: return
        val version = mutableState.value.courseStructureRevision
        val loadedKey = "$version:${course.id}"
        if (current.token.isBlank() || !course.importable || !structureLoading.add(loadedKey)) return
        mutableState.update {
            it.copy(courseStructureLoading = it.courseStructureLoading + course.id)
        }
        viewModelScope.launch {
            try {
                when (val result = client.downloadWorkout(
                    current.serverUrl, current.token, course.id, current.allowLocalHttp
                )) {
                    is CyclingClawResult.Success -> {
                        val encoded = withContext(Dispatchers.Default) {
                            val parsed = ZwoParser.parse(result.value, "calendar-preview:${course.id}", course.name)
                            (parsed as? ZwoParseResult.Success)?.let {
                                WorkoutStructureCodec.encode(it.definition, course.name)
                            }
                        }
                        if (version == mutableState.value.courseStructureRevision) {
                            mutableState.update {
                                it.copy(
                                    courseStructures = if (encoded != null) it.courseStructures + (course.id to encoded) else it.courseStructures,
                                    courseStructureLoading = it.courseStructureLoading - course.id,
                                )
                            }
                        }
                    }
                    is CyclingClawResult.Failure -> if (version == mutableState.value.courseStructureRevision) {
                        mutableState.update {
                            it.copy(courseStructureLoading = it.courseStructureLoading - course.id)
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabCyclingClaw", "Could not load course structure id=${course.id}", error)
                if (version == mutableState.value.courseStructureRevision) {
                    mutableState.update { it.copy(courseStructureLoading = it.courseStructureLoading - course.id) }
                }
            } finally {
                structureLoading.remove(loadedKey)
            }
        }
    }

    fun consumeCalendarStart() {
        mutableState.update { it.copy(calendarStartKey = null) }
    }

    /**
     * Called after a ride session ends. Only a successfully COMPLETED ride linked
     * to a today's calendar event marks that event complete.
     */
    fun onCalendarRideFinished(sessionId: Long) {
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) {
                runCatching { app.rideRepository.analyticsSession(sessionId) }.getOrNull()
            } ?: return@launch
            val eventId = session.calendarEventId ?: return@launch
            if (session.status != StoredRideStatus.COMPLETED) return@launch
            val current = account ?: return@launch
            if (current.token.isBlank()) return@launch
            if (mutableState.value.courses.firstOrNull { it.id == eventId }?.completed == true) {
                app.workoutRepository.clearCalendarWorkout()
                return@launch
            }
            when (val result = client.markTrainingEventCompleted(
                current.serverUrl, current.token, eventId, current.allowLocalHttp
            )) {
                is CyclingClawResult.Success -> {
                    mutableState.update { state ->
                        state.copy(courses = state.courses.map {
                            if (it.id == eventId) it.copy(completed = true) else it
                        })
                    }
                    app.workoutRepository.clearCalendarWorkout()
                }
                is CyclingClawResult.Failure -> if (result.error == CyclingClawError.UNAUTHORIZED) {
                    expireSession(result.detail)
                } else {
                    mutableState.update {
                        it.copy(notice = CyclingClawNotice.Failure(result.error, result.detail))
                    }
                }
            }
        }
    }

    /** Explicitly copy CyclingClaw's FTP and body weight into RideLab's existing settings. */
    fun syncProfile() {
        val current = account ?: return
        if (current.token.isBlank() || mutableState.value.busy ||
            mutableState.value.profileSyncing) return
        mutableState.update { it.copy(profileSyncing = true) }
        viewModelScope.launch { syncProfileNow(current) }
    }

    private suspend fun syncProfileNow(current: CyclingClawAccount): Boolean {
        return when (val result = client.getProfile(
            current.serverUrl, current.token, current.allowLocalHttp
        )) {
            is CyclingClawResult.Success -> {
                val profile = result.value
                val ftp = profile.ftp?.takeIf { TrainingAnalytics.validFtp(it) }
                val weight = profile.weightKg?.takeIf { BodyWeight.valid(it) }
                val maxHeartRate = profile.maxHeartRate?.takeIf { it in 80..230 }
                var appliedFtp: Int? = null
                var appliedWeight: Double? = null
                var storageFailed = false
                if (ftp != null) {
                    if (runCatching { app.ftpSettings.save(ftp) }.isSuccess) appliedFtp = ftp
                    else storageFailed = true
                }
                if (weight != null) {
                    if (runCatching { app.weightSettings.save(weight) }.isSuccess) appliedWeight = weight
                    else storageFailed = true
                }
                if (maxHeartRate != null) {
                    if (runCatching { app.smartErgSettings.saveMaxHeartRate(maxHeartRate) }.isSuccess) Unit
                    else storageFailed = true
                }
                mutableState.update {
                    it.copy(
                        profileSyncing = false,
                        profileRevision = if (appliedFtp != null || appliedWeight != null) {
                            it.profileRevision + 1
                        } else it.profileRevision,
                        notice = if (storageFailed) {
                            CyclingClawNotice.Failure(CyclingClawError.STORAGE)
                        } else {
                            CyclingClawNotice.ProfileSynced(appliedFtp, appliedWeight)
                        }
                    )
                }
                true
            }
            is CyclingClawResult.Failure -> {
                if (result.error == CyclingClawError.UNAUTHORIZED) {
                    expireSession(result.detail)
                    false
                } else {
                    mutableState.update {
                        it.copy(
                            profileSyncing = false,
                            notice = CyclingClawNotice.Failure(result.error, result.detail)
                        )
                    }
                    true
                }
            }
        }
    }

    private fun loadCourses(extraNotice: CyclingClawNotice? = null, reportFailure: Boolean = true) {
        val current = account ?: return
        val currentState = mutableState.value
        if (current.token.isBlank() || currentState.busy || currentState.deletingCourseId != null ||
            currentState.startingCourseId != null) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val result = client.listCourses(current.serverUrl, current.token, current.allowLocalHttp)) {
                is CyclingClawResult.Success -> mutableState.update {
                    it.copy(
                        busy = false, courses = result.value, coursesLoaded = true,
                        courseStructures = emptyMap(), courseStructureLoading = emptySet(),
                        courseStructureRevision = it.courseStructureRevision + 1,
                        notice = extraNotice ?: it.notice
                    )
                }
                is CyclingClawResult.Failure -> {
                    if (result.error == CyclingClawError.UNAUTHORIZED) {
                        expireSession(result.detail)
                    } else {
                        mutableState.update {
                            it.copy(
                                busy = false,
                                notice = if (reportFailure)
                                    CyclingClawNotice.Failure(result.error, result.detail) else it.notice
                            )
                        }
                    }
                }
            }
        }
    }

    fun importCourse(course: CyclingClawCourse) {
        val current = account ?: return
        if (!course.importable || mutableState.value.importingCourseId != null) return
        mutableState.update { it.copy(importingCourseId = course.id, notice = null) }
        viewModelScope.launch {
            when (val result = client.downloadWorkout(
                current.serverUrl, current.token, course.id, current.allowLocalHttp
            )) {
                is CyclingClawResult.Success -> {
                    val imported = withContext(Dispatchers.IO) {
                        repository.importZwo(
                            ByteArrayInputStream(result.value), course.name + ".zwo",
                            source = WorkoutSource.CYCLINGCLAW
                        )
                    }
                    mutableState.update {
                        it.copy(
                            importingCourseId = null,
                            notice = when (imported) {
                                is WorkoutImportResult.Imported ->
                                    CyclingClawNotice.Imported(imported.definition.customName ?: course.name)
                                is WorkoutImportResult.ParseFailed ->
                                    CyclingClawNotice.ImportFailed(imported.error)
                                WorkoutImportResult.IoFailed ->
                                    CyclingClawNotice.ImportFailed(null)
                            }
                        )
                    }
                }
                is CyclingClawResult.Failure -> {
                    if (result.error == CyclingClawError.UNAUTHORIZED) {
                        expireSession(result.detail)
                    } else {
                        mutableState.update {
                            it.copy(
                                importingCourseId = null,
                                notice = CyclingClawNotice.Failure(result.error, result.detail)
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun expireSession(detail: String?) {
        val current = account ?: return
        val cleared = current.copy(token = "")
        account = cleared
        withContext(Dispatchers.IO) { runCatching { store.save(cleared) } }
        mutableState.update {
            it.copy(
                signedIn = false, busy = false, courses = emptyList(), coursesLoaded = false,
                importingCourseId = null, deletingCourseId = null, startingCourseId = null,
                calendarStartKey = null, courseStructures = emptyMap(), courseStructureLoading = emptySet(),
                courseStructureRevision = it.courseStructureRevision + 1,
                profileSyncing = false,
                notice = CyclingClawNotice.Failure(CyclingClawError.UNAUTHORIZED, detail)
            )
        }
    }

    fun dismissNotice() {
        mutableState.update { it.copy(notice = null) }
    }
}
