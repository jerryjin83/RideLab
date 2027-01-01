package com.isaac.ridelab.ui.route

import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.analytics.CdaPreset
import com.isaac.ridelab.analytics.VirtualDistanceCalculator
import com.isaac.ridelab.cyclingclaw.CyclingClawError
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRoutePosition
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.RideLabTopBar
import com.isaac.ridelab.ui.theme.LocalRideDisplayProfile
import com.isaac.ridelab.ui.theme.InkActionButton
import kotlin.math.roundToInt
import java.util.Locale

/** Route-library route: listens to the ViewModel and hands explicit intents back to the shell. */
@Composable
internal fun SimulatedRouteRoute(
    model: SimulatedRouteViewModel,
    startBlockedReason: Int?,
    onBack: () -> Unit,
    onOpenCyclingClaw: () -> Unit,
    onStart: (com.isaac.ridelab.data.model.SimulatedRouteRef) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by model.state.collectAsState()
    BackHandler(enabled = state.preview != null) { model.closePreview() }
    SimulatedRouteScreen(
        state = state,
        startBlockedReason = startBlockedReason,
        onBack = onBack,
        onDelete = model::deleteRoute,
        onPreview = model::previewRoute,
        onClosePreview = model::closePreview,
        onOpenCyclingClaw = onOpenCyclingClaw,
        onDismissError = model::dismissError,
        onBikeWeightChange = model::updateSimulationBikeWeightKg,
        onTirePressureChange = model::updateSimulationTirePressurePsi,
        onCdaPresetChange = model::updateSimulationCdaPreset,
        onCdaChange = model::updateSimulationCdaM2,
        onStreetViewEnabledChange = model::updateStreetViewEnabled,
        onStart = { route ->
            if (model.activatePreview()) onStart(route.ref())
        },
        loadTile = model::loadTile,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimulatedRouteScreen(
    state: SimulatedRouteUiState,
    startBlockedReason: Int?,
    onBack: () -> Unit,
    onDelete: (String) -> Unit,
    onPreview: (String) -> Unit,
    onClosePreview: () -> Unit,
    onOpenCyclingClaw: () -> Unit,
    onDismissError: () -> Unit,
    onBikeWeightChange: (Double) -> Unit,
    onTirePressureChange: (Double) -> Unit,
    onCdaPresetChange: (CdaPreset) -> Unit,
    onCdaChange: (Double) -> Unit,
    onStreetViewEnabledChange: (Boolean) -> Unit,
    onStart: (SimulatedRoute) -> Unit,
    loadTile: (Int, Int, Int) -> ByteArray?,
    modifier: Modifier = Modifier
) {
    val preview = state.preview
    val goBack = if (preview != null) onClosePreview else onBack
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            RideLabTopBar(
                title = {
                    Text(preview?.summary?.name ?: stringResource(R.string.simulated_route_title),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                },
                navigationIcon = {
                    IconButton(onClick = goBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.history_back))
                    }
                }
            )
        },
        bottomBar = {
            preview?.let { route ->
                SimulatedRouteStartBar(
                    startBlockedReason = startBlockedReason,
                    onStart = { onStart(route) },
                )
            }
        },
    ) { innerPadding ->
        if (preview != null) {
            SimulatedRoutePreview(
                route = preview,
                summary = preview.summary,
                bikeWeightKg = state.simulationBikeWeightKg,
                tirePressurePsi = state.simulationTirePressurePsi,
                cdaM2 = state.simulationCdaM2,
                cdaPreset = state.simulationCdaPreset,
                onBikeWeightChange = onBikeWeightChange,
                onTirePressureChange = onTirePressureChange,
                onCdaPresetChange = onCdaPresetChange,
                onCdaChange = onCdaChange,
                streetViewEnabled = state.streetViewEnabled,
                onStreetViewEnabledChange = onStreetViewEnabledChange,
                loadTile = loadTile,
                modifier = Modifier.padding(innerPadding)
            )
        } else {
            SimulatedRouteList(
                state = state,
                onDelete = onDelete,
                onPreview = onPreview,
                onOpenCyclingClaw = onOpenCyclingClaw,
                onDismissError = onDismissError,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}

@Composable
private fun SimulatedRouteList(
    state: SimulatedRouteUiState,
    onDelete: (String) -> Unit,
    onPreview: (String) -> Unit,
    onOpenCyclingClaw: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDelete by remember { mutableStateOf<SimulatedRouteSummary?>(null) }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        state.error?.let { failure ->
            item { RouteErrorCard(failure, onDismissError) }
        }
        item {
            RideLabCard(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.simulated_route_import_section),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.simulated_route_import_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onOpenCyclingClaw) {
                    Text(stringResource(R.string.simulated_route_open_cyclingclaw))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.simulated_route_builtin_section), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.simulated_route_builtin_readonly),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(state.builtInRoutes, key = { "builtin-${it.id}" }) { route ->
            BuiltInRouteRow(route, loading = state.previewLoadingId == route.id) { onPreview(route.id) }
        }
        item {
            Text(stringResource(R.string.simulated_route_imported_section),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp))
        }
        if (state.importedRoutes.isEmpty()) {
            item { EmptyRouteHint(R.string.simulated_route_no_imported) }
        } else {
            items(state.importedRoutes, key = { "imported-${it.id}" }) { route ->
                ImportedRouteRow(route, loading = state.previewLoadingId == route.id,
                    onClick = { onPreview(route.id) },
                    onRequestDelete = { pendingDelete = route })
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
    pendingDelete?.let { route ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.simulated_route_delete)) },
            text = { Text(stringResource(R.string.simulated_route_delete_confirm, route.name)) },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; onDelete(route.id) }) {
                    Text(stringResource(R.string.simulated_route_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.erg_cancel))
                }
            }
        )
    }
}

