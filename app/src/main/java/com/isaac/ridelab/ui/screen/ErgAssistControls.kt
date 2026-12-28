package com.isaac.ridelab.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import android.util.Log
import com.isaac.ridelab.R
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.analytics.ErgAssistPolicy
import com.isaac.ridelab.data.model.ErgAssistIssue
import com.isaac.ridelab.data.model.ErgAssistMode
import com.isaac.ridelab.data.model.ErgAssistPhase
import com.isaac.ridelab.data.model.ErgAssistState
import com.isaac.ridelab.data.model.SmartErgAction
import com.isaac.ridelab.data.model.SmartErgIntent
import com.isaac.ridelab.data.model.SmartErgIntentState
import com.isaac.ridelab.ui.theme.RideLabCard
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Presentation only. All timers, network calls and ERG control live in the service. */
@Composable
internal fun ErgAssistControls(
    state: ErgAssistState,
    trainer: com.isaac.ridelab.data.model.GattDeviceState,
    heartRate: com.isaac.ridelab.data.model.HeartRateState,
    ftpWatts: Int?,
    manualTargetWatts: Int,
    prestart: Boolean,
    onArmSmart: (SmartErgIntent, Int) -> Unit,
    onArmHeartRateLock: (Int, Int) -> Unit,
    onDisarm: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as RideLabApplication
    val scope = rememberCoroutineScope()
    var selectedIntent by rememberSaveable { mutableStateOf(SmartErgIntent.ENDURANCE) }
    var targetHrText by rememberSaveable { mutableStateOf("135") }
    var maxHeartRate by remember { mutableStateOf<Int?>(null) }
    var maxHeartRateLoaded by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(prestart) {
        signedIn = if (prestart) {
            runCatching { app.cyclingClawAccountStore.read().signedIn }.getOrDefault(false)
        } else true
    }

    LaunchedEffect(Unit) {
        app.smartErgSettings.lastIntent()?.let { selectedIntent = it }
        maxHeartRate = app.smartErgSettings.maxHeartRate()
        maxHeartRateLoaded = true
        app.smartErgSettings.lastTargetHeartRate()?.let { targetHrText = it.toString() }
            ?: maxHeartRate?.let { targetHrText = (it * 0.70).roundToInt().coerceIn(60, 220).toString() }
    }
    LaunchedEffect(state.mode, state.intent, state.targetHrBpm) {
        state.intent?.let { selectedIntent = it }
        state.targetHrBpm?.let { targetHrText = it.toString() }
    }

    val profile = trainer.capabilities.powerRange
    val trainerReady = trainer.connection.readyForRide() && trainer.control.canSend && profile != null
    val hrReady = heartRate.isActive && heartRate.heartRateBpm != null
    val targetHr = targetHrText.toIntOrNull()?.takeIf { it in 60..220 }
    val selectedBounds = if (ftpWatts != null && profile != null) {
        ErgAssistPolicy.smartBounds(selectedIntent, ftpWatts, profile)
    } else null
    val smartEligible = prestart && trainerReady && hrReady && ftpWatts != null && selectedBounds != null && signedIn == true
    val hrEligible = prestart && trainerReady && hrReady && targetHr != null
    val smartOn = state.mode == ErgAssistMode.SMART_ADJUST
    val heartOn = state.mode == ErgAssistMode.HEART_RATE_LOCK

    RideLabCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.erg_assist_title), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)

            if (prestart) {
                Text(stringResource(R.string.erg_assist_choose), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.erg_assist_smart_title),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.erg_assist_smart_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = smartOn,
                    enabled = smartOn || smartEligible,
                    onCheckedChange = { checked ->
                        Log.i("RideLabErgAssist", "Smart switch requested=$checked on=$smartOn phase=${state.phase} prestart=$prestart")
                        if (checked) {
                            selectedBounds?.let { onArmSmart(selectedIntent, it.start) }
                        } else if (smartOn) {
                            // Both paths end in the same service-level stop; disarm()
                            // is intentionally phase-agnostic while the ride is IDLE.
                            if (prestart) onDisarm() else onStop()
                        }
                    },
                )
            }

            if (smartOn || (prestart && !heartOn)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (row in SmartErgIntent.entries.chunked(2)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (intent in row) {
                                FilterChip(
                                    selected = selectedIntent == intent,
                                    enabled = (smartOn && state.phase == ErgAssistPhase.ARMED) || !smartOn,
                                    onClick = {
                                        selectedIntent = intent
                                        scope.launch { app.smartErgSettings.saveIntent(intent) }
                                        if (smartOn && state.phase == ErgAssistPhase.ARMED && ftpWatts != null && profile != null) {
                                            ErgAssistPolicy.smartBounds(intent, ftpWatts, profile)?.let {
                                                onArmSmart(intent, it.start)
                                            }
                                        }
                                    },
                                    label = { Text(intentLabel(intent)) },
                                )
                            }
                        }
                    }
                }
                if (selectedBounds != null) {
                    val start = if (smartOn) state.startingTargetW ?: selectedBounds.start else selectedBounds.start
                    Text(stringResource(R.string.erg_assist_start_target, start),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.erg_assist_allowed_range,
                        selectedBounds.low, selectedBounds.high),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (maxHeartRateLoaded && maxHeartRate == null) {
                        Text(stringResource(R.string.erg_assist_missing_max_hr),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (!smartEligible && !smartOn && signedIn != null) {
                    Text(assistPrerequisite(true, trainerReady, hrReady, ftpWatts != null, signedIn == true),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text(stringResource(R.string.erg_assist_data_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (smartOn) {
                SmartAssistStatus(state)
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.erg_assist_hr_lock_title),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.erg_assist_hr_lock_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = heartOn,
                    enabled = heartOn || hrEligible,
                    onCheckedChange = { checked ->
                        Log.i("RideLabErgAssist", "Heart-lock switch requested=$checked on=$heartOn phase=${state.phase}")
                        if (checked) {
                            targetHr?.let { onArmHeartRateLock(it, manualTargetWatts) }
                            targetHr?.let { scope.launch { app.smartErgSettings.saveTargetHeartRate(it) } }
                        } else if (heartOn) {
                            if (prestart) onDisarm() else onStop()
                        }
                    },
                )
            }

            if (heartOn || (prestart && !smartOn)) {
                OutlinedTextField(
                    value = targetHrText,
                    onValueChange = { value ->
                        if (value.length <= 3 && value.all { it in '0'..'9' }) targetHrText = value
                    },
                    enabled = prestart && !heartOn,
                    singleLine = true,
                    label = { Text(stringResource(R.string.erg_assist_heart_rate_target)) },
                    suffix = { Text("bpm") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!hrEligible && !heartOn) {
                    Text(assistPrerequisite(false, trainerReady, hrReady, true, true),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (heartOn) {
                    Text(stringResource(R.string.erg_assist_hr_lock_start_target,
                        state.startingTargetW ?: manualTargetWatts),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    HeartLockStatus(state)
                }
            }

            if (state.mode != ErgAssistMode.OFF && state.issue != null) {
                Text(issueText(state.issue), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            } else if (state.mode == ErgAssistMode.OFF && state.issue != null) {
                Text(issueText(state.issue), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            if (state.mode != ErgAssistMode.OFF && state.phase == ErgAssistPhase.PAUSED) {
                Text(stringResource(R.string.erg_assist_paused),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.mode != ErgAssistMode.OFF && prestart) {
                Text(stringResource(R.string.erg_assist_armed_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.mode != ErgAssistMode.OFF) {
                Text(stringResource(R.string.erg_assist_manual_disabled),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SmartAssistStatus(state: ErgAssistState) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when {
            state.waitingForAdvice -> Text(stringResource(R.string.erg_assist_waiting))
            state.phase == ErgAssistPhase.COLLECTING || state.phase == ErgAssistPhase.ACTIVE -> {
                state.secondsToNextEvaluation?.let {
                    Text(stringResource(R.string.erg_assist_next_eval, it))
                }
            }
            state.phase == ErgAssistPhase.SUSPENDED -> Unit
        }
        state.lastAction?.let { action ->
            val target = state.lastTargetW ?: state.currentTargetW ?: return@let
            if (action == SmartErgAction.HOLD) {
                Text(stringResource(R.string.erg_assist_last_decision_hold, target),
                    fontWeight = FontWeight.SemiBold)
            } else {
                Text(stringResource(R.string.erg_assist_last_decision, actionLabel(action), target),
                    fontWeight = FontWeight.SemiBold)
            }
        }
        state.lastIntentState?.let { Text(intentStateLabel(it)) }
        state.lastConfidence?.let {
            Text(stringResource(R.string.erg_assist_confidence, (it * 100).roundToInt()))
        }
        state.lastReason?.takeIf { it.isNotBlank() }?.let { Text(it) }
    }
}

@Composable
private fun HeartLockStatus(state: ErgAssistState) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        state.targetHrBpm?.let { Text(stringResource(R.string.erg_assist_hr_lock_target, it)) }
        if (state.phase == ErgAssistPhase.COLLECTING || state.phase == ErgAssistPhase.ACTIVE) {
            state.secondsToNextEvaluation?.let {
                Text(stringResource(R.string.erg_assist_next_eval, it))
            }
        }
        state.lastAction?.let { action ->
            val target = state.lastTargetW ?: state.currentTargetW ?: return@let
            Text(if (action == SmartErgAction.HOLD)
                stringResource(R.string.erg_assist_last_decision_hold, target)
            else stringResource(R.string.erg_assist_last_decision, actionLabel(action), target),
                fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun intentLabel(intent: SmartErgIntent): String = stringResource(when (intent) {
    SmartErgIntent.RECOVERY -> R.string.erg_assist_intent_recovery
    SmartErgIntent.ENDURANCE -> R.string.erg_assist_intent_endurance
    SmartErgIntent.TEMPO -> R.string.erg_assist_intent_tempo
    SmartErgIntent.THRESHOLD -> R.string.erg_assist_intent_threshold
})

@Composable
private fun actionLabel(action: SmartErgAction): String = stringResource(when (action) {
    SmartErgAction.RAISE -> R.string.erg_assist_action_raise
    SmartErgAction.LOWER -> R.string.erg_assist_action_lower
    SmartErgAction.HOLD -> R.string.erg_assist_action_hold
})

@Composable
private fun intentStateLabel(value: SmartErgIntentState): String = stringResource(when (value) {
    SmartErgIntentState.STEADY -> R.string.erg_assist_state_steady
    SmartErgIntentState.UNDER_TARGET -> R.string.erg_assist_state_under_target
    SmartErgIntentState.OVER_TARGET -> R.string.erg_assist_state_over_target
    SmartErgIntentState.FATIGUING -> R.string.erg_assist_state_fatiguing
    SmartErgIntentState.ERRATIC -> R.string.erg_assist_state_erratic
    SmartErgIntentState.INSUFFICIENT_DATA -> R.string.erg_assist_state_insufficient_data
})

@Composable
private fun assistPrerequisite(
    smart: Boolean, trainerReady: Boolean, hrReady: Boolean, ftpReady: Boolean, signedIn: Boolean,
): String {
    return when {
        smart && !signedIn -> stringResource(R.string.erg_assist_issue_login_required)
        !trainerReady -> stringResource(R.string.erg_assist_needs_trainer_erg)
        !hrReady -> stringResource(R.string.erg_assist_needs_heart_rate)
        smart && !ftpReady -> stringResource(R.string.erg_assist_needs_ftp)
        else -> stringResource(R.string.erg_assist_not_ready)
    }
}

@Composable
private fun issueText(issue: ErgAssistIssue): String = stringResource(when (issue) {
    ErgAssistIssue.LOGIN_REQUIRED -> R.string.erg_assist_issue_login_required
    ErgAssistIssue.FTP_REQUIRED -> R.string.erg_assist_issue_ftp_required
    ErgAssistIssue.HEART_RATE_REQUIRED -> R.string.erg_assist_issue_heart_rate_required
    ErgAssistIssue.CADENCE_UNAVAILABLE -> R.string.erg_assist_issue_cadence
    ErgAssistIssue.TRAINER_UNAVAILABLE -> R.string.erg_assist_issue_trainer
    ErgAssistIssue.TARGET_REJECTED -> R.string.erg_assist_issue_target_rejected
    ErgAssistIssue.INVALID_DATA -> R.string.erg_assist_issue_invalid_data
    ErgAssistIssue.SENSOR_LOST -> R.string.erg_assist_issue_sensor_lost
    ErgAssistIssue.NETWORK -> R.string.erg_assist_issue_network
    ErgAssistIssue.TIMEOUT -> R.string.erg_assist_issue_timeout
    ErgAssistIssue.AUTH_REQUIRED -> R.string.erg_assist_issue_auth_required
    ErgAssistIssue.RATE_LIMITED -> R.string.erg_assist_issue_rate_limited
    ErgAssistIssue.SERVER -> R.string.erg_assist_issue_server
    ErgAssistIssue.INVALID_ADVICE -> R.string.erg_assist_issue_invalid_advice
    ErgAssistIssue.FAILED_TOO_MANY -> R.string.erg_assist_issue_failed_too_many
    ErgAssistIssue.MANUAL_OVERRIDE -> R.string.erg_assist_issue_manual_override
    ErgAssistIssue.UNSUPPORTED -> R.string.erg_assist_issue_unsupported
    ErgAssistIssue.HIGH_HEART_RATE -> R.string.erg_assist_issue_high_heart_rate
})
