package com.isaac.ridelab.ui.settings

import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import com.isaac.ridelab.ui.theme.LocalRideDisplayProfile
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.RideLabTopBar
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.locale.AppLocale
import com.isaac.ridelab.locale.AppLanguage
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.Role
import com.isaac.ridelab.ui.screen.*
import com.isaac.ridelab.ui.shared.BackgroundRecordingProtection
import com.isaac.ridelab.ui.shared.OverlayControl
import com.isaac.ridelab.ui.shared.rememberBatteryOptimizationExemption
import com.isaac.ridelab.data.model.ThemeMode
import com.isaac.ridelab.data.model.ThemePalette
import com.isaac.ridelab.data.model.SamplingRate
import com.isaac.ridelab.ui.theme.SettingRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDestination(ui: SettingsUiState, actions: SettingsActions, modifier: Modifier,
    extras: @Composable () -> Unit = {}) {
    val state = ui.profile
    val save = actions.saveFtp
    val saveWeight = actions.saveWeight
    val language = actions.language
    var showRawData by rememberSaveable { mutableStateOf(false) }
    var editLanguage by rememberSaveable { mutableStateOf(false) }
    var editAppearance by rememberSaveable { mutableStateOf(false) }
    var editSampling by rememberSaveable { mutableStateOf(false) }
    if (editLanguage) AlertDialog(onDismissRequest = { editLanguage = false },
        title = { Text(stringResource(R.string.ui_language), fontWeight = FontWeight.SemiBold) },
        text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AppLanguage.entries.forEach { option ->
                LanguageOption(languageTitle(option), ui.language == option) {
                    language(option.tag); editLanguage = false
                }
            }
        } },
        confirmButton = { SettingsDialogAction(R.string.erg_confirm) { editLanguage = false } })
    if (editAppearance) AlertDialog(onDismissRequest = { editAppearance = false },
        title = { Text(stringResource(R.string.appearance_title), fontWeight = FontWeight.SemiBold) },
        text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            AppearanceControls(ui.appearance, actions.appearance)
        } },
        confirmButton = { SettingsDialogAction(R.string.erg_confirm) { editAppearance = false } })

    if (editSampling) AlertDialog(onDismissRequest = { editSampling = false },
        title = { Text(stringResource(R.string.sampling_frequency), fontWeight = FontWeight.SemiBold) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sampling_frequency_help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (hz in SamplingRate.MIN_HZ..SamplingRate.MAX_HZ) {
                SamplingOption(stringResource(R.string.sampling_hz_value, hz), ui.samplingHz == hz) {
                    actions.samplingFrequency(hz); editSampling = false
                }
            }
        } },
        confirmButton = { SettingsDialogAction(R.string.erg_confirm) { editSampling = false } })

    var editWeight by rememberSaveable { mutableStateOf(false) }
    if (editWeight) WeightDialog(state, { value -> saveWeight(value) { editWeight = false } }, { editWeight = false })
    var edit by rememberSaveable { mutableStateOf(false) }
    if (edit) SettingsScreen(state, { save(it) { edit = false } }, { edit = false })

    val batteryContext = LocalContext.current
    val batteryExemption = rememberBatteryOptimizationExemption()
    val oplusDevice = BackgroundRecordingProtection.isOplusDevice()

    val themeName = stringResource(when (ui.appearance.theme) {
        ThemePalette.MINT -> R.string.theme_mint
        ThemePalette.BLUE -> R.string.theme_blue
        ThemePalette.VIOLET -> R.string.theme_violet
        ThemePalette.AMBER -> R.string.theme_amber
        ThemePalette.ROSE -> R.string.theme_rose
    })
    val modeName = stringResource(when (ui.appearance.mode) {
        ThemeMode.LIGHT -> R.string.theme_mode_light
        ThemeMode.DARK -> R.string.theme_mode_dark
        ThemeMode.SYSTEM -> R.string.theme_mode_system
    })

    if (showRawData) {
        RawDataScreen(onBack = { showRawData = false }, modifier = modifier)
        return
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            RideLabTopBar(
                title = { Text(stringResource(R.string.ftp_settings), fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                SettingsSection(R.string.ui_profile, padded = false) {
                    SettingRow(stringResource(R.string.ftp_label), state.ftp?.let { stringResource(R.string.power_value, it) }
                        ?: stringResource(R.string.history_no_data), { edit = true })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
                    SettingRow(stringResource(R.string.body_weight), state.weightKg?.let { stringResource(R.string.weight_value, it) }
                        ?: stringResource(R.string.history_no_data), { editWeight = true })
                    if (state.failed) Text(stringResource(R.string.ftp_error), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
            item {
                SettingsSection(R.string.ui_overlay, padded = true) {
                    OverlayControl(ui.overlay, ui.overlayAvailable, actions.enableOverlay, actions.disableOverlay, ui.overlayPreferences, actions.saveOverlay)
                }
            }
            item {
                SettingsSection(R.string.ui_appearance_language, padded = false) {
                    SettingRow(stringResource(R.string.appearance_theme), "$themeName · $modeName", { editAppearance = true })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
                    SettingRow(stringResource(R.string.ui_language), stringResource(languageTitle(ui.language)),
                        { editLanguage = true })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    val inkModeEnabled = LocalRideDisplayProfile.current.isEInk
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .then(if (inkModeEnabled) Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline,
                                RoundedCornerShape(4.dp)) else Modifier)
                            .toggleable(
                                value = inkModeEnabled,
                                role = Role.Switch,
                                onValueChange = { actions.appearance(AppearanceAction.InkMode(it)) },
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.ink_mode_title), style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.ink_mode_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = inkModeEnabled, onCheckedChange = null)
                    }
                }
            }
            item {
                SettingsSection(R.string.diagnostics_section_title, padded = false) {
                    SettingRow(stringResource(R.string.raw_data_row_title),
                        stringResource(R.string.raw_data_open), { showRawData = true })
                }
            }
            item {
                SettingsSection(R.string.sampling_section_title, padded = false) {
                    SettingRow(stringResource(R.string.sampling_frequency),
                        stringResource(R.string.sampling_hz_value, ui.samplingHz), { editSampling = true })
                    Text(stringResource(R.string.sampling_frequency_help),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
            }
            if (oplusDevice) {
                item {
                    SettingsSection(R.string.background_recording_section, padded = false) {
                        SettingRow(
                            stringResource(R.string.background_recording_row),
                            stringResource(if (batteryExemption) R.string.background_recording_allowed
                            else R.string.background_recording_denied),
                        ) {
                            if (!batteryExemption) {
                                BackgroundRecordingProtection.requestExemption(batteryContext)
                            }
                        }
                        if (!batteryExemption) {
                            Text(stringResource(R.string.background_recording_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                        }
                    }
                }
            }
            item {
                SettingsSection(R.string.ui_data_management, padded = false) {
                    extras()
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

private fun languageTitle(language: AppLanguage): Int = when (language) {
    AppLanguage.SYSTEM -> R.string.language_system
    AppLanguage.CHINESE -> R.string.language_chinese
    AppLanguage.ENGLISH -> R.string.language_english
    AppLanguage.JAPANESE -> R.string.language_japanese
    AppLanguage.TRADITIONAL_CHINESE -> R.string.language_traditional
    AppLanguage.SPANISH -> R.string.language_spanish
    AppLanguage.PORTUGUESE -> R.string.language_portuguese
    AppLanguage.FRENCH -> R.string.language_french
}

@Composable
private fun SettingsSection(title: Int, padded: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        RideLabCard(
            Modifier.fillMaxWidth(),
            contentPadding = if (padded) PaddingValues(16.dp) else PaddingValues(vertical = 4.dp)
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun LanguageOption(label: Int, selected: Boolean, onClick: () -> Unit) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val color by animateColorAsState(
        if (eInk) Color.White else if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .08f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = if (eInk) snap() else androidx.compose.animation.core.tween(), label = "LanguageSelection")
    Surface(
        shape = if (eInk) RoundedCornerShape(4.dp) else RoundedCornerShape(12.dp),
        color = color,
        border = if (eInk) BorderStroke(2.dp, Color.Black) else null,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            RadioButton(selected, onClick = null)
        }
    }
}


@Composable
private fun SamplingOption(label: String, selected: Boolean, onClick: () -> Unit) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val color by animateColorAsState(
        if (eInk) Color.White else if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .08f)
        else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = if (eInk) snap() else androidx.compose.animation.core.tween(), label = "SamplingSelection")
    Surface(
        shape = if (eInk) RoundedCornerShape(4.dp) else RoundedCornerShape(12.dp),
        color = color,
        border = if (eInk) BorderStroke(2.dp, Color.Black) else null,
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            RadioButton(selected, onClick = null)
        }
    }

}

@Composable
private fun SettingsDialogAction(label: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(stringResource(label)) }
}