@Composable
internal fun RemoteRouteRow(
    route: SimulatedRouteSummary,
    imported: Boolean,
    busy: Boolean,
    importing: Boolean,
    onImport: () -> Unit
) {
    RideLabCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RouteSummaryBlock(route, Modifier.weight(1f))
            if (imported) {
                OutlinedButton(onClick = {}, enabled = false) { Text(stringResource(R.string.simulated_route_imported)) }
            } else {
                OutlinedButton(onClick = onImport, enabled = !busy) {
                    if (importing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.cyclingclaw_importing))
                    } else Text(stringResource(R.string.cyclingclaw_import))
                }
            }
        }
    }
}

@Composable
private fun RouteRowCard(
    route: SimulatedRouteSummary,
    loading: Boolean,
    onClick: () -> Unit,
    badge: Int? = null
) {
    RideLabCard(Modifier.fillMaxWidth(), onClick = if (loading) ({}) else onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RouteSummaryBlock(route, Modifier.weight(1f))
            if (badge != null) {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(8.dp)) {
                    Text(stringResource(badge), modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BuiltInRouteRow(route: SimulatedRouteSummary, loading: Boolean, onClick: () -> Unit) {
    RouteRowCard(route, loading, onClick, badge = R.string.simulated_route_builtin_badge)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportedRouteRow(
    route: SimulatedRouteSummary,
    loading: Boolean,
    onClick: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onRequestDelete()
                false
            } else true
        }
    )
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Row(
                Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.simulated_route_delete),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    ) { RouteRowCard(route, loading, onClick) }
}

@Composable
internal fun RouteSummaryBlock(route: SimulatedRouteSummary, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(route.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            stringResource(R.string.detail_km, route.totalDistanceMeters / 1000.0) + " · " +
                stringResource(R.string.simulated_route_elevation_m, route.totalElevationGainM) +
                if (route.climbsCount > 0) " · " + stringResource(R.string.simulated_route_climb_count, route.climbsCount) else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (route.difficultyLabel.isNotBlank()) {
            Text(route.difficultyLabel, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun SimulatedRoutePreview(
    route: SimulatedRoute,
    summary: SimulatedRouteSummary,
    bikeWeightKg: Double,
    tirePressurePsi: Double,
    cdaM2: Double,
    cdaPreset: CdaPreset,
    onBikeWeightChange: (Double) -> Unit,
    onTirePressureChange: (Double) -> Unit,
    onCdaPresetChange: (CdaPreset) -> Unit,
    onCdaChange: (Double) -> Unit,
    streetViewEnabled: Boolean,
    onStreetViewEnabledChange: (Boolean) -> Unit,
    loadTile: (Int, Int, Int) -> ByteArray?,
    modifier: Modifier = Modifier
) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PreviewStats(route, summary) }
        if (!eInk) {
            item {
                Box(Modifier.fillMaxWidth().height(230.dp)) {
                    SimulatedRouteMap(
                        route = route,
                        position = route.positionAt(0.0),
                        loadTile = loadTile,
                        interactive = true,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Text(stringResource(R.string.simulated_route_map_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
        item { RouteElevationProfile(route) }
        item {
            SimulationSetupCard(
                bikeWeightKg = bikeWeightKg,
                tirePressurePsi = tirePressurePsi,
                cdaM2 = cdaM2,
                cdaPreset = cdaPreset,
                onBikeWeightChange = onBikeWeightChange,
                onTirePressureChange = onTirePressureChange,
                onCdaPresetChange = onCdaPresetChange,
                onCdaChange = onCdaChange,
                streetViewEnabled = streetViewEnabled,
                onStreetViewEnabledChange = onStreetViewEnabledChange
            )
        }
        item {
            Text(stringResource(R.string.simulated_route_no_erg),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun SimulatedRouteStartBar(
    startBlockedReason: Int?,
    onStart: () -> Unit,
) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                startBlockedReason?.let { reason ->
                    Text(
                        stringResource(reason),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                val startContent: @Composable RowScope.() -> Unit = {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.simulated_route_start),
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (eInk) InkActionButton(
                    onClick = onStart,
                    enabled = startBlockedReason == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    content = startContent,
                ) else Button(
                    onClick = onStart,
                    enabled = startBlockedReason == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    shape = MaterialTheme.shapes.medium,
                    content = startContent,
                )
            }
        }
    }
}

@Composable
private fun cdaOptionLabel(preset: CdaPreset, currentCda: Double): String {
    val name = stringResource(when (preset) {
        CdaPreset.NEWBIE -> R.string.simulated_cda_newbie
        CdaPreset.EXPERIENCED -> R.string.simulated_cda_experienced
        CdaPreset.PRO -> R.string.simulated_cda_pro
        CdaPreset.CUSTOM -> R.string.simulated_cda_custom_option
    })
    val cda = preset.fixedCdaM2 ?: currentCda
    return stringResource(R.string.simulated_cda_option, name, cda)
}

@Composable
private fun SimulationSetupCard(
    bikeWeightKg: Double,
    tirePressurePsi: Double,
    cdaM2: Double,
    cdaPreset: CdaPreset,
    onBikeWeightChange: (Double) -> Unit,
    onTirePressureChange: (Double) -> Unit,
    onCdaPresetChange: (CdaPreset) -> Unit,
    onCdaChange: (Double) -> Unit,
    streetViewEnabled: Boolean,
    onStreetViewEnabledChange: (Boolean) -> Unit
) {
    val crr = VirtualDistanceCalculator.crrForTirePressurePsi(tirePressurePsi)
    val eInk = LocalRideDisplayProfile.current.isEInk
    RideLabCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.simulated_setup_title),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.simulated_setup_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.simulated_bike_weight, bikeWeightKg),
                style = MaterialTheme.typography.titleSmall)
            Slider(
                value = bikeWeightKg.toFloat(),
                onValueChange = { onBikeWeightChange((it * 2).roundToInt() / 2.0) },
                valueRange = VirtualDistanceCalculator.MIN_BIKE_WEIGHT_KG.toFloat()..
                    VirtualDistanceCalculator.MAX_BIKE_WEIGHT_KG.toFloat(),
                steps = 41
            )
            Text(stringResource(R.string.simulated_tire_pressure, tirePressurePsi),
                style = MaterialTheme.typography.titleSmall)
            Slider(
                value = tirePressurePsi.toFloat(),
                onValueChange = { onTirePressureChange((it / 5).roundToInt() * 5.0) },
                valueRange = VirtualDistanceCalculator.MIN_TIRE_PRESSURE_PSI.toFloat()..
                    VirtualDistanceCalculator.MAX_TIRE_PRESSURE_PSI.toFloat(),
                steps = 19
            )
            Text(stringResource(R.string.simulated_cda), style = MaterialTheme.typography.titleSmall)
            var cdaMenu by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { cdaMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(cdaOptionLabel(cdaPreset, cdaM2), Modifier.weight(1f))
                    Icon(Icons.Rounded.ExpandMore, contentDescription = null)
                }
                DropdownMenu(expanded = cdaMenu, onDismissRequest = { cdaMenu = false }) {
                    CdaPreset.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(cdaOptionLabel(option, cdaM2)) },
                            onClick = { cdaMenu = false; onCdaPresetChange(option) },
                        )
                    }
                }
            }
            if (cdaPreset == CdaPreset.CUSTOM) {
                var text by rememberSaveable(cdaPreset) {
                    mutableStateOf(String.format(Locale.ROOT, "%.2f", cdaM2))
                }
                val parsed = text.trim().replace(',', '.').toDoubleOrNull()
                val valid = VirtualDistanceCalculator.validCdaM2(parsed) != null
                OutlinedTextField(
                    value = text,
                    onValueChange = { next ->
                        text = next
                        val value = VirtualDistanceCalculator.validCdaM2(
                            next.trim().replace(',', '.').toDoubleOrNull())
                        if (value != null) onCdaChange(value)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.simulated_cda_custom)) },
                    suffix = { Text("m²") },
                    singleLine = true,
                    isError = !valid,
                    supportingText = {
                        Text(stringResource(if (valid) R.string.simulated_cda_range
                        else R.string.simulated_cda_invalid))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            Text(stringResource(R.string.simulated_rolling_resistance, crr),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!eInk) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.streetview_toggle),
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.streetview_toggle_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = streetViewEnabled, onCheckedChange = onStreetViewEnabledChange)
                }
            }
        }
    }
}

