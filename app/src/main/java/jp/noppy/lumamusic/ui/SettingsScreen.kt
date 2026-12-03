package jp.noppy.lumamusic.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.AppLanguage
import jp.noppy.lumamusic.BuildConfig
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.OutputMode
import jp.noppy.lumamusic.core.dsp.SoundMode
import jp.noppy.lumamusic.data.MusicFolder
import jp.noppy.lumamusic.data.Preferences
import jp.noppy.lumamusic.ui.audio.displayName
import jp.noppy.lumamusic.update.CheckPhase

private enum class SettingsPicker { Language, Appearance, Glass, PlaybackMethod }

private val appearanceOptions = listOf(
    "system" to R.string.settings_theme_auto,
    "dark" to R.string.settings_theme_dark,
    "light" to R.string.settings_theme_light,
)

private val playbackOptions = listOf(
    OutputMode.STANDARD to R.string.settings_mode_standard,
    OutputMode.USB_HIGH_QUALITY to R.string.settings_mode_usb,
    OutputMode.BIT_PERFECT to R.string.settings_mode_bit_perfect,
)

@Composable
fun SettingsScreen(
    vm: LumaViewModel,
    prefs: Preferences,
    folders: List<MusicFolder>,
    addFolder: () -> Unit,
    output: () -> Unit,
    sound: () -> Unit = {},
    updates: () -> Unit = {},
    close: () -> Unit = {},
    sleepTimer: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val selectedLanguage = AppLanguage.read(context)
    val update by vm.updates.state.collectAsStateWithLifecycle()
    val soundConfig by vm.settings.soundSettings.collectAsStateWithLifecycle(initialValue = null)
    val outputState by vm.output.collectAsStateWithLifecycle()
    val timer by vm.playback.sleepTimer.collectAsStateWithLifecycle()
    var picker by rememberSaveable { mutableStateOf<SettingsPicker?>(null) }
    var volumeWarning by rememberSaveable { mutableStateOf(false) }
    val selectedGlass = GlassQuality.entries.firstOrNull { it.name == prefs.glassQuality } ?: GlassQuality.HIGH
    val selectedAppearance = appearanceOptions.firstOrNull { it.first == prefs.theme } ?: appearanceOptions.first()
    val soundMode = when (soundConfig?.mode) {
        SoundMode.ENHANCE -> stringResource(R.string.sound_mode_enhance_name)
        SoundMode.DIRECT -> stringResource(R.string.sound_mode_direct_name)
        null -> null
    }
    val selectedPlaybackLabel = playbackOptions.first { it.first == prefs.mode }.second
    val usbModeWithBreaks = stringResource(R.string.crafted_settings_usb_mode_wrap)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CraftedPageHeader(stringResource(R.string.settings_title), close)
        CraftedGroup {
            val updateSummary = when {
                update.candidate != null -> stringResource(R.string.crafted_update_available)
                update.check == CheckPhase.UpToDate -> stringResource(R.string.crafted_update_up_to_date)
                else -> null
            }
            CraftedRow(
                stringResource(R.string.update_title), value = updateSummary,
                icon = Icons.Rounded.SystemUpdate, onClick = updates,
                titleWithBreaks = stringResource(R.string.crafted_settings_update_wrap),
            )
        }
        CraftedGroup(stringResource(R.string.crafted_general_settings)) {
            CraftedRow(
                stringResource(R.string.language_title), value = stringResource(selectedLanguage.label),
                icon = Icons.Rounded.Language, enabled = activity != null,
                onClick = { picker = SettingsPicker.Language },
                titleWithBreaks = stringResource(R.string.crafted_settings_language_wrap),
            )
            CraftedDivider()
            CraftedRow(
                stringResource(R.string.sleep_timer_title), value = sleepTimerSummary(timer),
                icon = Icons.Rounded.Timer, onClick = sleepTimer,
                titleWithBreaks = stringResource(R.string.crafted_settings_sleep_timer_wrap),
            )
        }
        CraftedGroup(stringResource(R.string.settings_sound)) {
            CraftedRow(
                stringResource(R.string.crafted_settings_sound_mode), value = soundMode,
                icon = Icons.Rounded.Equalizer, onClick = sound,
                titleWithBreaks = stringResource(R.string.crafted_settings_sound_mode_wrap),
            )
            CraftedDivider()
            CraftedRow(
                stringResource(R.string.settings_switch_output),
                subtitle = stringResource(R.string.settings_audio_output),
                value = outputState.actual?.displayName() ?: stringResource(R.string.audio_output_unconfirmed),
                icon = Icons.Rounded.SpeakerGroup, onClick = output,
                titleWithBreaks = stringResource(R.string.crafted_settings_switch_output_wrap),
            )
            CraftedDivider()
            CraftedRow(
                stringResource(R.string.audio_output_playback_method),
                value = stringResource(selectedPlaybackLabel),
                icon = Icons.Rounded.Tune, onClick = { picker = SettingsPicker.PlaybackMethod },
                valueWithBreaks = usbModeWithBreaks.takeIf { selectedPlaybackLabel == R.string.settings_mode_usb },
            )
        }
        CraftedGroup(stringResource(R.string.settings_appearance)) {
            CraftedRow(
                stringResource(R.string.crafted_color_scheme), value = stringResource(selectedAppearance.second),
                icon = Icons.Rounded.Brightness6, onClick = { picker = SettingsPicker.Appearance },
            )
            CraftedDivider()
            CraftedRow(
                stringResource(R.string.settings_glass_quality), value = stringResource(selectedGlass.label),
                icon = Icons.Rounded.Layers, onClick = { picker = SettingsPicker.Glass },
                titleWithBreaks = stringResource(R.string.crafted_settings_glass_quality_wrap),
            )
            CraftedDivider()
            LauncherIconPicker()
            CraftedDivider()
            CraftedSwitchRow(stringResource(R.string.settings_show_player_volume_bar), prefs.showPlayerVolumeBar) {
                vm.action { vm.settings.boolean("showPlayerVolumeBar", it) }
            }
            CraftedDivider()
            CraftedSwitchRow(stringResource(R.string.settings_reduce_motion), prefs.reducedMotion) {
                vm.action { vm.settings.boolean("motion", it) }
            }
        }
        CraftedGroup(stringResource(R.string.settings_folders)) {
            folders.forEach { folder ->
                CraftedRow(
                    folder.name, subtitle = folder.error, icon = Icons.Rounded.Folder,
                    trailing = {
                        CraftedIconButton(Icons.Rounded.RemoveCircleOutline, stringResource(R.string.settings_remove_folder), { vm.removeFolder(folder) }, error = true)
                    },
                )
                CraftedDivider()
            }
            FlowRow(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CraftedButton(stringResource(R.string.common_add), addFolder)
                CraftedButton(stringResource(R.string.settings_rescan), { vm.rescan() })
            }
        }
        StandbySettings(vm, prefs)
        CraftedGroup(stringResource(R.string.settings_system)) {
            CraftedRow(
                stringResource(R.string.settings_background_open),
                subtitle = stringResource(R.string.settings_background_help),
                icon = Icons.Rounded.Info,
                onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) },
            )
            CraftedDivider()
            CraftedNote(stringResource(R.string.settings_media_session), Modifier.padding(16.dp))
        }
        CraftedGroup(stringResource(R.string.crafted_app_information)) {
            CraftedRow(stringResource(R.string.app_name), value = BuildConfig.VERSION_NAME)
        }
    }

    val dismiss = { picker = null }
    when (picker) {
        SettingsPicker.Language -> if (activity != null) {
            ChoiceSheet(stringResource(R.string.language_title), dismiss) {
                AppLanguage.entries.forEachIndexed { index, language ->
                    if (index > 0) CraftedDivider()
                    CraftedCheckRow(stringResource(language.label), selectedLanguage == language, {
                        dismiss()
                        AppLanguage.apply(activity, language)
                    })
                }
            }
        }
        SettingsPicker.Appearance -> ChoiceSheet(stringResource(R.string.crafted_color_scheme), dismiss) {
            appearanceOptions.forEachIndexed { index, (key, label) ->
                if (index > 0) CraftedDivider()
                CraftedCheckRow(stringResource(label), prefs.theme == key, {
                    dismiss()
                    vm.action { vm.settings.text("theme", key) }
                })
            }
        }
        SettingsPicker.Glass -> CraftedSheet(stringResource(R.string.settings_glass_quality), dismiss) {
            CraftedGroup(modifier = Modifier.selectableGroup()) {
                GlassQuality.entries.forEachIndexed { index, quality ->
                    if (index > 0) CraftedDivider()
                    CraftedCheckRow(stringResource(quality.label), prefs.glassQuality == quality.name, {
                        dismiss()
                        vm.action { vm.settings.text("glassQuality", quality.name) }
                    })
                }
            }
            GlassSettingsNotes(prefs)
        }
        SettingsPicker.PlaybackMethod -> CraftedSheet(stringResource(R.string.audio_output_playback_method), dismiss) {
            CraftedGroup(modifier = Modifier.selectableGroup()) {
                playbackOptions.forEachIndexed { index, (mode, label) ->
                    if (index > 0) CraftedDivider()
                    CraftedCheckRow(
                        stringResource(label), selected = prefs.mode == mode,
                        onClick = {
                            dismiss()
                            if (mode == OutputMode.BIT_PERFECT) volumeWarning = true else vm.mode(mode)
                        },
                        titleWithBreaks = usbModeWithBreaks.takeIf { mode == OutputMode.USB_HIGH_QUALITY },
                    )
                }
            }
            CraftedNote(stringResource(R.string.settings_mode_fallback))
        }
        null -> Unit
    }
    if (volumeWarning) {
        CraftedDialog(
            stringResource(R.string.settings_volume_warning), { volumeWarning = false },
            stringResource(R.string.settings_bit_perfect_confirm), { vm.mode(OutputMode.BIT_PERFECT); volumeWarning = false },
            dismissLabel = stringResource(R.string.common_cancel),
        ) {
            Text(stringResource(R.string.settings_bit_perfect_warning))
        }
    }
}

