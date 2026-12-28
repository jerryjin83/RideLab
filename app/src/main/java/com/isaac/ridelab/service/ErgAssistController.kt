package com.isaac.ridelab.service

import android.app.Application
import android.util.Log
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.analytics.ErgAssistPolicy
import com.isaac.ridelab.analytics.ErgWindowAggregator
import com.isaac.ridelab.analytics.ErgWindowSummary
import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.cyclingclaw.CyclingClawClient
import com.isaac.ridelab.cyclingclaw.CyclingClawError
import com.isaac.ridelab.cyclingclaw.CyclingClawResult
import com.isaac.ridelab.cyclingclaw.CyclingClawSmartErgBucket
import com.isaac.ridelab.cyclingclaw.CyclingClawSmartErgPrevious
import com.isaac.ridelab.cyclingclaw.CyclingClawSmartErgRequest
import com.isaac.ridelab.data.model.ErgAssistIssue
import com.isaac.ridelab.data.model.ErgAssistMode
import com.isaac.ridelab.data.model.ErgAssistPhase
import com.isaac.ridelab.data.model.ErgAssistState
import com.isaac.ridelab.data.model.SmartErgAction
import com.isaac.ridelab.data.model.SmartErgIntent
import com.isaac.ridelab.data.model.SmartErgIntentState
import com.isaac.ridelab.data.repository.ErgTargetSettings
import com.isaac.ridelab.data.repository.SmartErgSettings
import com.isaac.ridelab.locale.AppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Service-owned free-ride ERG assistance. It owns timers, network requests and
 * the final target validation; Compose and ViewModels only render its state.
 *
 * Modes are mutually exclusive. Smart adjustment calls CyclingClaw once per
 * minute; heart-rate lock is a purely local ~15 s feedback loop.
 */
