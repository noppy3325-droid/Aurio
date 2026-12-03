package jp.noppy.lumamusic.ui.audio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.LumaApp
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.audio.AnalysisRepository
import jp.noppy.lumamusic.audio.DspRuntime
import jp.noppy.lumamusic.core.dsp.*
import jp.noppy.lumamusic.data.applyTo
import jp.noppy.lumamusic.data.toDspPreset
import jp.noppy.lumamusic.ui.*
import kotlin.math.roundToInt

@Composable
fun SoundSettingsScreen(vm: LumaViewModel, onOutput: () -> Unit, onClose: () -> Unit) {
    val app = LocalContext.current.applicationContext as LumaApp
    val saved by vm.settings.soundSettings.collectAsStateWithLifecycle(DspConfig())
    var draft by remember { mutableStateOf<DspConfig?>(null) }
    val config = draft ?: saved
    LaunchedEffect(saved) { if (draft == saved) draft = null }
    val status by DspRuntime.state.collectAsStateWithLifecycle()
    val output by vm.output.collectAsStateWithLifecycle()
    val playback by vm.playbackSummary.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val presets by remember(vm) { vm.library.dao.presets() }.collectAsStateWithLifecycle(emptyList())
    val repository = remember(app, vm) { AnalysisRepository(app, vm.library.dao) }
    var presetName by remember { mutableStateOf("") }
    var analyzing by remember { mutableStateOf(false) }
    val active = config.mode == SoundMode.ENHANCE
    val canEdit = active && status.error == null
    val track = tracks.firstOrNull { it.uri == playback.mediaId }

    fun save(next: DspConfig) {
        val safe = next.safe()
        if (safe == config) return
        draft = safe
        vm.action {
            try {
                vm.settings.saveSound(safe)
            } catch (error: Exception) {
                if (draft == safe) draft = null
                throw error
            }
        }
    }

    fun analyze(force: Boolean = false, album: Boolean = false) {
        val current = track ?: return
        analyzing = true
        vm.action {
            try {
                if (album) {
                    tracks.filter { it.album == current.album && it.albumArtist.ifBlank { it.artist } == current.albumArtist.ifBlank { current.artist } }
                        .forEach { repository.analyze(it) }
                }
                repository.analyze(current, force)
            } finally {
                analyzing = false
            }
        }
    }

    val profile = DspRuntime.snapshot.get().analysis
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            CraftedPageHeader(stringResource(R.string.player_sound), onClose, stringResource(R.string.common_close))
        }
        item {
            SoundCard(null) {
                ChoiceStrip {
                    CraftedChoiceChip(stringResource(R.string.sound_mode_direct_name), selected = !active) { save(config.copy(mode = SoundMode.DIRECT)) }
                    CraftedChoiceChip(stringResource(R.string.sound_mode_enhance_name), selected = active) { save(config.copy(mode = SoundMode.ENHANCE)) }
                }
                CraftedNote(stringResource(if (active) R.string.sound_enhance_description else R.string.sound_direct_description))
            }
        }
        item {
            CraftedGroup {
                CraftedRow(
                    stringResource(R.string.audio_output_change),
                    value = output.actual?.displayName() ?: stringResource(R.string.audio_output_unconfirmed),
                    icon = Icons.Rounded.SpeakerGroup, onClick = onOutput,
                )
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_dsp_status)) {
                val error = status.error
                Text(when {
                    error != null -> stringResource(error)
                    status.sampleRate == null -> stringResource(R.string.sound_dsp_waiting)
                    !active && status.applied -> stringResource(R.string.sound_dsp_switch_direct)
                    !active -> stringResource(R.string.sound_dsp_direct_off)
                    status.transitioning || !status.applied -> stringResource(R.string.sound_dsp_switch_enhance)
                    else -> stringResource(R.string.sound_dsp_enhancing)
                })
                val unknownFormat = stringResource(R.string.sound_dsp_unknown_format)
                CraftedNote(stringResource(
                    R.string.sound_dsp_input_format,
                    status.sampleRate?.let { "${it / 1000.0} kHz" } ?: unknownFormat,
                    status.channels?.let { "$it ch" } ?: unknownFormat,
                ))
                if (active && status.applied) {
                    CraftedNote(stringResource(R.string.sound_input_gain, "%.1f".format(status.gainDb)))
                }
                val bitPerfect = stringResource(if (active || status.applied) R.string.sound_dsp_not_bit_perfect else output.bitPerfect)
                CraftedNote(stringResource(R.string.sound_dsp_bit_perfect, bitPerfect))
                CraftedNote(stringResource(R.string.sound_dsp_format_note))
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_eq_bands)) {
                SoundResponseGraph(if (status.error == null) config else config.copy(mode = SoundMode.DIRECT), status.sampleRate, profile)
                SoundSwitch("EQ", config.eqEnabled, canEdit) { save(config.copy(eqEnabled = it)) }
                CraftedButton(stringResource(R.string.sound_tone_reset), {
                    save(config.copy(bands = FACTORY_PRESETS.getValue("フラット"), preampDb = 0f, filters = DspFilters(), preset = "フラット"))
                }, enabled = canEdit)
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_filters_title)) {
                SoundFilterControls(config.filters, status.sampleRate, canEdit) {
                    save(config.copy(filters = it, preset = "カスタム"))
                }
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_comparison_title)) {
                SoundSlider(
                    stringResource(R.string.sound_comparison_trim), config.comparisonTrimDb, DspConfig.COMPARISON_TRIM_RANGE,
                    canEdit, "%.1f dB".format(config.comparisonTrimDb),
                ) { save(config.copy(comparisonTrimDb = it)) }
                CraftedNote(stringResource(R.string.sound_comparison_help))
            }
        }
        items(EQ_FREQUENCIES.indices.toList(), key = { "eq$it" }) { index ->
            SoundCard(null) {
                val frequency = EQ_FREQUENCIES[index]
                val supported = frequency < (status.sampleRate ?: 48000) * .48
                val label = if (frequency < 1000) "${frequency.toInt()} Hz" else "${(frequency / 1000).toInt()} kHz"
                SoundSlider(
                    label, config.bands[index], -12f..12f,
                    canEdit && config.eqEnabled && supported, "%.1f dB".format(config.bands[index]),
                ) { value ->
                    val bands = config.bands.toMutableList().also { it[index] = value }
                    save(config.copy(bands = bands, preset = "カスタム"))
                }
                if (!supported) CraftedNote(stringResource(R.string.sound_eq_band_bypassed))
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_presets)) {
                ChoiceStrip {
                    FACTORY_PRESETS.forEach { (name, bands) ->
                        CraftedChoiceChip(factoryPresetLabel(name), selected = config.preset == name, enabled = canEdit) {
                            save(config.copy(bands = bands, preampDb = 0f, filters = DspFilters(), preset = name))
                        }
                    }
                }
                presets.forEach { preset ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CraftedButton(preset.name, { save(preset.applyTo(config)) }, Modifier.weight(1f), enabled = canEdit)
                        CraftedButton(stringResource(R.string.sound_preset_delete),
                            { vm.action { vm.library.dao.deletePreset(preset.name) } }, enabled = canEdit, destructive = true)
                    }
                }
                CraftedInput(
                    presetName, { presetName = it.take(40) }, stringResource(R.string.sound_preset_name),
                    modifier = Modifier.fillMaxWidth(), enabled = canEdit,
                )
                CraftedButton(
                    stringResource(R.string.sound_preset_save),
                    {
                        val preset = config.toDspPreset(presetName.trim())
                        vm.action { vm.library.dao.upsertPreset(preset) }
                        save(config.copy(preset = preset.name))
                    },
                    enabled = canEdit && presetName.isNotBlank() && presetName.trim() !in FACTORY_PRESETS,
                )
                SoundSlider(stringResource(R.string.sound_preamp), config.preampDb, -12f..6f, canEdit, "%.1f dB".format(config.preampDb)) {
                    save(config.copy(preampDb = it, preset = "カスタム"))
                }
                CraftedNote(stringResource(R.string.sound_preamp_help))
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_mode_auto_name)) {
                SoundSwitch(stringResource(R.string.sound_auto_switch), config.autoEnabled, canEdit) { save(config.copy(autoEnabled = it)) }
                CraftedNote(stringResource(R.string.sound_auto_help))
                val analysis = status.analysis.resolve()
                Text(
                    status.analysisTag?.let { stringResource(R.string.sound_analysis_tag_priority, it, analysis) } ?: analysis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                CraftedButton(
                    stringResource(if (analyzing) R.string.sound_auto_analyzing else R.string.sound_auto_analyze_current),
                    { analyze() }, enabled = canEdit && track != null && !analyzing,
                )
                if (track != null) {
                    CraftedButton(stringResource(R.string.sound_auto_reanalyze_current), { analyze(force = true) }, enabled = canEdit && !analyzing)
                }
                CraftedNote(stringResource(R.string.sound_auto_analysis_help))
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_normalization)) {
                SoundSwitch(stringResource(R.string.sound_normalization), config.normalizeEnabled, canEdit) {
                    save(config.copy(normalizeEnabled = it))
                }
                val enabled = canEdit && config.normalizeEnabled
                ChoiceStrip {
                    NormalizeMode.entries.forEach { mode ->
                        CraftedChoiceChip(
                            stringResource(if (mode == NormalizeMode.TRACK) R.string.sound_normalization_track else R.string.sound_normalization_album),
                            config.normalizeMode == mode, enabled,
                        ) { save(config.copy(normalizeMode = mode)) }
                    }
                }
                ChoiceStrip {
                    listOf(-18f, -16f, -14f).forEach { target ->
                        CraftedChoiceChip("${target.toInt()} LUFS", config.targetLufs == target, enabled) {
                            save(config.copy(targetLufs = target))
                        }
                    }
                }
                CraftedNote(stringResource(R.string.sound_normalization_help))
                if (config.normalizeMode == NormalizeMode.ALBUM) {
                    CraftedNote(stringResource(R.string.sound_normalization_album_help))
                    CraftedButton(
                        stringResource(R.string.sound_normalization_analyze_album), { analyze(album = true) },
                        enabled = canEdit && track != null && !analyzing,
                    )
                }
            }
        }
        item {
            SoundCard(stringResource(R.string.sound_width)) {
                SoundSwitch(stringResource(R.string.sound_width), config.widthEnabled, canEdit) { save(config.copy(widthEnabled = it)) }
                SoundSlider(
                    stringResource(R.string.sound_width_amount), config.width, 0f..1.2f,
                    canEdit && config.widthEnabled && status.channels != 1, "${(config.width * 100).roundToInt()}%",
                ) { save(config.copy(width = it)) }
                CraftedNote(stringResource(if (status.channels == 1) R.string.sound_width_mono else R.string.sound_width_help))
            }
        }
    }
}

@Composable
private fun SoundCard(title: String?, content: @Composable ColumnScope.() -> Unit) {
    CraftedGroup(title) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun ChoiceStrip(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
internal fun SoundSwitch(label: String, value: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    CraftedSwitchRow(label, value, enabled, onChange)
}

@Composable
internal fun SoundSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    display: String,
    onChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant)
        CraftedNote(display)
    }
    CompositionLocalProvider(LocalContentColor provides colors.primary) {
        LumaSlider(
            value.coerceIn(range), onChange, modifier = Modifier.semantics { stateDescription = display },
            range = range, enabled = enabled, label = label, showThumb = true,
        )
    }
}

@Composable
private fun factoryPresetLabel(key: String): String {
    val label = when (key) {
        "フラット" -> R.string.sound_factory_flat
        "バランス" -> R.string.sound_factory_balanced
        "低音強調" -> R.string.sound_factory_bass
        "ボーカル" -> R.string.sound_factory_vocals
        "明瞭感" -> R.string.sound_factory_clarity
        "ソフト" -> R.string.sound_factory_soft
        else -> return key
    }
    return stringResource(label)
}
