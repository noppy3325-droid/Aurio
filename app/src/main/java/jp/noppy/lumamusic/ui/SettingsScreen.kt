package jp.noppy.lumamusic.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role

import androidx.compose.ui.unit.dp

import jp.noppy.lumamusic.core.OutputMode
import jp.noppy.lumamusic.data.*
import jp.noppy.lumamusic.AppLanguage
import jp.noppy.lumamusic.BuildConfig
import jp.noppy.lumamusic.R

@Composable fun SettingsScreen(vm: LumaViewModel, prefs: Preferences, folders: List<MusicFolder>, addFolder: () -> Unit, output: () -> Unit, sound: () -> Unit = {}, updates: () -> Unit = {}, close: () -> Unit = {}, sleepTimer: () -> Unit = {}) {
    val context = LocalContext.current
    var warning by remember { mutableStateOf(false) }
    val version = BuildConfig.VERSION_NAME
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(close) { Icon(Icons.Rounded.ArrowBack, stringResource(R.string.settings_back)) }; Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineLarge) }
        SettingsGroup {
            TextButton(updates) {
                Icon(Icons.Rounded.SystemUpdate, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.update_title))
            }
        }
        LanguageSettings()
        SettingsGroup {
            TextButton(sleepTimer) {
                Icon(Icons.Rounded.Timer, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sleep_timer_title))
            }
        }
        SettingsGroup { Text(stringResource(R.string.settings_sound), style = MaterialTheme.typography.titleLarge); TextButton(sound) { Icon(Icons.Rounded.Equalizer, null); Spacer(Modifier.width(8.dp)); Text("Aurio Enhance / Direct") }; Text(stringResource(R.string.settings_sound_description), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        SettingsGroup { Text(stringResource(R.string.settings_audio_output), style = MaterialTheme.typography.titleLarge); TextButton(output) { Icon(Icons.Rounded.SpeakerGroup, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.settings_switch_output)) }
            listOf(OutputMode.STANDARD to R.string.settings_mode_standard, OutputMode.USB_HIGH_QUALITY to R.string.settings_mode_usb, OutputMode.BIT_PERFECT to R.string.settings_mode_bit_perfect).forEach { (mode, title) ->
                Row(Modifier.fillMaxWidth().clickable { if (mode == OutputMode.BIT_PERFECT) warning = true else vm.mode(mode) }, verticalAlignment = Alignment.CenterVertically) { RadioButton(prefs.mode == mode, { if (mode == OutputMode.BIT_PERFECT) warning = true else vm.mode(mode) }); Text(stringResource(title)) }
            }
            Text(stringResource(R.string.settings_mode_fallback), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup { Text(stringResource(R.string.settings_folders), style = MaterialTheme.typography.titleLarge)
            folders.forEach { folder -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(folder.name); folder.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }; IconButton({ vm.removeFolder(folder) }) { Icon(Icons.Rounded.RemoveCircleOutline, stringResource(R.string.settings_remove_folder)) } } }
            Row { TextButton(addFolder) { Text(stringResource(R.string.common_add)) }; TextButton({ vm.rescan() }) { Text(stringResource(R.string.settings_rescan)) } }
        }
        SettingsGroup { Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleLarge)
            Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("system" to R.string.settings_theme_auto, "dark" to R.string.settings_theme_dark, "light" to R.string.settings_theme_light).forEach { (key, label) -> FilterChip(prefs.theme == key, { vm.action { vm.settings.text("theme", key) } }, label = { Text(stringResource(label)) }, border = null, shape = LumaShapes.Pill, modifier = Modifier.padding(end = 6.dp)) } }
            LauncherIconPicker()
            Text(stringResource(R.string.settings_glass_quality), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState())) { GlassQuality.entries.forEach { quality -> FilterChip(prefs.glassQuality == quality.name, { vm.action { vm.settings.text("glassQuality", quality.name) } }, label = { Text(stringResource(quality.label)) }, border = null, shape = LumaShapes.Pill, modifier = Modifier.padding(end = 6.dp)) } }
            Text(stringResource(R.string.settings_glass_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (android.os.Build.VERSION.SDK_INT < 31) Text(stringResource(R.string.settings_glass_legacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (android.os.Build.VERSION.SDK_INT < 33) Text(stringResource(R.string.settings_glass_blur), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (LocalGlassQuality.current == GlassQuality.OFF && prefs.glassQuality != GlassQuality.OFF.name) Text(stringResource(R.string.settings_glass_contrast), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (LocalGlassQuality.current.name != prefs.glassQuality) Text(stringResource(R.string.settings_glass_current, stringResource(LocalGlassQuality.current.label)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ToggleRow(stringResource(R.string.settings_reduce_motion), prefs.reducedMotion) { vm.action { vm.settings.boolean("motion", it) } }
        }
        SettingsGroup { Text(stringResource(R.string.settings_standby), style = MaterialTheme.typography.titleLarge)
            ToggleRow(stringResource(R.string.settings_standby_awake), prefs.keepAwake) { vm.action { vm.settings.boolean("awake", it) } }
            ToggleRow(stringResource(R.string.settings_standby_dim), prefs.dimAfter) { vm.action { vm.settings.boolean("dim", it) } }
            ToggleRow(stringResource(R.string.settings_standby_dark), prefs.darkStandby) { vm.action { vm.settings.boolean("night", it) } }
            ToggleRow(stringResource(R.string.settings_standby_clock), prefs.clock) { vm.action { vm.settings.boolean("clock", it) } }
            ToggleRow(stringResource(R.string.settings_standby_lyrics), prefs.standbyLyrics) { vm.action { vm.settings.boolean("standbyLyrics", it) } }
            ToggleRow(stringResource(R.string.standby_fixed_brightness), prefs.standbyFixedBrightness) {
                vm.action { vm.settings.boolean("standbyFixedBrightness", it) }
            }
            if (prefs.standbyFixedBrightness) {
                Text(stringResource(R.string.settings_standby_brightness))
                LumaSlider(prefs.brightness, { vm.action { vm.settings.number("brightness", it) } },
                    range = .02f..1f, label = stringResource(R.string.settings_standby_brightness))
            }
            Text(stringResource(R.string.settings_standby_help), style = MaterialTheme.typography.bodySmall)
        }
        SettingsGroup { Text(stringResource(R.string.settings_system), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.settings_media_session), style = MaterialTheme.typography.bodySmall)
            TextButton({ context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text(stringResource(R.string.settings_background_open)) }
            Text(stringResource(R.string.settings_background_help), style = MaterialTheme.typography.bodySmall)
        }
        Text("Aurio $version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (warning) AlertDialog(onDismissRequest = { warning = false }, title = { Text(stringResource(R.string.settings_volume_warning)) }, text = { Text(stringResource(R.string.settings_bit_perfect_warning)) }, confirmButton = { TextButton({ vm.mode(OutputMode.BIT_PERFECT); warning = false }) { Text(stringResource(R.string.settings_bit_perfect_confirm)) } }, dismissButton = { TextButton({ warning = false }) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
private fun LanguageSettings() {
    val activity = LocalActivity.current ?: return
    val selected = AppLanguage.read(activity)
    SettingsGroup {
        Text(stringResource(R.string.language_title), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.selectableGroup()) {
            AppLanguage.entries.forEach { language ->
                val active = selected == language
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(active, role = Role.RadioButton) { AppLanguage.apply(activity, language) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(active, onClick = null, modifier = Modifier.padding(12.dp))
                    Text(stringResource(language.label))
                }
            }
        }
    }
}

@Composable private fun ToggleRow(label: String, selected: Boolean, onChange: (Boolean) -> Unit) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(selected, onChange) } }
