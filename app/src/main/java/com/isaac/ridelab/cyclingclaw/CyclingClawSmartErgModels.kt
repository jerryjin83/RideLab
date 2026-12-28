package com.isaac.ridelab.cyclingclaw

import com.isaac.ridelab.data.model.SmartErgAction
import com.isaac.ridelab.data.model.SmartErgIntent
import com.isaac.ridelab.data.model.SmartErgIntentState

/** One 5-second aggregate in the latest 60-second window; only numbers, no GPS. */
data class CyclingClawSmartErgBucket(
    val startSeconds: Int,
    val powerWatts: Double?,
    val cadenceRpm: Double?,
    val heartRateBpm: Double?,
)

data class CyclingClawSmartErgPrevious(
    val windowIndex: Int,
    val action: SmartErgAction,
    val targetWatts: Int,
    val avgPowerWatts: Double,
    val avgHeartRateBpm: Double,
)

/** Payload for the dedicated one-shot CyclingClaw endpoint. */
data class CyclingClawSmartErgRequest(
    val rideId: Long,
    val windowIndex: Int,
    val windowStartElapsedSeconds: Int,
    val intent: SmartErgIntent,
    val ftpWatts: Int,
    val maxHeartRateBpm: Int?,
    val currentTargetWatts: Int,
    val minTargetWatts: Int,
    val maxTargetWatts: Int,
    val maxStepWatts: Int,
    val trainerAvgWatts: Double,
    val trainerStdWatts: Double,
    val external1AvgWatts: Double?,
    val external2AvgWatts: Double?,
    val cadenceAvgRpm: Double,
    val cadenceMinRpm: Double,
    val cadenceZeroSeconds: Double,
    val heartRateAvgBpm: Double,
    val heartRateMaxBpm: Double,
    val heartRateStartBpm: Double,
    val heartRateEndBpm: Double,
    val buckets: List<CyclingClawSmartErgBucket>,
    val previous: List<CyclingClawSmartErgPrevious>,
)

data class CyclingClawSmartErgAdvice(
    val decisionId: String,
    val windowIndex: Int,
    val action: SmartErgAction,
    val targetWatts: Int,
    val intentState: SmartErgIntentState,
    val confidence: Double,
    val reason: String,
)
