package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.data.repository.BuiltInSimulatedRoutes
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.cyclingclaw.CyclingClawClient
import com.isaac.ridelab.cyclingclaw.CyclingClawError
import com.isaac.ridelab.cyclingclaw.CyclingClawResult
import com.isaac.ridelab.cyclingclaw.CyclingClawStravaUploadStatus
import com.isaac.ridelab.data.model.RideHistoryEntry
import com.isaac.ridelab.data.model.StoredRideStatus
import com.isaac.ridelab.export.RideTcxExporter
import com.isaac.ridelab.ui.chart.RideCharts
import com.isaac.ridelab.ui.chart.buildRideCharts
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class CsvExportState { IDLE, WRITING, SUCCESS, FAILED }
enum class BackupPhase { IDLE, BUSY, EXPORTED, RESTORED, FAILED }
data class BackupState(val phase: BackupPhase = BackupPhase.IDLE, val added: Int = 0, val skipped: Int = 0)

data class HistoryState(val loading: Boolean = true, val failed: Boolean = false,
    val rides: List<RideHistoryEntry> = emptyList(),
    /** Fallback names for older rides that only persisted the simulated-route id. */
    val simulatedRouteNames: Map<String, String> = emptyMap())

data class ChartState(val sessionId: Long? = null, val data: RideCharts? = null, val failed: Boolean = false, val analytics: com.isaac.ridelab.analytics.TrainingMetrics? = null, val powerAnalysis: com.isaac.ridelab.analytics.PowerAnalysis? = null,
    val insights: com.isaac.ridelab.analytics.RideInsights? = null,
    /** Full roadbook used to draw the already-ridden portion in history detail. */
    val simulatedRoute: com.isaac.ridelab.data.model.SimulatedRoute? = null,
    val powerMeterComparison: com.isaac.ridelab.analytics.PowerMeterComparison? = null)

sealed interface StravaUploadNotice {
    data object Completed : StravaUploadNotice
    data object Processing : StravaUploadNotice
    data object LoginRequired : StravaUploadNotice
    data class Failed(val detail: String?) : StravaUploadNotice
}

data class StravaUploadState(
    val uploadingRideId: Long? = null,
    val notice: StravaUploadNotice? = null
)

sealed interface IntervalsUploadNotice {
    data object Completed : IntervalsUploadNotice
    data object Duplicate : IntervalsUploadNotice
    data object LoginRequired : IntervalsUploadNotice
    data class Failed(val detail: String?) : IntervalsUploadNotice
}

