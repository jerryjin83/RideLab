package com.isaac.ridelab.ui.route

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.analytics.CdaPreset
import com.isaac.ridelab.analytics.VirtualDistanceCalculator
import com.isaac.ridelab.cyclingclaw.CyclingClawAccount
import com.isaac.ridelab.cyclingclaw.CyclingClawClient
import com.isaac.ridelab.cyclingclaw.CyclingClawError
import com.isaac.ridelab.cyclingclaw.CyclingClawResult
import com.isaac.ridelab.cyclingclaw.CyclingClawStreetViewResult
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePosition
import com.isaac.ridelab.data.repository.BuiltInSimulatedRoutes
import com.isaac.ridelab.data.repository.StreetViewCacheStore
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import com.isaac.ridelab.data.model.StravaRouteSegment
import com.isaac.ridelab.data.model.StravaRouteSegments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

data class SimulatedRouteFailure(val error: CyclingClawError, val detail: String?)

data class SimulatedRouteUiState(
    val initialized: Boolean = false,
    val signedIn: Boolean = false,
    val refreshing: Boolean = false,
    val remoteRoutes: List<SimulatedRouteSummary> = emptyList(),
    val importedRoutes: List<SimulatedRouteSummary> = emptyList(),
    val builtInRoutes: List<SimulatedRouteSummary> = emptyList(),
    val importingId: String? = null,
    val deletingId: String? = null,
    val preview: SimulatedRoute? = null,
    val previewLoadingId: String? = null,
    val activeRoute: SimulatedRoute? = null,
    /** Strava segments matched to the preview/active roadbook, ordered by route start. */
    val stravaSegments: List<StravaRouteSegment> = emptyList(),
    val stravaSegmentsLoading: Boolean = false,
    val stravaSegmentsError: SimulatedRouteFailure? = null,
    val error: SimulatedRouteFailure? = null,
    val importedRouteNotice: String? = null,
    val simulationBikeWeightKg: Double = VirtualDistanceCalculator.BIKE_MASS_KG,
    val simulationTirePressurePsi: Double = VirtualDistanceCalculator.DEFAULT_TIRE_PRESSURE_PSI,
    val simulationCdaM2: Double = VirtualDistanceCalculator.CDA_M2,
    val simulationCdaPreset: CdaPreset = CdaPreset.DEFAULT,
    val streetViewEnabled: Boolean = false,
    val streetView: StreetViewUiState = StreetViewUiState()
)