class ErgAssistController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val sendTarget: (Int) -> Boolean,
) {
    private val app = application as RideLabApplication
    private val window = ErgWindowAggregator()
    private val smartSettings: SmartErgSettings = app.smartErgSettings
    private val ergTargetSettings = ErgTargetSettings(application)
    private val client = CyclingClawClient(readTimeoutMs = 15_000, totalTimeoutMs = 20_000)

    private val _state = MutableStateFlow(ErgAssistState())
    val state = _state.asStateFlow()

    private data class Pending(val mode: ErgAssistMode, val intent: SmartErgIntent?,
                               val targetHrBpm: Int?, val startTargetW: Int)
    private var pending: Pending? = null
    private var mode = ErgAssistMode.OFF
    private var intent: SmartErgIntent? = null
    private var targetHrBpm: Int? = null
    private var ftp: Int? = null
    private var maxHeartRate: Int? = null
    private var profile: TrainerErgProfile? = null
    private var trainerAddress: String? = null
    private var smartBounds: ErgAssistPolicy.SmartBounds? = null
    private var currentTarget = 0
    private var sessionId = 0L
    private var windowIndex = 0
    private var latestElapsedMs = 0L
    private var dueAtElapsedMs: Long? = null
    private var requestJob: Job? = null
    private var previous = ArrayDeque<CyclingClawSmartErgPrevious>()
    private var consecutiveFailures = 0
    private var hrMissingSince: Long? = null
    private var cooldownUntil: Long = 0L
    private var recentHeartLockChanges = ArrayDeque<Pair<Long, Int>>()
    private var lastCountdown: Int? = null

    fun canArm(): Boolean = mode == ErgAssistMode.OFF
    fun isPrestart(): Boolean = mode != ErgAssistMode.OFF && _state.value.phase == ErgAssistPhase.ARMED

    fun armSmart(intent: SmartErgIntent, startingTargetW: Int) {
        if (mode != ErgAssistMode.OFF) return
        mode = ErgAssistMode.SMART_ADJUST
        pending = Pending(ErgAssistMode.SMART_ADJUST, intent, null, startingTargetW)
        _state.value = ErgAssistState(
            mode = ErgAssistMode.SMART_ADJUST, phase = ErgAssistPhase.ARMED,
            intent = intent, startingTargetW = startingTargetW,
        )
    }

    fun armHeartRateLock(targetHrBpm: Int, startingTargetW: Int) {
        if (mode != ErgAssistMode.OFF) return
        mode = ErgAssistMode.HEART_RATE_LOCK
        val target = targetHrBpm.coerceIn(60, 220)
        pending = Pending(ErgAssistMode.HEART_RATE_LOCK, null, target, startingTargetW)
        _state.value = ErgAssistState(
            mode = ErgAssistMode.HEART_RATE_LOCK, phase = ErgAssistPhase.ARMED,
            targetHrBpm = target, startingTargetW = startingTargetW,
            currentTargetW = startingTargetW,
        )
    }

    /** Cancel an armed option before start. Never applies a target. */
    fun disarm() {
        if (mode == ErgAssistMode.OFF) return
        Log.i("RideLabErgAssist", "Disarm requested mode=$mode phase=${_state.value.phase}")
        // RideRecordingService only calls disarm when the ride is IDLE. Clear
        // unconditionally in that state: an old phase must never trap the
        // pre-start switch in the ON position.
        stop()
    }

    /** Stop while a ride is active (or on manual target override). */
    fun stop(issue: ErgAssistIssue? = null) {
        if (mode != ErgAssistMode.OFF) Log.i("RideLabErgAssist", "Stop assist mode=$mode phase=${_state.value.phase} issue=$issue")
        requestJob?.cancel()
        requestJob = null
        window.clear()
        pending = null
        mode = ErgAssistMode.OFF
        intent = null
        targetHrBpm = null
        ftp = null
        maxHeartRate = null
        profile = null
        trainerAddress = null
        smartBounds = null
        dueAtElapsedMs = null
        previous.clear()
        consecutiveFailures = 0
        hrMissingSince = null
        cooldownUntil = 0L
        recentHeartLockChanges.clear()
        lastCountdown = null
        _state.value = ErgAssistState(issue = issue)
    }

    /**
     * Called by RideRecordingService after a free ride becomes ACTIVE.
     * All configuration is fixed for this ride; process recovery never calls it.
     */
    suspend fun onRideStarted(sessionId: Long, elapsedMs: Long, trainer: com.isaac.ridelab.data.model.GattDeviceState) {
        val p = pending ?: return
        pending = null
        latestElapsedMs = elapsedMs
        val activeProfile = trainer.capabilities.powerRange
        if (!trainer.control.canSend || activeProfile == null) {
            failStart(ErgAssistIssue.TRAINER_UNAVAILABLE); return
        }
        profile = activeProfile
        trainerAddress = trainer.device?.address
        this.sessionId = sessionId

        when (p.mode) {
            ErgAssistMode.SMART_ADJUST -> {
                val selectedIntent = p.intent ?: return failStart(ErgAssistIssue.INVALID_DATA)
                val localFtp = app.ftpSettings.read()
                if (localFtp == null) return failStart(ErgAssistIssue.FTP_REQUIRED)
                val bounds = ErgAssistPolicy.smartBounds(selectedIntent, localFtp, activeProfile)
                    ?: return failStart(ErgAssistIssue.FTP_REQUIRED)
                val account = runCatching { app.cyclingClawAccountStore.read() }.getOrNull()
                if (account == null || !account.signedIn) return failStart(ErgAssistIssue.LOGIN_REQUIRED)
                if (!sendTarget(bounds.start)) return failStart(ErgAssistIssue.TARGET_REJECTED)

                mode = ErgAssistMode.SMART_ADJUST
                intent = selectedIntent
                ftp = localFtp
                maxHeartRate = smartSettings.maxHeartRate()
                smartBounds = bounds
                targetHrBpm = null
                currentTarget = bounds.start
                windowIndex = 0
                window.clear()
                previous.clear()
                consecutiveFailures = 0
                hrMissingSince = null
                cooldownUntil = 0L
                recentHeartLockChanges.clear()
                dueAtElapsedMs = elapsedMs + ErgAssistPolicy.SMART_WINDOW_SECONDS * 1000L
                lastCountdown = ErgAssistPolicy.SMART_WINDOW_SECONDS
                _state.value = ErgAssistState(
                    mode = ErgAssistMode.SMART_ADJUST, phase = ErgAssistPhase.COLLECTING,
                    intent = selectedIntent, startingTargetW = bounds.start,
                    currentTargetW = currentTarget, lastTargetW = currentTarget,
                    secondsToNextEvaluation = lastCountdown,
                )
                persistTarget(bounds.start)
            }
            ErgAssistMode.HEART_RATE_LOCK -> {
                val target = p.targetHrBpm ?: return failStart(ErgAssistIssue.INVALID_DATA)
                val localFtp = app.ftpSettings.read()
                val start = if (activeProfile.accepts(p.startTargetW)) p.startTargetW
                            else activeProfile.pending(p.startTargetW)
                if (!sendTarget(start)) return failStart(ErgAssistIssue.TARGET_REJECTED)

                mode = ErgAssistMode.HEART_RATE_LOCK
                intent = null
                ftp = localFtp
                maxHeartRate = smartSettings.maxHeartRate()
                smartBounds = null
                targetHrBpm = target
                currentTarget = start
                window.clear()
                previous.clear()
                consecutiveFailures = 0
                hrMissingSince = null
                cooldownUntil = 0L
                recentHeartLockChanges.clear()
                dueAtElapsedMs = elapsedMs + ErgAssistPolicy.HEART_LOCK_WINDOW_SECONDS * 1000L
                lastCountdown = ErgAssistPolicy.HEART_LOCK_WINDOW_SECONDS
                _state.value = ErgAssistState(
                    mode = ErgAssistMode.HEART_RATE_LOCK, phase = ErgAssistPhase.COLLECTING,
                    targetHrBpm = target, startingTargetW = start,
                    currentTargetW = currentTarget, lastTargetW = currentTarget,
                    secondsToNextEvaluation = lastCountdown,
                )
                persistTarget(start)
            }
            ErgAssistMode.OFF -> Unit
        }
    }

    private fun failStart(issue: ErgAssistIssue) {
        stop(issue)
    }

    fun onPause(elapsedMs: Long) {
        if (mode == ErgAssistMode.OFF) return
        requestJob?.cancel(); requestJob = null
        window.clear()
        dueAtElapsedMs = null
        hrMissingSince = null
        lastCountdown = null
        _state.update {
            it.copy(phase = ErgAssistPhase.PAUSED, waitingForAdvice = false,
                secondsToNextEvaluation = null)
        }
    }

    fun onResume(elapsedMs: Long) {
        if (mode == ErgAssistMode.OFF) return
        val currentPhase = _state.value.phase
        if (currentPhase != ErgAssistPhase.PAUSED) return
        window.clear()
        hrMissingSince = null
        cooldownUntil = 0L
        val windowSeconds = if (mode == ErgAssistMode.SMART_ADJUST)
            ErgAssistPolicy.SMART_WINDOW_SECONDS else ErgAssistPolicy.HEART_LOCK_WINDOW_SECONDS
        dueAtElapsedMs = elapsedMs + windowSeconds * 1000L
        lastCountdown = windowSeconds
        _state.update {
            it.copy(phase = ErgAssistPhase.COLLECTING, waitingForAdvice = false,
                secondsToNextEvaluation = windowSeconds, issue = null)
        }
    }

    /** Feed the same live snapshot that recording uses (1–4 Hz). */
    fun onSample(elapsedMs: Long, live: com.isaac.ridelab.data.model.LiveRideData) {
        latestElapsedMs = elapsedMs
        if (mode == ErgAssistMode.OFF) return
        val phase = _state.value.phase
        if (phase != ErgAssistPhase.COLLECTING && phase != ErgAssistPhase.ACTIVE) return
        window.add(elapsedMs, live)
        updateHrMissing(elapsedMs, live.heartRateBpm != null)
        if (_state.value.phase == ErgAssistPhase.SUSPENDED) return
        updateCountdown(elapsedMs)
        when (mode) {
            ErgAssistMode.SMART_ADJUST -> evaluateSmart(elapsedMs)
            ErgAssistMode.HEART_RATE_LOCK -> evaluateHeartLock(elapsedMs)
            ErgAssistMode.OFF -> Unit
        }
    }

    private fun updateCountdown(elapsedMs: Long) {
        val due = dueAtElapsedMs ?: return
        if (_state.value.waitingForAdvice) return
        val seconds = ceil((due - elapsedMs).coerceAtLeast(0L) / 1000.0).toInt()
        if (seconds != lastCountdown) {
            lastCountdown = seconds
            _state.update { it.copy(secondsToNextEvaluation = seconds) }
        }
    }

    private fun updateHrMissing(elapsedMs: Long, hasHr: Boolean) {
        if (hasHr) {
            hrMissingSince = null
            if (_state.value.issue == ErgAssistIssue.SENSOR_LOST) {
                _state.update { it.copy(issue = null) }
            }
            return
        }
        val since = hrMissingSince ?: elapsedMs.also { hrMissingSince = it }
        if (elapsedMs - since >= 30_000L && _state.value.phase != ErgAssistPhase.SUSPENDED) {
            suspendAssist(ErgAssistIssue.SENSOR_LOST)
        }
    }

    private fun suspendAssist(issue: ErgAssistIssue) {
        requestJob?.cancel(); requestJob = null
        dueAtElapsedMs = null
        lastCountdown = null
        window.clear()
        _state.update {
            it.copy(phase = ErgAssistPhase.SUSPENDED, waitingForAdvice = false,
                secondsToNextEvaluation = null, issue = issue)
        }
    }

    private fun evaluateSmart(elapsedMs: Long) {
        if (requestJob?.isActive == true) return
        val due = dueAtElapsedMs ?: return
        if (elapsedMs < due) return
        val summary = window.summarize(elapsedMs, ErgAssistPolicy.SMART_WINDOW_SECONDS)
        if (summary == null || !summary.smartWindowValid) {
            recordSmartFailure(ErgAssistIssue.INVALID_DATA)
            return
        }
        launchSmartAdvice(summary)
    }

    private fun launchSmartAdvice(summary: ErgWindowSummary) {
        val bounds = smartBounds ?: return
        val localFtp = ftp ?: return
        val selectedIntent = intent ?: return
        val activeProfile = profile ?: return
        val index = ++windowIndex
        dueAtElapsedMs = null
        _state.update { it.copy(waitingForAdvice = true, secondsToNextEvaluation = null, issue = null) }

        val request = CyclingClawSmartErgRequest(
            rideId = sessionId,
            windowIndex = index,
            windowStartElapsedSeconds = (summary.windowStartElapsedMs / 1000L).toInt(),
            intent = selectedIntent,
            ftpWatts = localFtp,
            maxHeartRateBpm = maxHeartRate,
            currentTargetWatts = currentTarget,
            minTargetWatts = bounds.low,
            maxTargetWatts = bounds.high,
            maxStepWatts = bounds.step,
            trainerAvgWatts = summary.trainerAvgWatts,
            trainerStdWatts = summary.trainerStdWatts,
            external1AvgWatts = summary.external1AvgWatts,
            external2AvgWatts = summary.external2AvgWatts,
            cadenceAvgRpm = summary.cadenceAvgRpm,
            cadenceMinRpm = summary.cadenceMinRpm,
            cadenceZeroSeconds = summary.cadenceZeroSeconds,
            heartRateAvgBpm = summary.heartRateAvgBpm,
            heartRateMaxBpm = summary.heartRateMaxBpm,
            heartRateStartBpm = summary.heartRateStartBpm,
            heartRateEndBpm = summary.heartRateEndBpm,
            buckets = summary.buckets.map {
                CyclingClawSmartErgBucket(it.startSeconds, it.powerWatts, it.cadenceRpm, it.heartRateBpm)
            },
            previous = previous.toList(),
        )

        requestJob = scope.launch {
            try {
                val account = runCatching { app.cyclingClawAccountStore.read() }.getOrNull()
                if (account == null || !account.signedIn) {
                    finishSmartFailure(ErgAssistIssue.LOGIN_REQUIRED, immediate = true)
                    return@launch
                }
                val result = client.suggestSmartErgAdjustment(
                    account.serverUrl, account.token, account.allowLocalHttp, request,
                    AppLocale.effectiveLanguage(application).tag,
                )
                if (result is CyclingClawResult.Failure) {
                    finishSmartFailure(mapError(result.error), immediate = result.error == CyclingClawError.UNAUTHORIZED)
                    return@launch
                }
                val advice = (result as CyclingClawResult.Success).value
                if (advice.windowIndex != index) {
                    finishSmartFailure(ErgAssistIssue.INVALID_ADVICE)
                    return@launch
                }
                if (maxHeartRate != null && summary.heartRateAvgBpm >= maxHeartRate!! * ErgAssistPolicy.MAX_HR_STOP_FRACTION) {
                    suspendAssist(ErgAssistIssue.HIGH_HEART_RATE)
                    return@launch
                }

                var target = currentTarget
                var action = SmartErgAction.HOLD
                if (advice.action != SmartErgAction.HOLD && advice.confidence >= 0.55 &&
                    advice.intentState != SmartErgIntentState.INSUFFICIENT_DATA) {
                    val checked = ErgAssistPolicy.checkedSmartTarget(currentTarget, advice.targetWatts, bounds, activeProfile)
                    if (checked == null) {
                        finishSmartFailure(ErgAssistIssue.INVALID_ADVICE)
                        return@launch
                    }
                    if (checked == currentTarget) {
                        action = SmartErgAction.HOLD
                    } else if (maxHeartRate != null && checked > currentTarget &&
                        summary.heartRateAvgBpm >= maxHeartRate!! * ErgAssistPolicy.MAX_HR_UPWARD_GUARD_FRACTION) {
                        action = SmartErgAction.HOLD
                    } else if (!sendTarget(checked)) {
                        finishSmartFailure(ErgAssistIssue.TARGET_REJECTED)
                        return@launch
                    } else {
                        target = checked
                        action = if (checked > currentTarget) SmartErgAction.RAISE else SmartErgAction.LOWER
                    }
                }

                currentTarget = target
                consecutiveFailures = 0
                window.clear()
                previous.addLast(CyclingClawSmartErgPrevious(index, action, target,
                    summary.trainerAvgWatts, summary.heartRateAvgBpm))
                while (previous.size > 3) previous.removeFirst()
                dueAtElapsedMs = latestElapsedMs + ErgAssistPolicy.SMART_WINDOW_SECONDS * 1000L
                lastCountdown = ErgAssistPolicy.SMART_WINDOW_SECONDS
                _state.update {
                    it.copy(
                        phase = ErgAssistPhase.ACTIVE,
                        currentTargetW = target, lastAction = action, lastTargetW = target,
                        lastIntentState = advice.intentState, lastConfidence = advice.confidence,
                        lastReason = advice.reason, consecutiveFailures = 0, issue = null,
                        waitingForAdvice = false,
                        secondsToNextEvaluation = ErgAssistPolicy.SMART_WINDOW_SECONDS,
                    )
                }
                if (target != request.currentTargetWatts) persistTarget(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("RideLabErgAssist", "Smart ERG advice failed", error)
                finishSmartFailure(ErgAssistIssue.SERVER)
            }
        }
    }

    private fun recordSmartFailure(issue: ErgAssistIssue) {
        consecutiveFailures++
        window.clear()
        if (consecutiveFailures >= 3) {
            dueAtElapsedMs = null
            lastCountdown = null
            _state.update {
                it.copy(phase = ErgAssistPhase.SUSPENDED, waitingForAdvice = false,
                    secondsToNextEvaluation = null, consecutiveFailures = consecutiveFailures,
                    issue = ErgAssistIssue.FAILED_TOO_MANY, lastReason = null)
            }
            return
        }
        dueAtElapsedMs = latestElapsedMs + ErgAssistPolicy.SMART_WINDOW_SECONDS * 1000L
        lastCountdown = ErgAssistPolicy.SMART_WINDOW_SECONDS
        _state.update {
            it.copy(phase = ErgAssistPhase.ACTIVE, waitingForAdvice = false,
                consecutiveFailures = consecutiveFailures, issue = issue,
                secondsToNextEvaluation = lastCountdown, lastReason = null)
        }
    }

    /** Called after an in-flight network outcome, never after cancellation. */
    private fun finishSmartFailure(issue: ErgAssistIssue, immediate: Boolean = false) {
        if (mode != ErgAssistMode.SMART_ADJUST) return
        _state.update { it.copy(waitingForAdvice = false) }
        if (immediate) {
            consecutiveFailures = 3
            dueAtElapsedMs = null
            lastCountdown = null
            _state.update {
                it.copy(phase = ErgAssistPhase.SUSPENDED, secondsToNextEvaluation = null,
                    consecutiveFailures = 3, issue = issue, lastReason = null)
            }
            return
        }
        recordSmartFailure(issue)
    }

    private fun mapError(error: CyclingClawError): ErgAssistIssue = when (error) {
        CyclingClawError.UNAUTHORIZED, CyclingClawError.FORBIDDEN -> ErgAssistIssue.AUTH_REQUIRED
        CyclingClawError.RATE_LIMITED -> ErgAssistIssue.RATE_LIMITED
        CyclingClawError.TIMEOUT -> ErgAssistIssue.TIMEOUT
        CyclingClawError.NETWORK, CyclingClawError.SERVER -> ErgAssistIssue.NETWORK
        CyclingClawError.RESPONSE, CyclingClawError.REJECTED, CyclingClawError.TOO_LARGE -> ErgAssistIssue.INVALID_ADVICE
        else -> ErgAssistIssue.SERVER
    }

    private fun evaluateHeartLock(elapsedMs: Long) {
        val due = dueAtElapsedMs ?: return
        if (elapsedMs < due) return
        val goalHr = targetHrBpm ?: return
        val activeProfile = profile ?: return
        if (elapsedMs < cooldownUntil) {
            dueAtElapsedMs = cooldownUntil
            return
        }
        val summary = window.summarize(elapsedMs, ErgAssistPolicy.HEART_LOCK_WINDOW_SECONDS)
        if (summary == null || !summary.heartLockWindowValid) {
            dueAtElapsedMs = elapsedMs + 5_000L
            _state.update { it.copy(phase = ErgAssistPhase.ACTIVE, issue = ErgAssistIssue.INVALID_DATA) }
            return
        }
        val bounds = ErgAssistPolicy.heartLockBounds(currentTarget, ftp, activeProfile)
        val step = ErgAssistPolicy.heartLockStep(ftp, activeProfile)
        var next = ErgAssistPolicy.heartLockNextTarget(
            summary.heartRateAvgBpm, goalHr, currentTarget, bounds, step, activeProfile
        )
        if (next != currentTarget) {
            val delta = abs(next - currentTarget)
            while (recentHeartLockChanges.isNotEmpty() && elapsedMs - recentHeartLockChanges.first().first >= 60_000L) {
                recentHeartLockChanges.removeFirst()
            }
            if (recentHeartLockChanges.sumOf { it.second } + delta > ErgAssistPolicy.HEART_LOCK_STEP_CAP_W) {
                next = currentTarget
            }
        }
        if (next == currentTarget) {
            window.clear()
            dueAtElapsedMs = elapsedMs + ErgAssistPolicy.HEART_LOCK_WINDOW_SECONDS * 1000L
            lastCountdown = ErgAssistPolicy.HEART_LOCK_WINDOW_SECONDS
            _state.update {
                it.copy(phase = ErgAssistPhase.ACTIVE, lastAction = SmartErgAction.HOLD,
                    lastTargetW = currentTarget, lastReason = null, issue = null,
                    secondsToNextEvaluation = lastCountdown)
            }
            return
        }
        if (!sendTarget(next)) {
            suspendAssist(ErgAssistIssue.TARGET_REJECTED)
            return
        }
        val delta = abs(next - currentTarget)
        val action = if (next > currentTarget) SmartErgAction.RAISE else SmartErgAction.LOWER
        currentTarget = next
        recentHeartLockChanges.addLast(elapsedMs to delta)
        cooldownUntil = elapsedMs + ErgAssistPolicy.HEART_LOCK_COOLDOWN_MS
        window.clear()
        dueAtElapsedMs = cooldownUntil
        lastCountdown = (ErgAssistPolicy.HEART_LOCK_COOLDOWN_MS / 1000L).toInt()
        _state.update {
            it.copy(phase = ErgAssistPhase.ACTIVE, currentTargetW = currentTarget,
                lastAction = action, lastTargetW = currentTarget, lastReason = null,
                issue = null, secondsToNextEvaluation = lastCountdown)
        }
        persistTarget(next)
    }

    /** Persist the actual applied target; this is storage, not another control owner. */
    private fun persistTarget(watts: Int) {
        val address = trainerAddress ?: return
        val activeProfile = profile ?: return
        if (!activeProfile.accepts(watts)) return
        scope.launch {
            runCatching { ergTargetSettings.save(address, watts, activeProfile) }
                .onFailure { Log.w("RideLabErgAssist", "Could not save applied ERG target", it) }
        }
    }
}