data class IntervalsUploadState(
    val uploadingRideId: Long? = null,
    val notice: IntervalsUploadNotice? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as RideLabApplication).rideRepository
    private val cyclingClawAccountStore = (application as RideLabApplication).cyclingClawAccountStore
    private val simulatedRouteStore = (application as RideLabApplication).simulatedRouteStore
    private val cyclingClawClient = CyclingClawClient()

    /** Load names only for legacy simulated rides without the name snapshot. */
    private suspend fun resolveSimulatedRouteNames(rides: List<RideHistoryEntry>): Map<String, String> {
        val missingIds = rides.mapNotNull { entry ->
            entry.session.takeIf {
                it.simulatedRouteId != null && it.simulatedRouteName.isNullOrBlank()
            }?.simulatedRouteId?.takeIf { it.isNotBlank() }
        }.toSet()
        if (missingIds.isEmpty()) return emptyMap()

        val names = mutableMapOf<String, String>()
        try {
            BuiltInSimulatedRoutes.load(getApplication()).forEach { route ->
                if (route.summary.id in missingIds) names[route.summary.id] = route.summary.name
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("RideLabHistory", "Could not load built-in simulated route names", error)
        }
        try {
            simulatedRouteStore.list().forEach { route ->
                if (route.id in missingIds) names[route.id] = route.name
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("RideLabHistory", "Could not load imported simulated route names", error)
        }
        return names
    }

    private val _stravaUpload = MutableStateFlow(StravaUploadState())
    val stravaUpload = _stravaUpload.asStateFlow()
    private val _intervalsUpload = MutableStateFlow(IntervalsUploadState())
    val intervalsUpload = _intervalsUpload.asStateFlow()

    fun dismissIntervalsUploadNotice() {
        _intervalsUpload.update { it.copy(notice = null) }
    }

    fun dismissStravaUploadNotice() {
        _stravaUpload.update { it.copy(notice = null) }
    }

    private data class UploadTcx(val bytes: ByteArray, val matchedRouteName: String?)

    /** Simulated-route uploads merge recorded metrics with the roadbook's GPS/elevation track. */
    private suspend fun buildUploadTcx(
        session: com.isaac.ridelab.data.model.RideSession,
        samples: List<com.isaac.ridelab.data.model.RideSample>
    ): UploadTcx {
        val route = session.simulatedRouteId?.let { routeId ->
            try { BuiltInSimulatedRoutes.loadById(getApplication(), routeId) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabUpload", "Could not load to merge simulated route $routeId", error); null
            }
        }
        // Session snapshots cover new rides; fallback resolves legacy rows that
        // only persisted simulatedRouteId, so their upload title still carries
        // the matched roadbook name whenever the roadbook is still available.
        val matchedRouteName = simulatedRouteNameForUpload(session, route)
        val bytes = withContext(Dispatchers.Default) {
            RideTcxExporter.export(session, samples, route).toByteArray(Charsets.UTF_8)
        }
        return UploadTcx(bytes, matchedRouteName)
    }

    /** Explicit user action: build TCX locally and send it to Strava via the logged-in CyclingClaw server. */
    fun uploadStrava(rideId: Long, virtualRide: Boolean = true) {
        if (_stravaUpload.value.uploadingRideId != null) return
        _stravaUpload.value = StravaUploadState(uploadingRideId = rideId)
        viewModelScope.launch {
            var notice: StravaUploadNotice? = null
            try {
                val account = withContext(Dispatchers.IO) { cyclingClawAccountStore.read() }
                if (!account.signedIn) {
                    notice = StravaUploadNotice.LoginRequired
                } else {
                    val session = repository.analyticsSession(rideId)
                    val samples = session?.let { repository.historySamples(rideId) } ?: emptyList()
                    if (session == null || session.status != StoredRideStatus.COMPLETED || samples.isEmpty()) {
                        notice = StravaUploadNotice.Failed(null)
                    } else {
                        val upload = buildUploadTcx(session, samples)
                        when (val result = cyclingClawClient.uploadStravaRide(
                            account.serverUrl, account.token, account.allowLocalHttp,
                            upload.bytes,
                            RideTcxExporter.filename(session.startTimeEpochMillis),
                            RideTcxExporter.rideName(session.startTimeEpochMillis, upload.matchedRouteName),
                            "ridelab-${session.id}-${session.startTimeEpochMillis}",
                            virtualRide = virtualRide,
                            description = session.workoutDescription.orEmpty(),
                        )) {
                            is CyclingClawResult.Success -> {
                                notice = if (result.value.status == CyclingClawStravaUploadStatus.COMPLETED) {
                                    StravaUploadNotice.Completed
                                } else {
                                    StravaUploadNotice.Processing
                                }
                            }
                            is CyclingClawResult.Failure -> {
                                notice = if (result.error == CyclingClawError.UNAUTHORIZED) {
                                    StravaUploadNotice.LoginRequired
                                } else {
                                    StravaUploadNotice.Failed(result.detail)
                                }
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("RideLabStrava", "Strava upload failed sessionId=$rideId", error)
                notice = StravaUploadNotice.Failed(null)
            } finally {
                _stravaUpload.value = StravaUploadState(uploadingRideId = null, notice = notice)
            }
        }
    }
    /** Explicit user action: build TCX locally and upload it to intervals.icu via CyclingClaw. */
    fun uploadIntervals(rideId: Long) {
        if (_intervalsUpload.value.uploadingRideId != null) return
        _intervalsUpload.value = IntervalsUploadState(uploadingRideId = rideId)
        viewModelScope.launch {
            var notice: IntervalsUploadNotice? = null
            try {
                val account = withContext(Dispatchers.IO) { cyclingClawAccountStore.read() }
                if (!account.signedIn) {
                    notice = IntervalsUploadNotice.LoginRequired
                } else {
                    val session = repository.analyticsSession(rideId)
                    val samples = session?.let { repository.historySamples(rideId) } ?: emptyList()
                    if (session == null || session.status != StoredRideStatus.COMPLETED || samples.isEmpty()) {
                        notice = IntervalsUploadNotice.Failed(null)
                    } else {
                        val upload = buildUploadTcx(session, samples)
                        when (val result = cyclingClawClient.uploadIntervalsRide(
                            account.serverUrl, account.token, account.allowLocalHttp,
                            upload.bytes,
                            RideTcxExporter.filename(session.startTimeEpochMillis),
                            RideTcxExporter.rideName(session.startTimeEpochMillis, upload.matchedRouteName),
                            "ridelab-${session.id}-${session.startTimeEpochMillis}"
                        )) {
                            is CyclingClawResult.Success -> {
                                notice = if (result.value.created) {
                                    IntervalsUploadNotice.Completed
                                } else {
                                    IntervalsUploadNotice.Duplicate
                                }
                            }
                            is CyclingClawResult.Failure -> {
                                notice = if (result.error == CyclingClawError.UNAUTHORIZED) {
                                    IntervalsUploadNotice.LoginRequired
                                } else {
                                    IntervalsUploadNotice.Failed(result.detail)
                                }
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("RideLabIntervals", "intervals.icu upload failed sessionId=$rideId", error)
                notice = IntervalsUploadNotice.Failed(null)
            } finally {
                _intervalsUpload.value = IntervalsUploadState(uploadingRideId = null, notice = notice)
            }
        }
    }

    private val _backup = MutableStateFlow(BackupState())
    val backup = _backup.asStateFlow()
    fun exportAllCsv(uri: android.net.Uri, labels: com.isaac.ridelab.export.CsvArchiveLabels) {
        if (_backup.value.phase == BackupPhase.BUSY) return
        _backup.value = BackupState(BackupPhase.BUSY)
        viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val rides = repository.backupHistory()
                    val context = currentCoroutineContext()
                    requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use {
                        com.isaac.ridelab.export.RideCsvArchive.write(rides, it, labels) { context.ensureActive() }
                    }
                    rides.size
                }
                _backup.value = BackupState(BackupPhase.EXPORTED, count)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { backupFailed(error) }
        }
    }
    fun backupFailed(error: Exception) {
        Log.e("RideLabBackup", "Document operation failed", error)
        _backup.value = BackupState(BackupPhase.FAILED)
    }
    fun backupHistory(uri: android.net.Uri, restore: Boolean) {
        if (_backup.value.phase == BackupPhase.BUSY) return
        _backup.value = BackupState(BackupPhase.BUSY)
        viewModelScope.launch {
            try {
                _backup.value = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    if (restore) {
                        val rides = requireNotNull(resolver.openInputStream(uri)).use {
                            com.isaac.ridelab.export.RideBackup.read(it)
                        }
                        val result = repository.restoreHistory(rides)
                        BackupState(BackupPhase.RESTORED, result.added, result.skipped)
                    } else {
                        val rides = repository.backupHistory()
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use {
                            com.isaac.ridelab.export.RideBackup.write(rides, it)
                        }
                        BackupState(BackupPhase.EXPORTED, rides.size)
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { backupFailed(error) }
        }
    }
    private val _charts = MutableStateFlow(ChartState())
    val charts = _charts.asStateFlow()
    private var chartJob: Job? = null

    fun loadCharts(id: Long?) {
        chartJob?.cancel()
        _charts.value = ChartState(sessionId = id)
        if (id == null) return
        chartJob = viewModelScope.launch {
            try {
                val samples = repository.historySamples(id)
                val data = withContext(Dispatchers.Default) { buildRideCharts(samples) }
                val session = repository.analyticsSession(id) ?: error("Missing ride $id")
                val simulatedRoute = session.simulatedRouteId?.let { routeId ->
                    try { BuiltInSimulatedRoutes.loadById(getApplication(), routeId) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Log.e("RideLabHistory", "Could not load simulated route $routeId", error); null }
                }
                val np = withContext(Dispatchers.Default) {
                    com.isaac.ridelab.analytics.TrainingAnalytics.normalizedPower(samples, session.durationMillis)
                }
                val metrics = com.isaac.ridelab.analytics.TrainingAnalytics.calculate(np, session.analyticsFtpWatts, session.durationMillis)
                val insights = withContext(Dispatchers.Default) {
                    com.isaac.ridelab.analytics.RideInsightsCalculator.calculate(
                        samples, session, simulatedRoute?.let { route -> route::gradePctAt }
                    )
                }
                val powerMeterComparison = withContext(Dispatchers.Default) {
                    com.isaac.ridelab.analytics.PowerMeterComparisonCalculator.calculate(samples)
                }
                _charts.value = ChartState(id, data, analytics = metrics, powerAnalysis = repository.powerAnalysis(session, samples), insights = insights, simulatedRoute = simulatedRoute, powerMeterComparison = powerMeterComparison)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabHistory", "Chart samples failed sessionId=$id", error)
                _charts.value = ChartState(id, failed = true)
            }
        }
    }

    private val _deleting = MutableStateFlow(false)
    val deleting = _deleting.asStateFlow()
    fun deleteRide(id: Long, result: (Boolean) -> Unit) {
        if (_deleting.value) return
        _deleting.value = true
        viewModelScope.launch {
            try {
                val deleted = repository.deleteHistory(id)
                if (deleted && _charts.value.sessionId == id) loadCharts(null)
                result(deleted)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabHistory", "Delete failed sessionId=$id", error)
                result(false)
            } finally { _deleting.value = false }
        }
    }

    private val _csvExport = MutableStateFlow(CsvExportState.IDLE)
    val csvExport = _csvExport.asStateFlow()
    fun acknowledgeExport() { if (_csvExport.value != CsvExportState.WRITING) _csvExport.value = CsvExportState.IDLE }
    fun exportFailed(error: Exception) {
        Log.e("RideLabHistory", "CSV document picker failed", error)
        _csvExport.value = CsvExportState.FAILED
    }
    fun exportCsv(id: Long, uri: android.net.Uri, headers: List<String>) {
        if (_csvExport.value == CsvExportState.WRITING) return
        _csvExport.value = CsvExportState.WRITING
        viewModelScope.launch {
            try {
                com.isaac.ridelab.export.RideCsvDocumentWriter(getApplication<Application>().contentResolver, repository)
                    .write(id, uri, headers)
                _csvExport.value = CsvExportState.SUCCESS
                Log.i("RideLabHistory", "CSV exported sessionId=$id")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabHistory", "CSV export failed sessionId=$id", error)
                _csvExport.value = CsvExportState.FAILED
            }
        }
    }

    private val refresh = MutableStateFlow(0)
    val state = refresh.flatMapLatest {
        (application as RideLabApplication).rideRepository.observeHistory()
            .map { rides ->
                HistoryState(
                    loading = false,
                    rides = rides,
                    simulatedRouteNames = resolveSimulatedRouteNames(rides),
                )
            }
            .onStart { emit(HistoryState()) }
            .catch { Log.e("RideLabHistory", "History query failed", it)
                emit(HistoryState(loading = false, failed = true)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryState())

    fun retry() { refresh.value += 1 }
}