/** Explicit route-library user actions; no background polling or automatic uploads. */
class SimulatedRouteViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RideLabApplication
    private val store = app.simulatedRouteStore
    private val accountStore = app.cyclingClawAccountStore
    private val client = CyclingClawClient()
    private val tileClient = CyclingClawClient(connectTimeoutMs = 5_000, readTimeoutMs = 12_000, totalTimeoutMs = 20_000)
    private val streetViewClient = CyclingClawClient(connectTimeoutMs = 5_000, readTimeoutMs = 15_000, totalTimeoutMs = 20_000)
    private val streetViewCache = StreetViewCacheStore(application)
    private var streetViewJob: Job? = null
    private var streetViewGeneration = 0
    private var segmentJob: Job? = null
    private var segmentGeneration = 0
    private var segmentRequestRouteId: String? = null
    private val segmentCache = mutableMapOf<String, List<StravaRouteSegment>>()
    private val streetViewGate = StreetViewRequestGate()

    private val mutable = MutableStateFlow(SimulatedRouteUiState())
    val state = mutable.asStateFlow()

    private var builtInRouteDetails: List<SimulatedRoute> = emptyList()
    @Volatile private var account: CyclingClawAccount? = null
    @Volatile private var directOsmFallback = false
    private data class TileKey(val z: Int, val x: Int, val y: Int)
    private val tileCache = object : LinkedHashMap<TileKey, ByteArray>(64, 0.75f, true) {}

    init {
        viewModelScope.launch {
            val setup = app.simulationSetupSettings.read()
            val cdaPreset = app.simulationSetupSettings.readCdaPreset()
            val streetViewEnabled = app.simulationSetupSettings.isStreetViewEnabled()
            mutable.update { it.copy(streetViewEnabled = streetViewEnabled,
                streetView = if (streetViewEnabled) StreetViewUiState(StreetViewStatus.IDLE) else StreetViewUiState()) }
            val builtIns = try { BuiltInSimulatedRoutes.load(getApplication()) } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Log.e(TAG, "Could not read built-in routes", error); emptyList() }
            builtInRouteDetails = builtIns
            try {
                mutable.update { it.copy(
                    importedRoutes = store.list().sortedByDescending { r -> r.createdAt },
                    builtInRoutes = builtIns.map { route -> route.summary },
                    simulationBikeWeightKg = setup.bikeWeightKg,
                    simulationTirePressurePsi = setup.tirePressurePsi,
                    simulationCdaM2 = setup.cdaM2,
                    simulationCdaPreset = cdaPreset,
                    initialized = true)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Log.e(TAG, "Could not read imported routes", error); mutable.update {
                it.copy(builtInRoutes = builtIns.map { route -> route.summary },
                    simulationBikeWeightKg = setup.bikeWeightKg,
                    simulationTirePressurePsi = setup.tirePressurePsi,
                    simulationCdaM2 = setup.cdaM2,
                    simulationCdaPreset = cdaPreset, initialized = true)
            } }
            account = readAccount()
            if (account != null) mutable.update { it.copy(signedIn = true) }
        }
    }

    /** User opened the route library or pressed refresh: reload local routes and CyclingClaw list. */
    fun refresh() {
        if (mutable.value.refreshing) return
        directOsmFallback = false
        mutable.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            val local = try { store.list().sortedByDescending { it.createdAt } } catch (error: Exception) {
                Log.e(TAG, "Could not read imported routes", error); mutable.value.importedRoutes
            }
            val acc = readAccount()
            account = acc
            if (acc == null) {
                mutable.update { it.copy(initialized = true, refreshing = false, signedIn = false,
                    importedRoutes = local, remoteRoutes = emptyList()) }
                return@launch
            }
            mutable.update { it.copy(initialized = true, signedIn = true, importedRoutes = local) }
            when (val result = client.listRoutes(acc.serverUrl, acc.token, acc.allowLocalHttp)) {
                is CyclingClawResult.Success -> mutable.update { it.copy(refreshing = false,
                    remoteRoutes = result.value.distinctBy { r -> r.id }
                        .sortedWith(compareByDescending<SimulatedRouteSummary> { r -> r.createdAt }.thenBy { r -> r.name })) }
                is CyclingClawResult.Failure -> mutable.update { it.copy(refreshing = false,
                    error = SimulatedRouteFailure(result.error, result.detail)) }
            }
        }
    }

    /** Download one roadbook and save it locally; on success its detail opens. */
    fun importRoute(routeId: String) {
        if (mutable.value.importingId != null) return
        mutable.update { it.copy(importingId = routeId, error = null) }
        viewModelScope.launch {
            try {
                val acc = account ?: readAccount().also { account = it }
                if (acc == null) {
                    mutable.update { it.copy(importingId = null, signedIn = false,
                        error = SimulatedRouteFailure(CyclingClawError.UNAUTHORIZED, null)) }
                    return@launch
                }
                when (val result = client.getRoute(acc.serverUrl, acc.token, acc.allowLocalHttp, routeId)) {
                    is CyclingClawResult.Success -> {
                        segmentCache.remove(result.value.summary.id)
                        store.save(result.value)
                        val local = store.list().sortedByDescending { it.createdAt }
                        mutable.update { it.copy(importingId = null, importedRoutes = local,
                            previewLoadingId = null, error = null,
                            importedRouteNotice = result.value.summary.name) }
                    }
                    is CyclingClawResult.Failure -> mutable.update { it.copy(importingId = null,
                        error = SimulatedRouteFailure(result.error, result.detail)) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e(TAG, "Route import failed id=$routeId", error)
                mutable.update { it.copy(importingId = null,
                    error = SimulatedRouteFailure(CyclingClawError.STORAGE, null)) }
            }
        }
    }

    fun previewRoute(routeId: String) {
        if (mutable.value.previewLoadingId != null) return
        mutable.update { it.copy(previewLoadingId = routeId, error = null) }
        viewModelScope.launch {
            try {
                val route = loadRoute(routeId)
                if (route == null) {
                    mutable.update { it.copy(previewLoadingId = null,
                        error = SimulatedRouteFailure(CyclingClawError.STORAGE, null)) }
                } else {
                    mutable.update { it.copy(previewLoadingId = null, preview = route) }
                    requestStravaSegments(route)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e(TAG, "Could not load imported route $routeId", error)
                mutable.update { it.copy(previewLoadingId = null,
                    error = SimulatedRouteFailure(CyclingClawError.STORAGE, null)) }
            }
        }
    }

    /** Delete an imported roadbook only. Built-in roadbooks are never removable. */
    fun deleteRoute(routeId: String) {
        if (BuiltInSimulatedRoutes.isBuiltIn(routeId) || mutable.value.deletingId != null) return
        mutable.update { it.copy(deletingId = routeId, error = null) }
        viewModelScope.launch {
            try {
                val deleted = store.delete(routeId)
                segmentCache.remove(routeId)
                val local = store.list().sortedByDescending { r -> r.createdAt }
                mutable.update { state ->
                    state.copy(
                        deletingId = null,
                        importedRoutes = local,
                        preview = if (state.preview?.summary?.id == routeId) null else state.preview,
                        error = if (deleted || local.none { it.id == routeId }) null
                            else SimulatedRouteFailure(CyclingClawError.STORAGE, null)
                    )
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e(TAG, "Could not delete imported route $routeId", error)
                mutable.update { it.copy(deletingId = null,
                    error = SimulatedRouteFailure(CyclingClawError.STORAGE, null)) }
            }
        }
    }

    private suspend fun loadRoute(routeId: String): SimulatedRoute? =
        builtInRouteDetails.firstOrNull { it.summary.id == routeId } ?: store.load(routeId)

    fun closePreview() { mutable.update { it.copy(preview = null, previewLoadingId = null) } }

    /** Take the previewed roadbook into the ride screen; the service owns the actual ride. */
    fun activatePreview(): Boolean {
        val route = mutable.value.preview ?: return false
        streetViewJob?.cancel(); streetViewJob = null
        streetViewGeneration++
        streetViewGate.reset()
        mutable.update { it.copy(activeRoute = route,
            streetView = if (it.streetViewEnabled) StreetViewUiState(StreetViewStatus.IDLE) else StreetViewUiState()) }
        requestStravaSegments(route)
        return true
    }

    /** Recover the map source when the service state survives an Activity recreation. */
    fun ensureActiveRoute(routeId: String) {
        if (mutable.value.activeRoute?.summary?.id == routeId) return
        viewModelScope.launch {
            val route = try { loadRoute(routeId) } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Log.e(TAG, "Could not reload active route $routeId", error); null }
            if (route != null) {
                mutable.update { it.copy(activeRoute = route) }
                requestStravaSegments(route)
            }
        }
    }

    /** Clear a cached/old segment result and retry after completing Strava OAuth. */
    fun retryStravaSegments() {
        val route = mutable.value.activeRoute ?: mutable.value.preview ?: return
        segmentCache.remove(route.summary.id)
        segmentJob?.cancel(); segmentJob = null
        segmentRequestRouteId = null
        requestStravaSegments(route)
    }

    /**
     * Read Strava segments through CyclingClaw and project them onto the route.
     * Runs in the background so starting a ride never waits for the network.
     */
    private fun requestStravaSegments(route: SimulatedRoute) {
        val routeId = route.summary.id
        segmentCache[routeId]?.let { matched ->
            segmentGeneration++
            segmentJob?.cancel(); segmentJob = null
            segmentRequestRouteId = routeId
            mutable.update { it.copy(stravaSegments = matched, stravaSegmentsLoading = false, stravaSegmentsError = null) }
            return
        }
        if (mutable.value.stravaSegmentsLoading && segmentRequestRouteId == routeId) return

        segmentJob?.cancel()
        val generation = ++segmentGeneration
        segmentRequestRouteId = routeId
        mutable.update { it.copy(stravaSegments = emptyList(), stravaSegmentsLoading = true,
            stravaSegmentsError = null) }
        segmentJob = viewModelScope.launch {
            try {
                val acc = account ?: readAccount().also { account = it }
                if (acc == null) {
                    if (generation == segmentGeneration) mutable.update {
                        it.copy(stravaSegmentsLoading = false,
                            stravaSegmentsError = SimulatedRouteFailure(CyclingClawError.UNAUTHORIZED, null))
                    }
                    return@launch
                }
                val boxes = StravaRouteSegments.queryBoxes(route)
                when (val result = client.exploreStravaSegments(
                    acc.serverUrl, acc.token, acc.allowLocalHttp, boxes
                )) {
                    is CyclingClawResult.Success -> {
                        val matched = withContext(Dispatchers.Default) {
                            StravaRouteSegments.match(route, result.value)
                        }
                        if (generation != segmentGeneration) return@launch
                        segmentCache[routeId] = matched
                        mutable.update { it.copy(stravaSegments = matched,
                            stravaSegmentsLoading = false, stravaSegmentsError = null) }
                        if (matched.isEmpty()) return@launch

                        // KOM comparison needs one leaderboard lookup per matched segment.
                        when (val board = client.getStravaSegmentLeaderboards(
                            acc.serverUrl, acc.token, acc.allowLocalHttp, matched.map { it.id }
                        )) {
                            is CyclingClawResult.Success -> {
                                val byId = board.value.associateBy { it.segmentId }
                                val enriched = matched.map { segment ->
                                    val kom = byId[segment.id] ?: return@map segment
                                    segment.copy(
                                        komElapsedTimeSeconds = kom.elapsedTimeSeconds,
                                        komAverageWatts = kom.averageWatts,
                                        komAthleteName = kom.athleteName,
                                    )
                                }
                                if (generation != segmentGeneration) return@launch
                                segmentCache[routeId] = enriched
                                mutable.update { it.copy(stravaSegments = enriched) }
                            }
                            is CyclingClawResult.Failure -> Log.w(TAG,
                                "Could not read KOM leaderboards route=$routeId error=${board.error}")
                        }
                    }
                    is CyclingClawResult.Failure -> if (generation == segmentGeneration) mutable.update {
                        it.copy(stravaSegmentsLoading = false,
                            stravaSegmentsError = SimulatedRouteFailure(result.error, result.detail))
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e(TAG, "Could not read Strava segments route=$routeId", error)
                if (generation == segmentGeneration) mutable.update {
                    it.copy(stravaSegmentsLoading = false,
                        stravaSegmentsError = SimulatedRouteFailure(CyclingClawError.NETWORK, null))
                }
            }
        }
    }

    fun dismissError() { mutable.update { it.copy(error = null) } }
    fun dismissImportedRouteNotice() { mutable.update { it.copy(importedRouteNotice = null) } }

    fun updateSimulationBikeWeightKg(value: Double) {
        val valid = VirtualDistanceCalculator.validBikeWeightKg(value) ?: return
        app.simulationSetupSettings.saveBikeWeightKg(valid)
        mutable.update { it.copy(simulationBikeWeightKg = valid) }
    }

    fun updateSimulationTirePressurePsi(value: Double) {
        val valid = VirtualDistanceCalculator.validTirePressurePsi(value) ?: return
        app.simulationSetupSettings.saveTirePressurePsi(valid)
        mutable.update { it.copy(simulationTirePressurePsi = valid) }
    }

    fun updateSimulationCdaPreset(preset: CdaPreset) {
        app.simulationSetupSettings.saveCdaPreset(preset)
        val cdaM2 = preset.fixedCdaM2
            ?: app.simulationSetupSettings.readCustomCdaM2()
            ?: mutable.value.simulationCdaM2
        mutable.update { it.copy(simulationCdaPreset = preset, simulationCdaM2 = cdaM2) }
    }

    fun updateSimulationCdaM2(value: Double) {
        val valid = VirtualDistanceCalculator.validCdaM2(value) ?: return
        app.simulationSetupSettings.saveCustomCdaM2(valid)
        mutable.update { it.copy(simulationCdaM2 = valid, simulationCdaPreset = CdaPreset.CUSTOM) }
    }

    fun updateStreetViewEnabled(enabled: Boolean) {
        app.simulationSetupSettings.saveStreetViewEnabled(enabled)
        streetViewJob?.cancel(); streetViewJob = null
        streetViewGeneration++
        streetViewGate.reset()
        if (enabled) {
            mutable.update { it.copy(streetViewEnabled = true,
                streetView = StreetViewUiState(StreetViewStatus.IDLE)) }
        } else {
            mutable.update { it.copy(streetViewEnabled = false, streetView = StreetViewUiState()) }
        }
    }

    /** UI calls this when the simulated ride is ACTIVE and foregrounded. */
    fun requestStreetViewAt(distanceMeters: Double) {
        val state = mutable.value
        if (!state.streetViewEnabled) return
        val route = state.activeRoute ?: return
        val position = route.positionAt(distanceMeters) ?: return
        val heading = route.bearingDegreesAt(distanceMeters) ?: return
        val acc = account
        if (acc == null) {
            if (state.streetView.status != StreetViewStatus.SIGN_IN_REQUIRED) {
                mutable.update { it.copy(streetView = StreetViewUiState(
                    status = StreetViewStatus.SIGN_IN_REQUIRED, distanceMeters = distanceMeters)) }
            }
            return
        }
        val key = streetViewGate.take(distanceMeters, heading, SystemClock.elapsedRealtime()) ?: return
        streetViewJob?.cancel()
        val generation = ++streetViewGeneration
        streetViewJob = viewModelScope.launch {
            lookupStreetView(generation, route, distanceMeters, heading, key, position, acc)
        }
    }

    fun clearStreetView() {
        streetViewJob?.cancel(); streetViewJob = null
        streetViewGeneration++
        streetViewGate.reset()
        mutable.update { it.copy(streetView =
            if (it.streetViewEnabled) StreetViewUiState(StreetViewStatus.IDLE) else StreetViewUiState()) }
    }

    private suspend fun lookupStreetView(
        generation: Int,
        route: SimulatedRoute,
        distanceMeters: Double,
        heading: Double,
        key: StreetViewRequestKey,
        position: SimulatedRoutePosition,
        acc: CyclingClawAccount
    ) {
        val bucket = key.distanceBucket
        val routeId = route.summary.id
        val cached = streetViewCache.get(routeId, bucket)
        if (cached != null && !cached.hasCoverage) {
            if (generation != streetViewGeneration) return
            streetViewGate.markNoCoverage(distanceMeters)
            mutable.update { it.copy(streetView = StreetViewUiState(
                status = StreetViewStatus.NO_COVERAGE, distanceMeters = distanceMeters)) }
            return
        }
        if (generation == streetViewGeneration) {
            mutable.update { it.copy(streetView = StreetViewUiState(
                status = StreetViewStatus.LOADING, distanceMeters = distanceMeters)) }
        }
        val cachedPano = cached?.panoId
        var result = streetViewClient.downloadStreetView(
            acc.serverUrl, acc.token, acc.allowLocalHttp,
            position.lat, position.lng, heading, 80.0, cachedPano)
        if (result is CyclingClawStreetViewResult.StalePano && cachedPano != null) {
            streetViewCache.remove(routeId, bucket)
            if (generation != streetViewGeneration) return
            result = streetViewClient.downloadStreetView(
                acc.serverUrl, acc.token, acc.allowLocalHttp,
                position.lat, position.lng, heading, 80.0, null)
        }
        if (generation != streetViewGeneration) return
        when (result) {
            is CyclingClawStreetViewResult.Success -> {
                result.panoId?.let { streetViewCache.putPano(routeId, bucket, it) }
                mutable.update { it.copy(streetView = StreetViewUiState(
                    status = StreetViewStatus.READY, image = result.image,
                    distanceMeters = distanceMeters, panoId = result.panoId,
                    provider = result.provider, attribution = result.attribution)) }
            }
            CyclingClawStreetViewResult.NoCoverage -> {
                streetViewCache.putNoCoverage(routeId, bucket)
                streetViewGate.markNoCoverage(distanceMeters)
                mutable.update { it.copy(streetView = StreetViewUiState(
                    status = StreetViewStatus.NO_COVERAGE, distanceMeters = distanceMeters)) }
            }
            CyclingClawStreetViewResult.StalePano -> {
                streetViewCache.remove(routeId, bucket)
                streetViewGate.retryCurrent()
                mutable.update { it.copy(streetView = StreetViewUiState(
                    status = StreetViewStatus.ERROR, distanceMeters = distanceMeters,
                    error = CyclingClawError.RESPONSE)) }
            }
            CyclingClawStreetViewResult.NotConfigured -> {
                streetViewGate.retryCurrent()
                mutable.update { it.copy(streetView = StreetViewUiState(
                    status = StreetViewStatus.NOT_CONFIGURED, distanceMeters = distanceMeters)) }
            }
            is CyclingClawStreetViewResult.Failure -> {
                streetViewGate.retryCurrent()
                mutable.update { it.copy(streetView = StreetViewUiState(
                    status = StreetViewStatus.ERROR, distanceMeters = distanceMeters,
                    error = result.error)) }
            }
        }
    }

    /**
     * WebView tile interceptor calls this on a background thread. Returns null when the
     * tile cannot be fetched; Leaflet then simply leaves the tile empty.
     */
    fun loadTile(z: Int, x: Int, y: Int): ByteArray? {
        val key = TileKey(z, x, y)
        synchronized(tileCache) { tileCache[key]?.let { return it } }

        var bytes: ByteArray? = null
        val acc = account
        if (acc != null && !directOsmFallback) {
            val result = runBlocking(Dispatchers.IO) {
                tileClient.downloadMapTile(acc.serverUrl, acc.token, acc.allowLocalHttp, z, x, y)
            }
            if (result is CyclingClawResult.Success) {
                bytes = result.value
            } else {
                // The authenticated proxy is preferred. A 404 here is typical for an
                // older CyclingClaw backend: fall back to the same OSM tile server
                // instead of showing an empty map until the server is updated.
                directOsmFallback = true
                Log.w(TAG, "CyclingClaw map proxy unavailable; using direct OSM tile fallback")
            }
        }
        if (bytes == null) {
            bytes = runBlocking(Dispatchers.IO) { OpenStreetMapTileFetcher.fetch(z, x, y) }
        }
        if (bytes != null) {
            synchronized(tileCache) {
                tileCache[key] = bytes
                while (tileCache.size > MAX_TILE_CACHE) tileCache.entries.iterator().let { iterator ->
                    iterator.next(); iterator.remove()
                }
            }
        }
        return bytes
    }

    private suspend fun readAccount(): CyclingClawAccount? = try {
        accountStore.read().takeIf { it.signedIn }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { Log.e(TAG, "Could not read CyclingClaw account", error); null }

    private companion object {
        const val TAG = "RideLabRoute"
        const val MAX_TILE_CACHE = 512
    }
}