@Composable
private fun PreviewStats(route: SimulatedRoute, summary: SimulatedRouteSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(if (LocalRideDisplayProfile.current.isEInk)
                R.string.simulated_route_title else R.string.simulated_route_map_title),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.detail_km, route.totalDistanceMeters / 1000.0) + " · " +
                stringResource(R.string.simulated_route_elevation_m, summary.totalElevationGainM) +
                if (summary.climbsCount > 0) " · " + stringResource(R.string.simulated_route_climb_count, summary.climbsCount) else "",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

internal fun elevationSampleIndexAt(offsetX: Float, width: Float, sampleCount: Int): Int {
    if (sampleCount <= 0) return -1
    if (width <= 0f) return 0
    return ((offsetX / width).coerceIn(0f, 1f) * (sampleCount - 1)).roundToInt().coerceIn(0, sampleCount - 1)
}

private const val ELEVATION_AXIS_MAX_M = 4000.0

@Composable
private fun RouteElevationProfile(route: SimulatedRoute, modifier: Modifier = Modifier) {
    val profile = remember(route.summary.id, route.points.size) { route.elevationProfile() } ?: return
    val minElevation = remember(profile) { profile.minOf { it.elevationM } }
    val maxElevation = remember(profile) { profile.maxOf { it.elevationM } }
    val shownMin = if (kotlin.math.abs(minElevation) < 0.5) 0.0 else minElevation
    val shownMax = if (kotlin.math.abs(maxElevation) < 0.5) 0.0 else maxElevation
    val total = route.totalDistanceMeters.coerceAtLeast(0.0)
    val eInk = LocalRideDisplayProfile.current.isEInk
    val primary = MaterialTheme.colorScheme.primary
    var selectedIndex by remember(profile) { mutableIntStateOf(-1) }
    val selected = profile.getOrNull(selectedIndex)

    RideLabCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.simulated_route_elevation_profile), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Clip, softWrap = false)
                Text(stringResource(R.string.simulated_route_elevation_range, shownMin, shownMax),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, softWrap = false)
            }
            if (selected != null) {
                Text(
                    stringResource(R.string.simulated_route_elevation_selected,
                        selected.distanceMeters / 1000.0, selected.elevationM) + " · " +
                        stringResource(R.string.simulated_route_grade,
                            route.gradePctAt(selected.distanceMeters)),
                    style = MaterialTheme.typography.labelSmall,
                    color = primary,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Row(Modifier.fillMaxWidth().height(180.dp)) {
                Column(
                    Modifier.width(52.dp).fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    for (metres in 4000 downTo 0 step 1000) {
                        Text(stringResource(R.string.simulated_route_elevation_axis_m, metres),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.width(6.dp))
                Canvas(
                    Modifier.weight(1f).fillMaxHeight()
                        .pointerInput(profile) {
                            val width = size.width.toFloat()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                selectedIndex = elevationSampleIndexAt(down.position.x, width, profile.size)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: break
                                    // Do not consume: a vertical swipe must still scroll the page.
                                    if (!change.pressed || change.isConsumed) break
                                    selectedIndex = elevationSampleIndexAt(change.position.x, width, profile.size)
                                }
                            }
                        }
                ) {
                    val bottom = size.height
                    fun x(distance: Double) =
                        if (total > 0.0) (distance / total).toFloat().coerceIn(0f, 1f) * size.width else 0f
                    fun y(elevation: Double) =
                        bottom - (elevation / ELEVATION_AXIS_MAX_M).toFloat().coerceIn(0f, 1f) * bottom

                    for (metres in 0..ELEVATION_AXIS_MAX_M.toInt() step 100) {
                        val py = y(metres.toDouble())
                        drawLine(
                            color = if (eInk) Color(0xFFCCCCCC) else
                                primary.copy(alpha = if (metres % 1000 == 0) 0.18f else 0.06f),
                            start = Offset(0f, py), end = Offset(size.width, py),
                            strokeWidth = (if (metres % 1000 == 0) 1f else 0.5f).dp.toPx()
                        )
                    }

                    val line = Path()
                    profile.forEachIndexed { index, point ->
                        val px = x(point.distanceMeters); val py = y(point.elevationM)
                        if (index == 0) line.moveTo(px, py) else line.lineTo(px, py)
                    }
                    val fill = Path().apply {
                        addPath(line)
                        lineTo(x(profile.last().distanceMeters), size.height)
                        lineTo(x(profile.first().distanceMeters), size.height)
                        close()
                    }
                    if (eInk) drawPath(fill, color = Color(0xFFCCCCCC))
                    else drawPath(fill, brush = Brush.verticalGradient(
                            listOf(primary.copy(alpha = 0.34f), primary.copy(alpha = 0.02f)),
                            startY = 0f, endY = size.height
                        ))
                    drawPath(line, color = primary, style = Stroke(
                        width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round
                    ))

                    if (selected != null) {
                        val px = x(selected.distanceMeters)
                        val py = y(selected.elevationM)
                        drawLine(
                            color = primary.copy(alpha = 0.7f),
                            start = Offset(px, 0f), end = Offset(px, size.height),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        )
                        drawCircle(color = primary, radius = 5.5.dp.toPx(), center = Offset(px, py))
                        drawCircle(color = Color.White, radius = 2.dp.toPx(), center = Offset(px, py))
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.detail_km, 0.0), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(stringResource(R.string.detail_km, total / 1000.0),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.simulated_route_elevation_touch_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EmptyRouteHint(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun RouteErrorCard(failure: SimulatedRouteFailure, onDismiss: () -> Unit) {
    val text = when (failure.error) {
        CyclingClawError.URL, CyclingClawError.LOCAL_HTTP -> stringResource(R.string.cyclingclaw_error_address)
        CyclingClawError.NETWORK, CyclingClawError.TIMEOUT -> stringResource(R.string.cyclingclaw_error_network)
        CyclingClawError.UNAUTHORIZED, CyclingClawError.FORBIDDEN -> stringResource(R.string.cyclingclaw_error_auth)
        CyclingClawError.RATE_LIMITED -> stringResource(R.string.cyclingclaw_error_rate)
        CyclingClawError.REJECTED -> stringResource(R.string.cyclingclaw_error_rejected,
            failure.detail ?: stringResource(R.string.cyclingclaw_error_unexpected))
        CyclingClawError.STORAGE -> stringResource(R.string.simulated_route_error_storage)
        CyclingClawError.RESPONSE, CyclingClawError.TOO_LARGE, CyclingClawError.SERVER ->
            stringResource(R.string.cyclingclaw_error_unexpected)
    }
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.erg_confirm)) }
        }
    }
}

/** Compact top-right HUD over the live map: route position, map coordinate and grade. */
@Composable
private fun SimulatedRoutePositionHud(
    position: SimulatedRoutePosition,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    Surface(
        modifier = modifier.widthIn(max = 180.dp),
        shape = if (eInk) RoundedCornerShape(4.dp) else RoundedCornerShape(12.dp),
        color = if (eInk) Color.White else MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
        tonalElevation = if (eInk) 0.dp else 6.dp,
        shadowElevation = if (eInk) 0.dp else 4.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                stringResource(R.string.simulated_route_hud_current_position),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.simulated_route_hud_distance, position.distanceMeters / 1000.0),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                stringResource(R.string.simulated_route_hud_coordinates, position.lat, position.lng),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                position.gradePct?.let { stringResource(R.string.simulated_route_hud_grade, it) }
                    ?: stringResource(R.string.simulated_route_hud_grade_unavailable),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Compact translucent map overlay for the live ride; it does not take layout height. */
@Composable
internal fun SimulatedRideMapPanel(
    route: SimulatedRoute,
    distanceMeters: Double?,
    loadTile: (Int, Int, Int) -> ByteArray?,
    modifier: Modifier = Modifier,
    autoResistance: Boolean = false,
    streetViewState: StreetViewUiState = StreetViewUiState(),
    komPosition: SimulatedRoutePosition? = null,
    mapHeight: androidx.compose.ui.unit.Dp = 150.dp,
    interactive: Boolean = false,
    onTransform: ((Offset, Float) -> Unit)? = null,
) {
    val position: SimulatedRoutePosition? = distanceMeters?.let { route.positionAt(it) }
    val progress = if (route.totalDistanceMeters > 0) ((distanceMeters ?: 0.0) / route.totalDistanceMeters * 100.0)
        .coerceIn(0.0, 100.0).toInt() else 0
    val remaining = ((route.totalDistanceMeters - (distanceMeters ?: 0.0)) / 1000.0).coerceAtLeast(0.0)
    val eInk = LocalRideDisplayProfile.current.isEInk
    val transformHandler = rememberUpdatedState(onTransform)
    val transformModifier = if (onTransform == null) Modifier else Modifier.pointerInput(Unit) {
        detectTransformGestures { _, pan, zoom, _ ->
            transformHandler.value?.invoke(pan, zoom)
        }
    }
    Surface(
        modifier = modifier,
        shape = if (eInk) RoundedCornerShape(4.dp) else RoundedCornerShape(18.dp),
        color = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.86f),
        border = BorderStroke(if (eInk) 1.5.dp else 1.dp,
            if (eInk) Color.Black else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
        tonalElevation = 0.dp,
        shadowElevation = if (eInk) 0.dp else 8.dp,
    ) {
        Column(
            Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(Modifier.fillMaxWidth().then(transformModifier), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.simulated_route_map_title),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(route.summary.name, modifier = Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (onTransform != null) {
                    IconButton(
                        onClick = { transformHandler.value?.invoke(Offset.Zero, 0.87f) },
                        modifier = Modifier.size(24.dp),
                    ) { Icon(Icons.Rounded.Remove,
                        contentDescription = stringResource(R.string.floating_window_zoom_out),
                        modifier = Modifier.size(15.dp)) }
                    IconButton(
                        onClick = { transformHandler.value?.invoke(Offset.Zero, 1.15f) },
                        modifier = Modifier.size(24.dp),
                    ) { Icon(Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.floating_window_zoom_in),
                        modifier = Modifier.size(15.dp)) }
                    Icon(
                        Icons.Rounded.OpenWith, contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(mapHeight).clip(RoundedCornerShape(12.dp))) {
                SimulatedRouteMap(route, position, loadTile, Modifier.fillMaxSize().alpha(0.93f),
                    interactive = interactive, komPosition = komPosition)
                position?.let {
                    SimulatedRoutePositionHud(
                        position = it,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    )
                }
            }
            Text(
                stringResource(R.string.simulated_route_progress, progress) + " · " +
                    stringResource(R.string.simulated_route_remaining, remaining),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StreetViewPanel(streetViewState)
            Text(stringResource(R.string.simulated_route_map_attribution),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(if (autoResistance) R.string.simulated_route_auto_resistance
                    else R.string.simulated_route_no_simulation_support),
                style = MaterialTheme.typography.labelSmall,
                color = if (autoResistance) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
    }
}