@Composable
private fun ChoiceSheet(title: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    CraftedSheet(title, dismiss) { CraftedGroup(modifier = Modifier.selectableGroup(), content = content) }
}

@Composable
private fun GlassSettingsNotes(prefs: Preferences) {
    val quality = LocalGlassQuality.current
    CraftedNote(stringResource(R.string.settings_glass_help))
    val limitation = when {
        Build.VERSION.SDK_INT < 31 -> R.string.settings_glass_legacy
        Build.VERSION.SDK_INT < 33 -> R.string.settings_glass_blur
        quality == GlassQuality.OFF && prefs.glassQuality != GlassQuality.OFF.name -> R.string.settings_glass_contrast
        else -> null
    }
    if (limitation != null) CraftedNote(stringResource(limitation))
    if (quality.name != prefs.glassQuality) {
        CraftedNote(stringResource(R.string.settings_glass_current, stringResource(quality.label)))
    }
}

@Composable
private fun StandbySettings(vm: LumaViewModel, prefs: Preferences) {
    CraftedGroup(stringResource(R.string.settings_standby)) {
        val switches = listOf(
            Triple(R.string.settings_standby_awake, prefs.keepAwake, "awake"),
            Triple(R.string.settings_standby_dim, prefs.dimAfter, "dim"),
            Triple(R.string.settings_standby_dark, prefs.darkStandby, "night"),
            Triple(R.string.settings_standby_clock, prefs.clock, "clock"),
            Triple(R.string.settings_standby_lyrics, prefs.standbyLyrics, "standbyLyrics"),
            Triple(R.string.standby_fixed_brightness, prefs.standbyFixedBrightness, "standbyFixedBrightness"),
        )
        switches.forEachIndexed { index, (label, enabled, key) ->
            if (index > 0) CraftedDivider()
            CraftedSwitchRow(stringResource(label), enabled) { vm.action { vm.settings.boolean(key, it) } }
        }
        if (prefs.standbyFixedBrightness) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                val label = stringResource(R.string.settings_standby_brightness)
                CraftedNote(label)
                LumaSlider(
                    prefs.brightness, { vm.action { vm.settings.number("brightness", it) } },
                    range = .02f..1f, label = label, showThumb = true,
                )
            }
        }
        CraftedNote(stringResource(R.string.settings_standby_help), Modifier.padding(16.dp))
    }
}
