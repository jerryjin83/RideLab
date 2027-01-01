package com.isaac.ridelab.ui.cyclingclaw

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
import androidx.compose.foundation.lazy.rememberLazyListState
import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.cyclingclaw.CyclingClawCourse
import com.isaac.ridelab.cyclingclaw.CyclingClawError
import com.isaac.ridelab.ui.route.RemoteRouteRow
import com.isaac.ridelab.ui.route.RouteErrorCard
import com.isaac.ridelab.ui.route.SimulatedRouteUiState
import com.isaac.ridelab.ui.route.SimulatedRouteViewModel
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.RideLabTopBar
import com.isaac.ridelab.workout.ZwoParseError

@Composable
internal fun CyclingClawRoute(
    model: CyclingClawViewModel,
    routeModel: SimulatedRouteViewModel,
    onProfileSynced: () -> Unit = {}
) {
    val state by model.state.collectAsState()
    val routeState by routeModel.state.collectAsState()
    // Entering the CyclingClaw tab is an explicit user action: refresh a restored session's lists.
    LaunchedEffect(state.initialized, state.signedIn) {
        if (state.initialized) {
            if (state.signedIn) model.refreshCourses()
            routeModel.refresh()
        }
    }
    // FTP/weight are owned by FtpViewModel's snapshot; tell its owner to re-read them.
    LaunchedEffect(state.profileRevision) {
        if (state.profileRevision > 0) onProfileSynced()
    }
    CyclingClawScreen(
        state = state,
        routeState = routeState,
        onLogin = model::login,
        onLogout = model::logout,
        onRefresh = model::refreshCourses,
        onRefreshRoutes = routeModel::refresh,
        onSyncProfile = model::syncProfile,
        onImport = model::importCourse,
        onImportRoute = routeModel::importRoute,
        onDismissRouteError = routeModel::dismissError,
        onDismissRouteNotice = routeModel::dismissImportedRouteNotice,
        onDismissNotice = model::dismissNotice
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CyclingClawScreen(
    state: CyclingClawUiState,
    routeState: SimulatedRouteUiState,
    onLogin: (String, String, String, Boolean) -> Unit,
    onLogout: () -> Unit,
    onRefresh: () -> Unit,
    onRefreshRoutes: () -> Unit,
    onSyncProfile: () -> Unit,
    onImport: (CyclingClawCourse) -> Unit,
    onImportRoute: (String) -> Unit,
    onDismissRouteError: () -> Unit,
    onDismissRouteNotice: () -> Unit,
    onDismissNotice: () -> Unit
) {
    var serverUrl by rememberSaveable { mutableStateOf(state.serverUrl) }
    var username by rememberSaveable { mutableStateOf(state.username) }
    // Deliberately NOT saveable: a password must never enter the saved-state Bundle.
    var password by remember { mutableStateOf("") }
    var allowLocalHttp by rememberSaveable { mutableStateOf(state.allowLocalHttp) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    LaunchedEffect(selectedTab) { listState.scrollToItem(0) }

    LaunchedEffect(state.initialized) {
        if (state.initialized) {
            serverUrl = state.serverUrl
            username = state.username
            allowLocalHttp = state.allowLocalHttp
        }
    }
    LaunchedEffect(state.signedIn) {
        if (state.signedIn) password = ""
    }

    state.notice?.let { notice ->
        CyclingClawNoticeDialog(notice, onDismissNotice)
    }
    routeState.importedRouteNotice?.let { name ->
        AlertDialog(
            onDismissRequest = onDismissRouteNotice,
            title = { Text(stringResource(R.string.cyclingclaw_imported_title)) },
            text = { Text(stringResource(R.string.cyclingclaw_route_imported, name)) },
            confirmButton = {
                TextButton(onClick = onDismissRouteNotice) { Text(stringResource(R.string.erg_confirm)) }
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            RideLabTopBar(
                title = { Text(stringResource(R.string.cyclingclaw_title), fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        if (!state.initialized) {
            Box(
                Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            return@Scaffold
        }

        val routeBusy = routeState.importingId != null || routeState.refreshing
        val importedRouteIds = remember(routeState.importedRoutes) { routeState.importedRoutes.map { it.id }.toSet() }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!state.signedIn) {
                item {
                    RideLabCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                stringResource(R.string.cyclingclaw_connect),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                stringResource(R.string.cyclingclaw_login_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it },
                                label = { Text(stringResource(R.string.cyclingclaw_server)) },
                                supportingText = { Text(stringResource(R.string.cyclingclaw_server_hint)) },
                                singleLine = true,
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text(stringResource(R.string.cyclingclaw_username)) },
                                singleLine = true,
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text(stringResource(R.string.cyclingclaw_password)) },
                                singleLine = true,
                                enabled = !state.busy,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = allowLocalHttp,
                                    onCheckedChange = { allowLocalHttp = it },
                                    enabled = !state.busy
                                )
                                Text(
                                    stringResource(R.string.cyclingclaw_allow_local_http),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            Text(
                                stringResource(R.string.cyclingclaw_allow_local_http_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { onLogin(serverUrl, username, password, allowLocalHttp) },
                                enabled = !state.busy && serverUrl.isNotBlank() &&
                                    username.isNotBlank() && password.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (state.busy) {
                                    CircularProgressIndicator(
                                        Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = LocalContentColor.current
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(stringResource(R.string.cyclingclaw_login))
                            }
                        }
                    }
                }
            } else {
                item {
                    RideLabCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                stringResource(R.string.cyclingclaw_connected),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                state.serverUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                stringResource(R.string.cyclingclaw_account, state.username),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = onLogout,
                                enabled = !state.busy && !state.profileSyncing &&
                                    state.importingCourseId == null && !routeBusy
                            ) { Text(stringResource(R.string.cyclingclaw_logout)) }
                            OutlinedButton(
                                onClick = onSyncProfile,
                                enabled = !state.busy && !state.profileSyncing &&
                                    state.importingCourseId == null && !routeBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (state.profileSyncing) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.cyclingclaw_profile_syncing))
                                } else {
                                    Text(stringResource(R.string.cyclingclaw_sync_profile))
                                }
                            }
                        }
                    }
                }

                item {
                    TabRow(selectedTabIndex = selectedTab, containerColor = MaterialTheme.colorScheme.background) {
                        Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 },
                            text = { Text(stringResource(R.string.cyclingclaw_tab_courses)) })
                        Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 },
                            text = { Text(stringResource(R.string.cyclingclaw_tab_routes)) })
                    }
                }

                if (selectedTab == 0) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.cyclingclaw_tab_courses), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = onRefresh, enabled = !state.busy && !routeBusy) {
                                Text(stringResource(R.string.cyclingclaw_refresh))
                            }
                        }
                    }
                    if (state.busy && !state.coursesLoaded) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.cyclingclaw_loading))
                            }
                        }
                    } else if (state.coursesLoaded && state.courses.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.cyclingclaw_no_courses),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    } else {
                        items(state.courses, key = { "course-${it.id}" }) { course ->
                            CyclingClawCourseCard(
                                course = course,
                                importing = state.importingCourseId == course.id,
                                enabled = state.importingCourseId == null && !state.busy,
                                onImport = { onImport(course) }
                            )
                        }
                    }
                } else {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.cyclingclaw_tab_routes), Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = onRefreshRoutes, enabled = !routeState.refreshing) {
                                Text(stringResource(R.string.simulated_route_refresh))
                            }
                        }
                    }
                    if (routeState.refreshing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    routeState.error?.let { failure ->
                        item { RouteErrorCard(failure, onDismissRouteError) }
                    }
                    if (routeState.initialized && routeState.remoteRoutes.isEmpty() && !routeState.refreshing) {
                        item {
                            Text(
                                stringResource(R.string.simulated_route_no_remote),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                    items(routeState.remoteRoutes, key = { "route-${it.id}" }) { route ->
                        RemoteRouteRow(
                            route = route,
                            imported = route.id in importedRouteIds,
                            busy = routeState.importingId != null,
                            importing = routeState.importingId == route.id,
                            onImport = { onImportRoute(route.id) }
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun CyclingClawCourseCard(
    course: CyclingClawCourse,
    importing: Boolean,
    enabled: Boolean,
    onImport: () -> Unit
) {
    RideLabCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    course.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOf(course.date, course.time).filter { it.isNotBlank() }.joinToString(" "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                course.durationMinutes?.let { minutes ->
                    Text(
                        stringResource(R.string.workout_duration, minutes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!course.importable) {
                Text(
                    stringResource(R.string.cyclingclaw_no_steps),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                FilledTonalButton(onClick = onImport, enabled = enabled) {
                    if (importing) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.cyclingclaw_importing))
                    } else {
                        Text(stringResource(R.string.cyclingclaw_import))
                    }
                }
            }
        }
    }
}

@Composable
internal fun CyclingClawNoticeDialog(notice: CyclingClawNotice, onDismiss: () -> Unit) {
    val title = when (notice) {
        is CyclingClawNotice.Imported -> R.string.cyclingclaw_imported_title
        is CyclingClawNotice.ImportFailed -> R.string.cyclingclaw_import_failed_title
        is CyclingClawNotice.ProfileSynced -> R.string.cyclingclaw_profile_synced_title
        else -> R.string.cyclingclaw_title
    }
    val text = when (notice) {
        is CyclingClawNotice.Imported ->
            stringResource(R.string.cyclingclaw_imported, notice.name)
        is CyclingClawNotice.ImportFailed ->
            stringResource(
                when (notice.error) {
                    ZwoParseError.INVALID_XML -> R.string.workout_import_failed_xml
                    ZwoParseError.UNSUPPORTED_SPORT -> R.string.workout_import_failed_sport
                    ZwoParseError.NO_VALID_STEPS -> R.string.workout_import_failed_empty
                    ZwoParseError.FILE_TOO_LARGE,
                    ZwoParseError.TOO_MANY_STEPS,
                    ZwoParseError.DURATION_OUT_OF_RANGE -> R.string.workout_import_failed_limits
                    ZwoParseError.INVALID_POWER -> R.string.workout_import_failed_power
                    null -> R.string.workout_import_failed_io
                }
            )
        is CyclingClawNotice.Failure -> when (notice.error) {
            CyclingClawError.URL, CyclingClawError.LOCAL_HTTP ->
                stringResource(R.string.cyclingclaw_error_address)
            CyclingClawError.NETWORK, CyclingClawError.TIMEOUT ->
                stringResource(R.string.cyclingclaw_error_network)
            CyclingClawError.UNAUTHORIZED, CyclingClawError.FORBIDDEN ->
                stringResource(R.string.cyclingclaw_error_auth)
            CyclingClawError.RATE_LIMITED -> stringResource(R.string.cyclingclaw_error_rate)
            CyclingClawError.REJECTED -> stringResource(
                R.string.cyclingclaw_error_rejected,
                notice.detail ?: stringResource(R.string.cyclingclaw_error_unexpected)
            )
            CyclingClawError.RESPONSE, CyclingClawError.TOO_LARGE,
            CyclingClawError.SERVER, CyclingClawError.STORAGE ->
                stringResource(R.string.cyclingclaw_error_unexpected)
        }
        CyclingClawNotice.InputRequired -> stringResource(R.string.cyclingclaw_error_input)
        is CyclingClawNotice.ProfileSynced -> {
            val lines = mutableListOf<String>()
            notice.ftp?.let { lines += stringResource(R.string.cyclingclaw_profile_synced_ftp, it) }
            notice.weightKg?.let {
                lines += stringResource(R.string.cyclingclaw_profile_synced_weight, it)
            }
            if (lines.isEmpty()) stringResource(R.string.cyclingclaw_profile_synced_none)
            else lines.joinToString("\n")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.erg_confirm)) }
        }
    )
}
