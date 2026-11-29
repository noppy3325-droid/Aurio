package jp.noppy.lumamusic.ui.audio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.LumaApp
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.audio.*
import jp.noppy.lumamusic.core.dsp.*
import jp.noppy.lumamusic.data.applyTo
import jp.noppy.lumamusic.data.toDspPreset
import jp.noppy.lumamusic.ui.LumaViewModel
import kotlin.math.*

@Composable
fun SoundSettingsScreen(vm: LumaViewModel, onOutput: () -> Unit, onClose: () -> Unit) {
    val app=LocalContext.current.applicationContext as LumaApp
    val saved by vm.settings.soundSettings.collectAsState(DspConfig())
    var draft by remember { mutableStateOf<DspConfig?>(null) }
    val config = draft ?: saved
    LaunchedEffect(saved) { if (draft == saved) draft = null }
    val status by DspRuntime.state.collectAsState()
    val output by vm.output.collectAsState()
    val playback by vm.playback.state.collectAsState()
    val tracks by vm.tracks.collectAsState()
    val presets by vm.library.dao.presets().collectAsState(emptyList())
    val repository=remember(app){AnalysisRepository(app,vm.library.dao)}
    var presetName by remember{mutableStateOf("")}
    var analyzing by remember{mutableStateOf(false)}
    val active=config.mode==SoundMode.ENHANCE
    val canEdit = active && status.error == null
    val track=tracks.firstOrNull{it.uri==playback.mediaId}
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
    val profile=DspRuntime.snapshot.get().analysis
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=20.dp,end=20.dp,top=16.dp,bottom=140.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        item{Row(verticalAlignment=Alignment.CenterVertically){IconButton(onClick=onClose){Icon(Icons.AutoMirrored.Filled.ArrowBack,stringResource(R.string.audio_output_close))};Text(stringResource(R.string.player_sound),style=MaterialTheme.typography.headlineMedium)}}
        item {
            Text(output.actual?.displayName() ?: stringResource(R.string.audio_output_unknown_actual), style = MaterialTheme.typography.bodyMedium)
            TextButton(onOutput) { Text(stringResource(R.string.audio_output_change)) }
        }
        item{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(selected=!active,onClick={save(config.copy(mode=SoundMode.DIRECT))},label={Text("Aurio Direct")});FilterChip(selected=active,onClick={save(config.copy(mode=SoundMode.ENHANCE))},label={Text("Aurio Enhance")})}
            Text(stringResource(if (active) R.string.sound_enhance_description else R.string.sound_direct_description), style = MaterialTheme.typography.bodySmall)}
        item{SoundCard(stringResource(R.string.sound_dsp_status)){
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
            Text(
                stringResource(
                    R.string.sound_dsp_input_format,
                    status.sampleRate?.let { "${it / 1000.0} kHz" } ?: unknownFormat,
                    status.channels?.let { "$it ch" } ?: unknownFormat,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            if (active && status.applied) {
                Text(stringResource(R.string.sound_input_gain, "%.1f".format(status.gainDb)), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.sound_dsp_bit_perfect, if (active || status.applied) stringResource(R.string.sound_dsp_not_bit_perfect) else stringResource(output.bitPerfect)),style=MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.sound_dsp_format_note),style=MaterialTheme.typography.bodySmall)
        }}
        item{SoundCard(stringResource(R.string.sound_eq_bands)){
            SoundResponseGraph(if (status.error == null) config else config.copy(mode = SoundMode.DIRECT), status.sampleRate, profile)
            SoundSwitch("EQ",config.eqEnabled,canEdit){save(config.copy(eqEnabled=it))}
            TextButton(enabled = canEdit, onClick = {
                save(config.copy(bands = FACTORY_PRESETS.getValue("フラット"), preampDb = 0f, filters = DspFilters(), preset = "フラット"))
            }) { Text(stringResource(R.string.sound_tone_reset)) }
        }}
        item { SoundCard(stringResource(R.string.sound_filters_title)) {
            SoundFilterControls(config.filters, status.sampleRate, canEdit) {
                save(config.copy(filters = it, preset = "カスタム"))
            }
        }}
        item { SoundCard(stringResource(R.string.sound_comparison_title)) {
            SoundSlider(
                stringResource(R.string.sound_comparison_trim), config.comparisonTrimDb, DspConfig.COMPARISON_TRIM_RANGE,
                canEdit, "%.1f dB".format(config.comparisonTrimDb),
            ) { save(config.copy(comparisonTrimDb = it)) }
            Text(stringResource(R.string.sound_comparison_help), style = MaterialTheme.typography.bodySmall)
        }}
        items(EQ_FREQUENCIES.indices.toList(),key={"eq$it"}){i->SoundCard(null){val f=EQ_FREQUENCIES[i];val supported=f<(status.sampleRate?:48000)*.48
            SoundSlider(if(f<1000)"${f.toInt()} Hz"else "${(f/1000).toInt()} kHz",config.bands[i],-12f..12f,canEdit&&config.eqEnabled&&supported,"%.1f dB".format(config.bands[i])){v->save(config.copy(bands=config.bands.toMutableList().also{it[i]=v},preset="カスタム"))}
            if(!supported)Text(stringResource(R.string.sound_eq_band_bypassed),style=MaterialTheme.typography.labelSmall)
        }}
        item{SoundCard(stringResource(R.string.sound_presets)){
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){FACTORY_PRESETS.forEach{(name,bands)->FilterChip(selected=config.preset==name,onClick={save(config.copy(bands=bands,preampDb=0f,filters=DspFilters(),preset=name))},enabled=canEdit,label={Text(factoryPresetLabel(name))})}}
            presets.forEach { preset ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = canEdit, onClick = { save(preset.applyTo(config)) }, modifier = Modifier.weight(1f)) { Text(preset.name) }
                    TextButton(enabled = canEdit, onClick = { vm.action { vm.library.dao.deletePreset(preset.name) } }) { Text(stringResource(R.string.sound_preset_delete)) }
                }
            }
            OutlinedTextField(value=presetName,onValueChange={presetName=it.take(40)},label={Text(stringResource(R.string.sound_preset_name))},singleLine=true,enabled=canEdit,modifier=Modifier.fillMaxWidth())
            Button(enabled = canEdit && presetName.isNotBlank() && presetName.trim() !in FACTORY_PRESETS, onClick = {
                val preset = config.toDspPreset(presetName.trim())
                vm.action { vm.library.dao.upsertPreset(preset) }
                save(config.copy(preset = preset.name))
            }) { Text(stringResource(R.string.sound_preset_save)) }
            SoundSlider(stringResource(R.string.sound_preamp),config.preampDb,-12f..6f,canEdit,"%.1f dB".format(config.preampDb)){save(config.copy(preampDb=it,preset="カスタム"))}
            Text(stringResource(R.string.sound_preamp_help),style=MaterialTheme.typography.bodySmall)
        }}
        item{SoundCard("Aurio Auto"){
            SoundSwitch(stringResource(R.string.sound_auto_switch),config.autoEnabled,canEdit){save(config.copy(autoEnabled=it))}
            Text(stringResource(R.string.sound_auto_help),style=MaterialTheme.typography.bodySmall)
            val analysis = status.analysis.resolve()
            Text(
                status.analysisTag?.let { stringResource(R.string.sound_analysis_tag_priority, it, analysis) } ?: analysis,
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(enabled=canEdit&&track!=null&&!analyzing,onClick={val t=track?:return@Button;analyzing=true;vm.action{try{repository.analyze(t)}finally{analyzing=false}}}){Text(if(analyzing)stringResource(R.string.sound_auto_analyzing)else stringResource(R.string.sound_auto_analyze_current))}
            if(track!=null)TextButton(enabled=canEdit&&!analyzing,onClick={val t=track;analyzing=true;vm.action{try{repository.analyze(t,true)}finally{analyzing=false}}}){Text(stringResource(R.string.sound_auto_reanalyze_current))}
            Text(stringResource(R.string.sound_auto_analysis_help),style=MaterialTheme.typography.bodySmall)
        }}
        item{SoundCard(stringResource(R.string.sound_normalization)){
            SoundSwitch(stringResource(R.string.sound_normalization),config.normalizeEnabled,canEdit){save(config.copy(normalizeEnabled=it))}
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){NormalizeMode.entries.forEach{m->FilterChip(selected=config.normalizeMode==m,enabled=canEdit&&config.normalizeEnabled,onClick={save(config.copy(normalizeMode=m))},label={Text(if(m==NormalizeMode.TRACK)stringResource(R.string.sound_normalization_track)else stringResource(R.string.sound_normalization_album))})}}
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf(-18f,-16f,-14f).forEach{target->FilterChip(selected=config.targetLufs==target,enabled=canEdit&&config.normalizeEnabled,onClick={save(config.copy(targetLufs=target))},label={Text("${target.toInt()} LUFS")})}}
            Text(stringResource(R.string.sound_normalization_help),style=MaterialTheme.typography.bodySmall)
            if(config.normalizeMode==NormalizeMode.ALBUM){Text(stringResource(R.string.sound_normalization_album_help),style=MaterialTheme.typography.bodySmall)
                Button(enabled=canEdit&&track!=null&&!analyzing,onClick={val t=track?:return@Button;val album=tracks.filter{it.album==t.album&&it.albumArtist.ifBlank{it.artist}==t.albumArtist.ifBlank{t.artist}};analyzing=true;vm.action{try{album.forEach{repository.analyze(it)};repository.analyze(t)}finally{analyzing=false}}}){Text(stringResource(R.string.sound_normalization_analyze_album))}}
        }}
        item{SoundCard(stringResource(R.string.sound_width)){
            SoundSwitch(stringResource(R.string.sound_width),config.widthEnabled,canEdit){save(config.copy(widthEnabled=it))}
            SoundSlider(stringResource(R.string.sound_width_amount),config.width,0f..1.2f,canEdit&&config.widthEnabled&&status.channels!=1,"${(config.width*100).roundToInt()}%"){save(config.copy(width=it))}
            Text(if(status.channels==1)stringResource(R.string.sound_width_mono)else stringResource(R.string.sound_width_help),style=MaterialTheme.typography.bodySmall)
        }}
    }
}

@Composable private fun SoundCard(title:String?,content:@Composable ColumnScope.()->Unit){Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainer){Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){if(title!=null)Text(title,style=MaterialTheme.typography.titleMedium);content()}}}
@Composable internal fun SoundSwitch(label:String,value:Boolean,enabled:Boolean,onChange:(Boolean)->Unit){Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){Text(label,modifier=Modifier.weight(1f));Switch(value,onChange,enabled=enabled,modifier=Modifier.semantics{contentDescription=label})}}
@Composable internal fun SoundSlider(label:String,value:Float,range:ClosedFloatingPointRange<Float>,enabled:Boolean,display:String,onChange:(Float)->Unit){Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){Text(label, modifier = Modifier.weight(1f));Text(display)};Slider(value.coerceIn(range.start,range.endInclusive),onChange,enabled=enabled,valueRange=range,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics{contentDescription=label})}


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