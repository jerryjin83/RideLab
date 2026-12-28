package com.isaac.ridelab.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isaac.ridelab.R
import com.isaac.ridelab.ble.diagnostics.DeviceDiagnosticsEntry
import com.isaac.ridelab.ble.diagnostics.DeviceDiagnosticsLog
import com.isaac.ridelab.ui.theme.RideLabTopBar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val rawTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

/**
 * Settings-only live view of the same events written by DeviceDiagnosticsLog.
 * The file remains the complete record; this view keeps the newest 500 entries.
 */
@Composable
internal fun RawDataScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val live by DeviceDiagnosticsLog.entries.collectAsState()
    var paused by rememberSaveable { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<DeviceDiagnosticsEntry>>(emptyList()) }
    val shown = if (paused) frozen else live

    BackHandler(onBack = onBack)
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            RideLabTopBar(
                title = {
                    Text(stringResource(R.string.raw_data_row_title), fontWeight = FontWeight.Bold)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    TextButton(onClick = {
                        if (paused) paused = false
                        else {
                            frozen = live
                            paused = true
                        }
                    }) {
                        Text(stringResource(if (paused) R.string.raw_data_resume else R.string.raw_data_pause))
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            Text(
                stringResource(R.string.raw_data_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.raw_data_count, shown.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(if (paused) R.string.raw_data_paused else R.string.raw_data_live),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (paused) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(4.dp))
            if (shown.isEmpty()) {
                Text(
                    stringResource(R.string.raw_data_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
                ) {
                    items(shown.asReversed(), key = { it.sequence }) { entry ->
                        RawDataEntryRow(entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun RawDataEntryRow(entry: DeviceDiagnosticsEntry) {
    val categoryColor = when (entry.category) {
        "PACKET" -> MaterialTheme.colorScheme.primary
        "GATT", "SCAN", "DEVICE" -> MaterialTheme.colorScheme.secondary
        "FTMS", "FEC", "CAPABILITY", "TARGET", "SIMULATION" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 36.dp)
            .padding(horizontal = 16.dp, vertical = 5.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(
                Instant.ofEpochMilli(entry.timestampMillis).atZone(ZoneId.systemDefault())
                    .format(rawTimeFormat),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                entry.category,
                style = MaterialTheme.typography.labelSmall,
                color = categoryColor,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
            )
        }
        Text(
            entry.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}
