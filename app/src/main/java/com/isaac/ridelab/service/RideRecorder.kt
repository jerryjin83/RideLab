package com.isaac.ridelab.service

import com.isaac.ridelab.data.model.LiveRideData
import com.isaac.ridelab.data.model.RideSession as StoredSession
import com.isaac.ridelab.data.model.StoredRideStatus
import com.isaac.ridelab.data.repository.RideRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Service-owned serialized recorder; no UI or Bluetooth callbacks perform inserts.
 * Each insert is committed directly (no memory buffer). Cancellation cannot abandon
 * an in-flight commit whose result is needed by the finalizer.
 */
class RideRecorder(
    private val repository: RideRepository,
    /** Called after a sample is durably appended; the service uses it for diagnostics. */
    private val onSample: (sessionId: Long, epochMs: Long, elapsedMs: Long, data: LiveRideData) -> Unit = { _, _, _, _ -> },
) {
    private val mutex = Mutex()
    private data class Active(val id: Long, val epoch: Long, val monotonic: Long,
        var lastElapsed: Long = -1, var lastEpoch: Long = epoch, var lastTarget: Int? = null)
    private var active: Active? = null

    suspend fun start(metadata: StoredSession, monotonicMs: Long): Long = mutex.withLock {
        withContext(NonCancellable) {
            active?.id ?: run {
                repository.recoverInterrupted()
                val id = repository.start(metadata)
                active = Active(id, metadata.startTimeEpochMillis, monotonicMs)
                id
            }
        }
    }

    /**
     * Reattach to an ACTIVE session after process/service interruption. The
     * saved last elapsed value becomes the new base, so any outage gap is
     * excluded and the next sample continues from the old timer.
     */
    suspend fun resume(session: StoredSession, lastEpochMs: Long, monotonicMs: Long): Boolean = mutex.withLock {
        withContext(NonCancellable) {
            val current = active
            if (current != null) return@withContext current.id == session.id
            val elapsed = session.durationMillis.coerceAtLeast(0)
            active = Active(
                id = session.id,
                epoch = session.startTimeEpochMillis,
                monotonic = monotonicMs - elapsed,
                lastElapsed = elapsed,
                lastEpoch = lastEpochMs,
                lastTarget = session.lastTargetPowerWatts,
            )
            true
        }
    }

    suspend fun sample(data: LiveRideData, epochMs: Long, monotonicMs: Long): Boolean = mutex.withLock {
        withContext(NonCancellable) {
            val current = active ?: return@withContext false
            val elapsed = (monotonicMs - current.monotonic).coerceAtLeast(0)
            // 1–4 Hz recording needs sub-second timestamps. Reject only non-increasing
            // elapsed values; the recording loop owns the configured sampling cadence.
            if (current.lastElapsed >= 0 && elapsed <= current.lastElapsed) return@withContext false
            repository.append(data.sample(current.id, epochMs, elapsed))
            onSample(current.id, epochMs, elapsed, data)
            current.lastElapsed = elapsed; current.lastEpoch = epochMs
            current.lastTarget = data.targetPowerWatts ?: current.lastTarget
            true
        }
    }

    suspend fun complete(data: LiveRideData, epochMs: Long, monotonicMs: Long): Long? = mutex.withLock {
        withContext(NonCancellable) {
            val current = active ?: return@withContext null
            val duration = (monotonicMs - current.monotonic).coerceAtLeast(current.lastElapsed.coerceAtLeast(0))
            val finalSample = if (duration > current.lastElapsed) data.sample(current.id, epochMs, duration) else null
            try {
                repository.finish(current.id, finalSample, epochMs, duration, StoredRideStatus.COMPLETED,
                    data.targetPowerWatts ?: current.lastTarget)
                if (finalSample != null) onSample(current.id, epochMs, duration, data)
                current.id
            } catch (error: Exception) {
                // Never leave a failed completion looking successful. Recovery also covers disk failure.
                try { abortCurrent(current) } catch (abortError: Exception) { error.addSuppressed(abortError) }
                throw error
            } finally { active = null }
        }
    }

    /** Explicit null boundary prevents charts/rolling analytics from joining across a pause.
     * Paused time is excluded by the service's recording clock. A same-tick pause uses
     * a 1 ms boundary offset to preserve the unique sample timestamp without replacing raw data.
     */
    suspend fun pause(epochMs: Long, monotonicMs: Long): Unit = mutex.withLock {
        withContext(NonCancellable) {
            val current = active ?: return@withContext
            val elapsed = (monotonicMs - current.monotonic).coerceAtLeast(current.lastElapsed + 1)
            val boundary = LiveRideData(targetPowerWatts = current.lastTarget)
            repository.append(boundary.sample(current.id, epochMs, elapsed))
            onSample(current.id, epochMs, elapsed, boundary)
            current.lastElapsed = elapsed; current.lastEpoch = epochMs
        }
    }

    suspend fun abort(): Unit = mutex.withLock {
        withContext(NonCancellable) {
            val current = active ?: return@withContext
            try { abortCurrent(current) } finally { active = null }
        }
    }

    private suspend fun abortCurrent(current: Active) = repository.finish(current.id, null,
        current.lastEpoch, current.lastElapsed.coerceAtLeast(0), StoredRideStatus.ABORTED, current.lastTarget)
}
