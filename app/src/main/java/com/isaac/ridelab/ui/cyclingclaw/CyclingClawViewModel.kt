package com.isaac.ridelab.ui.cyclingclaw

import android.app.Application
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
import com.isaac.ridelab.cyclingclaw.CyclingClawResult
import com.isaac.ridelab.data.repository.WorkoutImportResult
import com.isaac.ridelab.workout.WorkoutSource
import com.isaac.ridelab.workout.ZwoParseError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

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
                            courses = emptyList(), profileSyncing = true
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
            mutableState.value.profileSyncing) return
        val cleared = current.copy(token = "")
        account = cleared
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { store.save(cleared) } }
            mutableState.update {
                it.copy(
                    signedIn = false, courses = emptyList(), coursesLoaded = false,
                    profileSyncing = false, notice = null
                )
            }
        }
    }

    fun refreshCourses() {
        loadCourses()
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

    private fun loadCourses(extraNotice: CyclingClawNotice? = null) {
        val current = account ?: return
        if (current.token.isBlank() || mutableState.value.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val result = client.listCourses(current.serverUrl, current.token, current.allowLocalHttp)) {
                is CyclingClawResult.Success -> mutableState.update {
                    it.copy(
                        busy = false, courses = result.value, coursesLoaded = true,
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
                                notice = CyclingClawNotice.Failure(result.error, result.detail)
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
                importingCourseId = null, profileSyncing = false,
                notice = CyclingClawNotice.Failure(CyclingClawError.UNAUTHORIZED, detail)
            )
        }
    }

    fun dismissNotice() {
        mutableState.update { it.copy(notice = null) }
    }
}
