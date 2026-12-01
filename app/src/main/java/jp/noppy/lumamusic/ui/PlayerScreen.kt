package jp.noppy.lumamusic.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.parseLrc
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.playback.PlaybackUi

private const val StatusIconContrast = 3.5f
private data class StatusIconPatch(val bounds: Rect, val luminance: ArtworkLuminance)

private fun Modifier.statusIconProtection(
    sheet: PlayerSheetState, patches: List<StatusIconPatch>, ink: PlayerControlInk,
) = drawWithCache {
    val veils = patches.mapNotNull { patch ->
        val opacity = playerControlProtection(patch.luminance, StatusIconContrast, ink.light)
        if (opacity <= .01f) return@mapNotNull null
        val bounds = patch.bounds.inflate(4.dp.toPx())
        val fill = ink.background.copy(alpha = opacity)
        val transparent = fill.copy(alpha = 0f)
        bounds to Brush.verticalGradient(
            0f to transparent, .22f to fill, .77f to fill, 1f to transparent,
            startY = bounds.top, endY = bounds.bottom,
        )
    }
    onDrawBehind {
        val reveal = playerReveal(sheet.progress, .92f, 1f)
        if (reveal > 0f) veils.forEach { (bounds, brush) ->
            drawRoundRect(
                brush, Offset(bounds.left, bounds.top), bounds.size,
                cornerRadius = CornerRadius(bounds.height * .45f), alpha = reveal,
            )
        }
    }
}

@Composable
internal fun PlayerScreen(
    vm: LumaViewModel,
    playback: PlaybackUi,
    track: Track?,
    favorite: Boolean,
    standby: StandbyController,
    output: () -> Unit,
    close: () -> Unit,
    sound: () -> Unit,
    sheet: PlayerSheetState,
    artworkScene: PlayerArtworkScene?,
    miniSurface: Color,
    wide: Boolean,
    settled: Boolean,
    panel: String,
    onSleepTimer: (() -> Unit)? = null,
    showVolumeBar: Boolean = true,
    setPanel: (String) -> Unit
) {
    val title = track?.title ?: playback.title
    val album = track?.album.orEmpty().takeUnless {
        it.isBlank() || it == "不明なアルバム" || it.equals("Unknown Album", true) || it.equals("Unknown", true)
    }.orEmpty()
    val outputState by vm.output.collectAsStateWithLifecycle()
    var menu by rememberSaveable { mutableStateOf(false) }
    val detailsHeight = remember { mutableIntStateOf(0) }
    var presentedArtwork by remember { mutableStateOf(artworkScene ?: PlayerArtworkScene.Default) }
    val playerColors = artworkPlayerColors(artworkScene)
    MaterialTheme(colorScheme = playerColors) {
        LiquidBackdropHost(
            Modifier.fillMaxSize(),
            // The artwork surface grows from the mini-player; the page stays visible around it.
            capture = settled && panel == "queue",
            backgroundColor = Color.Transparent,
            content = {
                PlayerArtworkBackdrop(sheet, artworkScene, title, miniSurface, wide, settled, panel != "player", { presentedArtwork = it }) {
                    detailsHeight.intValue
                }
            },
            overlay = {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val direction = LocalLayoutDirection.current
                        val insets = WindowInsets.safeDrawing
                        val topInset = insets.getTop(density)
                        val leftInset = insets.getLeft(density, direction)
                        val rightInset = insets.getRight(density, direction)
                        val bottomInset = insets.getBottom(density)
                        val width = with(density) { maxWidth.toPx() }
                        val height = with(density) { maxHeight.toPx() }
                        val usableWidth = (width - leftInset - rightInset).coerceAtLeast(0f)
                        val usableHeight = with(density) { (height - topInset - bottomInset).coerceAtLeast(0f).toDp() }
                        val compact = wide || usableHeight < 710.dp
                        val compactDetailsHeight = usableHeight * if (usableHeight < 570.dp) .78f else .72f
                        val margin = with(density) { LumaSpacing.Page.toPx() }
                        val panelGap = with(density) { 28.dp.toPx() }
                        val buttonWidth = with(density) { 48.dp.toPx() }
                        val sampleRadius = with(density) { 13.dp.toPx() }
                        val albumInset = with(density) { 20.dp.toPx() }
                        val albumMaxWidth = with(density) { 224.dp.toPx() }
                        val measuredDetails = detailsHeight.intValue
                        val heightOfControls = if (measuredDetails > 0) measuredDetails.toFloat() else height * .42f
                        val focus = playerArtworkBounds(width, height, (height - bottomInset - heightOfControls).coerceAtLeast(0f),
                            with(density) { 96.dp.toPx() }, wide)
                        val albumStyle = MaterialTheme.typography.labelMedium
                        val textMeasurer = rememberTextMeasurer()
                        val albumWidth = remember(album, albumStyle, textMeasurer) {
                            if (album.isEmpty()) 0 else textMeasurer.measure(album, style = albumStyle, maxLines = 1, softWrap = false).size.width
                        }
                        val samples = remember(presentedArtwork, wide, panel, usableWidth, focus, topInset,
                            leftInset, margin, panelGap, buttonWidth, sampleRadius, albumInset, albumMaxWidth, albumWidth, direction) {
                            val headerStart = if (wide) (usableWidth + panelGap) / 2f else margin
                            val headerEnd = usableWidth - margin
                            val first = headerStart + buttonWidth / 2f
                            val last = headerEnd - buttonWidth / 2f
                            val y = topInset + buttonWidth / 2f
                            fun sample(from: Float, to: Float): ArtworkLuminance? {
                                val (x0, x1) = if (direction == LayoutDirection.Ltr) {
                                    leftInset + from to leftInset + to
                                } else leftInset + usableWidth - to to leftInset + usableWidth - from
                                return presentedArtwork.sampleChrome(Rect(x0, y - sampleRadius, x1, y + sampleRadius), focus, wide, panel != "player")
                            }
                            val albumStart = headerStart + buttonWidth + albumInset
                            val albumEnd = (albumStart + minOf(albumWidth.toFloat(), albumMaxWidth))
                                .coerceAtMost(headerEnd - buttonWidth - albumInset)
                            Triple(
                                sample(first - sampleRadius, first + sampleRadius),
                                sample(last - sampleRadius, last + sampleRadius),
                                if (albumEnd > albumStart) sample(albumStart, albumEnd) else null,
                            )
                        }
                        val closeInk = rememberPlayerControlInk(samples.first, 3.8f, icon = true)
                        val menuInk = rememberPlayerControlInk(samples.second, 3.8f, icon = true)
                        val albumInk = rememberPlayerControlInk(samples.third, 4.5f)
                        val statusHeight = WindowInsets.statusBars.getTop(density).toFloat()
                        val statusMargin = with(density) { 10.dp.toPx() }
                        val statusWidth = minOf(with(density) { 126.dp.toPx() }, usableWidth * .34f)
                        val statusPatches = remember(presentedArtwork, focus, wide, panel, statusHeight, statusMargin, statusWidth, width, leftInset, rightInset) {
                            if (statusHeight <= 0f || statusWidth <= statusMargin) emptyList() else listOf(
                                Rect(leftInset + statusMargin, 0f, leftInset + statusWidth, statusHeight),
                                Rect(width - rightInset - statusWidth, 0f, width - rightInset - statusMargin, statusHeight),
                            ).mapNotNull { bounds ->
                                presentedArtwork.sampleChrome(bounds, focus, wide, panel != "player")
                                    ?.let { StatusIconPatch(bounds, it) }
                            }
                        }
                        val statusPatch = remember(statusPatches) { statusPatches.map { it.luminance }.reduceOrNull(ArtworkLuminance::merge) }
                        val statusInk = rememberPlayerControlInk(statusPatch, StatusIconContrast)
                        SideEffect { sheet.lightStatusBarIcons = statusInk.light }
                        Box(Modifier.matchParentSize().statusIconProtection(sheet, statusPatches, statusInk))
                        val favoriteBackground = remember(presentedArtwork, direction) {
                            val palette = presentedArtwork.ambient.palette
                            val end = if (direction == LayoutDirection.Ltr) palette.bottomRight else palette.bottomLeft
                            val base = playerAmbientTone(end, palette.accent)
                            val near = playerAmbientTone(lerp(end, palette.dominant, .35f), palette.accent)
                            ArtworkLuminance(minOf(base.luminance(), near.luminance()),
                                maxOf(base.luminance(), near.luminance()), maxOf(artworkChroma(base), artworkChroma(near)))
                        }
                        val favoriteInk = rememberPlayerControlInk(favoriteBackground, 3.8f, icon = true)
                        val controlsMotion = Modifier.graphicsLayer {
                            val progress = sheet.progress
                            alpha = playerReveal(progress, .50f, .94f)
                            translationY = (1f - progress) * 86.dp.toPx()
                        }
                        val headerMotion = Modifier.graphicsLayer {
                            val progress = sheet.progress
                            alpha = playerReveal(progress, .68f, 1f)
                            translationY = (1f - progress) * (sheet.miniInHost()?.top ?: height * .85f)
                        }
                        val panelContent: @Composable (Modifier) -> Unit = { modifier ->
                            when (panel) {
                                "lyrics" -> LiveLyricsPanel(vm, track, modifier)
                                "queue" -> Box(modifier.liquidSurface(24).padding(horizontal = 16.dp)) {
                                    QueuePanel(vm, playback, Modifier.fillMaxSize())
                                }
                                else -> Box(modifier.playerSheetDrag(sheet, opening = false))
                            }
                        }
                        val header: @Composable (Modifier) -> Unit = { modifier ->
                            Row(modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                                PlayerGlassButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.player_close), close,
                                    iconSize = 24.dp, ink = closeInk)
                                Box(
                                    Modifier.weight(1f).fillMaxHeight().playerSheetDrag(sheet, opening = false).padding(start = 8.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (album.isNotEmpty()) {
                                        TrackText(
                                            album,
                                            Modifier.widthIn(max = 248.dp).background(albumInk.background, CircleShape)
                                                .padding(horizontal = 12.dp, vertical = 5.dp),
                                            style = albumStyle,
                                            color = albumInk.foreground,
                                        )
                                    }
                                }
                                Box {
                                    PlayerGlassButton(PlayerMenuDots, stringResource(R.string.player_menu), { menu = true },
                                        active = menu, iconSize = 24.dp, ink = menuInk)
                                    AurioMenu(menu, { menu = false }) {
                                        track?.let { target ->
                                            EditTrackMenuItem { menu = false; vm.studio.value = StudioRoute(target) }
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.player_vinyl_standby)) },
                                            leadingIcon = { Icon(Icons.Rounded.ScreenRotation, null) },
                                            onClick = { menu = false; standby.arm() }
                                        )
                                        if (onSleepTimer != null) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.player_sleep_timer)) },
                                                leadingIcon = { Icon(Icons.Rounded.Bedtime, null) },
                                                onClick = { menu = false; onSleepTimer() },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val details: @Composable ColumnScope.() -> Unit = {
                            SharedPlayerControls(
                                vm, playback, track, favorite, compact, outputState.bitPerfectVolumeRestricted,
                                panel, setPanel, output, sound, favoriteInk, showVolumeBar,
                            )
                            Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
                        }
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                            if (wide) {
                                Row(
                                    Modifier.fillMaxSize().padding(horizontal = LumaSpacing.Page),
                                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val panelArea = Modifier.weight(1f).fillMaxHeight()
                                    panelContent(if (panel == "player") panelArea else panelArea.then(controlsMotion))
                                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                                        header(headerMotion)
                                        if (standby.armed) Text(stringResource(R.string.player_standby_rotate), modifier = headerMotion,
                                            style = MaterialTheme.typography.labelSmall)
                                        Column(controlsMotion, content = details)
                                    }
                                }
                            } else {
                                val chromePadding = Modifier.padding(horizontal = LumaSpacing.Page)
                                Column(Modifier.fillMaxSize()) {
                                    header(chromePadding.then(headerMotion))
                                    if (standby.armed) Text(stringResource(R.string.player_standby_waiting), modifier = chromePadding.then(headerMotion),
                                        style = MaterialTheme.typography.labelSmall)
                                    val panelArea = Modifier.weight(1f).fillMaxWidth()
                                    // The noninteractive artwork fills the safe area, including both margins.
                                    panelContent(if (panel == "player") panelArea else panelArea.then(chromePadding).then(controlsMotion))
                                    Column(
                                        chromePadding.then(controlsMotion).heightIn(max = compactDetailsHeight)
                                            .onSizeChanged { detailsHeight.intValue = it.height }
                                            .verticalScroll(rememberScrollState()),
                                        content = details
                                    )
                                }
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
internal fun artworkPlayerColors(artworkScene: PlayerArtworkScene?): ColorScheme {
    val palette = artworkScene?.ambient?.palette ?: ArtworkAmbientPalette.Default
    return remember(palette) {
        val tint = playerAmbientTone(palette.dominant, palette.accent)
        darkColorScheme(
            background = Color(0xFF161319),
            surface = lerp(Color(0xFF201C23), tint, .32f),
            surfaceVariant = lerp(Color(0xFF28242D), tint, .38f),
            onBackground = Color.White,
            onSurface = Color.White,
            onSurfaceVariant = Color(0xFFFAF4F8),
            primary = Color(0xFFF8C5D5)
        )
    }
}

@Composable
internal fun SharedPlayerControls(
    vm: LumaViewModel,
    playback: PlaybackUi,
    track: Track?,
    favorite: Boolean,
    compact: Boolean,
    bitPerfect: Boolean,
    panel: String,
    setPanel: (String) -> Unit,
    output: () -> Unit,
    sound: () -> Unit,
    favoriteInk: PlayerControlInk = PlayerControlInk(),
    showVolumeBar: Boolean = true,
) {
    val title = track?.title ?: playback.title
    val artist = track?.artist ?: playback.artist
    val playerColors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            key(playback.mediaId, playback.index) {
                MarqueeText(title, style = if (compact) MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.headlineMedium)
            }
            if (artist.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                val artistStyle = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium
                if (LocalReducedMotion.current) TrackText(artist, style = artistStyle, color = playerColors.onSurfaceVariant)
                else key(playback.mediaId, playback.index) {
                    CompositionLocalProvider(LocalContentColor provides playerColors.onSurfaceVariant) {
                        MarqueeText(artist, style = artistStyle)
                    }
                }
            }
        }
        PlayerGlassButton(
            if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            if (favorite) stringResource(R.string.player_favorite_remove) else stringResource(R.string.player_favorite_add),
            { track?.let { vm.favorite(it.uri) } },
            enabled = track != null,
            active = favorite,
            selection = favorite,
            tint = if (favorite && favoriteInk.light) playerColors.primary else Color.Unspecified,
            ink = favoriteInk,
        )
    }
    SeekControls(vm, compact = true, artworkBackdrop = true)
    if (!showVolumeBar) Spacer(Modifier.height(if (compact) 10.dp else 20.dp))
    PlaybackButtons(vm, playback, compact = compact)
    if (showVolumeBar) VolumeControl(bitPerfect = bitPerfect)
    else {
        Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
        HorizontalDivider(Modifier.padding(horizontal = 24.dp), thickness = .5.dp, color = Color.White.copy(alpha = .18f))
        Spacer(Modifier.height(if (compact) 12.dp else 18.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        PlayerTool(stringResource(R.string.player_lyrics), Icons.Rounded.Lyrics, panel == "lyrics", compact) { setPanel(if (panel == "lyrics") "player" else "lyrics") }
        PlayerTool(stringResource(R.string.player_output), Icons.Rounded.SpeakerGroup, false, compact, output)
        PlayerTool(stringResource(R.string.player_queue), Icons.AutoMirrored.Rounded.QueueMusic, panel == "queue", compact) { setPanel(if (panel == "queue") "player" else "queue") }
        PlayerTool(stringResource(R.string.player_sound), Icons.Rounded.Equalizer, false, compact, sound)
    }
}

@Composable
internal fun PlayerGlassButton(
    icon: ImageVector,
    label: String,
    action: () -> Unit,
    enabled: Boolean = true,
    active: Boolean = false,
    tint: Color = Color.Unspecified,
    iconSize: Dp = 22.dp,
    ink: PlayerControlInk = PlayerControlInk(),
    selection: Boolean? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val foreground = if (tint == Color.Unspecified) ink.foreground else tint
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(interactionSource = interactionSource, indication = null,
            enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = action)
            .semantics { if (selection != null) selected = selection },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(34.dp).aurioPressScale(interactionSource).drawWithCache {
            val protection = if (active && selection == null) maxOf(.09f, ink.protection) else ink.protection
            val veil = ink.background.copy(alpha = protection)
            val brush = Brush.radialGradient(.0f to veil, .61f to veil, 1f to veil.copy(alpha = 0f))
            onDrawBehind { if (protection > 0f) drawCircle(brush) }
        },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, Modifier.size(iconSize), tint = if (enabled) foreground else foreground.copy(alpha = .38f))
        }
    }
}

private val PlayerMenuDots = ImageVector.Builder("Player menu", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        val radius = 2.05f
        val tangent = radius * .5523f
        for (x in listOf(5f, 12f, 19f)) {
            moveTo(x - radius, 12f)
            curveTo(x - radius, 12f - tangent, x - tangent, 12f - radius, x, 12f - radius)
            curveTo(x + tangent, 12f - radius, x + radius, 12f - tangent, x + radius, 12f)
            curveTo(x + radius, 12f + tangent, x + tangent, 12f + radius, x, 12f + radius)
            curveTo(x - tangent, 12f + radius, x - radius, 12f + tangent, x - radius, 12f)
            close()
        }
    }
}.build()

@Composable private fun RowScope.PlayerTool(label: String, icon: ImageVector, selected: Boolean, compact: Boolean, action: () -> Unit) {
    Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp))
        .clickable(onClick = action).padding(horizontal = 4.dp, vertical = if (compact) 0.dp else 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(
            Modifier.size(width = 40.dp, height = 27.dp)
                .background(if (selected) Color.White.copy(alpha = .16f) else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(21.dp), tint = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = .92f))
        }
        Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
        val caption = MaterialTheme.typography.labelSmall
        TrackText(
            label,
            style = caption.copy(
                fontSize = if (compact) 11.sp else caption.fontSize,
                lineHeight = if (compact) 14.sp else caption.lineHeight,
                fontWeight = if (selected) FontWeight.SemiBold else caption.fontWeight,
            ),
            color = LocalContentColor.current.copy(.96f),
        )
    }
}

@Composable internal fun SeekControls(vm: LumaViewModel, compact: Boolean = false, artworkBackdrop: Boolean = false) {
    val live by vm.playback.state.collectAsStateWithLifecycle()
    var dragged by remember(live.mediaId, live.index) { mutableStateOf<Float?>(null) }
    val duration = live.duration.toFloat().coerceAtLeast(1f)
    val position = (dragged ?: live.position.toFloat()).coerceIn(0f, duration)
    val slider: @Composable () -> Unit = {
        key(live.mediaId, live.index) {
            LumaSlider(
                position, { dragged = it }, range = 0f..duration, enabled = live.canSeek,
                trackAlpha = if (artworkBackdrop && live.duration > 0) .48f else .20f,
                showThumb = artworkBackdrop,
                onFinished = { dragged?.let { vm.playback.seek(it.toLong(), live.mediaId, live.index) }; dragged = null }
            )
        }
    }
    val times: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = if (compact) MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 14.sp) else MaterialTheme.typography.labelSmall
            Text(if (live.duration > 0) timeText(position.toLong()) else "—", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (live.duration > 0) "−${timeText(live.duration - position.toLong())}" else "—", style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // Keep the full 48dp gesture target; compact timestamps share that target's lower area.
    if (compact) Box(Modifier.fillMaxWidth().height(48.dp)) { slider(); times(Modifier.align(Alignment.BottomCenter)) }
    else { slider(); times(Modifier) }
}

@Composable
fun PlaybackButtons(vm: LumaViewModel, playback: PlaybackUi, compact: Boolean = false) {
    val playbackHeight = if (compact) 56.dp else 68.dp
    val shuffle: @Composable () -> Unit = {
        PlaybackModeButton(
            Icons.Rounded.Shuffle, stringResource(R.string.player_shuffle), if (playback.shuffle) stringResource(R.string.player_mode_on) else stringResource(R.string.player_mode_off),
            playback.shuffle, playback.canShuffle && playback.queue.size > 1, { vm.playback.shuffle() },
        )
    }
    val repeat: @Composable () -> Unit = {
        PlaybackModeButton(
            if (playback.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            stringResource(R.string.player_repeat_cycle),
            when (playback.repeat) {
                Player.REPEAT_MODE_ALL -> stringResource(R.string.player_repeat_all)
                Player.REPEAT_MODE_ONE -> stringResource(R.string.player_repeat_one)
                else -> stringResource(R.string.player_mode_off)
            },
            playback.repeat != Player.REPEAT_MODE_OFF, playback.canRepeat, { vm.playback.repeat() },
        )
    }
    val transport: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier.height(playbackHeight), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.playback.previousItem() }, enabled = playback.previousIndex != null) {
                Icon(Icons.Rounded.SkipPrevious, stringResource(R.string.player_previous), Modifier.size(34.dp))
            }
            val label = stringResource(if (playback.playing) R.string.player_pause else R.string.player_play)
            val interactionSource = remember { MutableInteractionSource() }
            IconButton(
                vm.playback::toggle,
                Modifier.size(if (compact) 56.dp else 64.dp).semantics { contentDescription = label },
                interactionSource = interactionSource,
            ) {
                val iconModifier = Modifier.size(if (compact) 42.dp else 50.dp).aurioPressScale(interactionSource)
                if (LocalReducedMotion.current) {
                    Icon(if (playback.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, iconModifier)
                } else {
                    Crossfade(playback.playing, modifier = iconModifier, animationSpec = tween(AurioMotion.ControlMillis), label = "playback action") { playing ->
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, Modifier.fillMaxSize())
                    }
                }
            }
            IconButton({ vm.playback.next() }, enabled = playback.nextIndex != null) {
                Icon(Icons.Rounded.SkipNext, stringResource(R.string.player_next), Modifier.size(34.dp))
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 256.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                shuffle()
                transport(Modifier.weight(1f))
                repeat()
            }
        } else {
            Column {
                transport(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    shuffle()
                    repeat()
                }
            }
        }
    }
}

@Composable
private fun PlaybackModeButton(
    image: ImageVector, label: String, description: String, active: Boolean, enabled: Boolean, onClick: () -> Unit
) {
    IconButton(onClick, modifier = Modifier.size(48.dp).semantics {
        selected = active
        stateDescription = description
    }, enabled = enabled) {
        val tint = when {
            !enabled -> LocalContentColor.current.copy(alpha = .38f)
            active -> MaterialTheme.colorScheme.primary
            else -> LocalContentColor.current.copy(alpha = .68f)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(image, label, Modifier.size(22.dp), tint = tint)
            if (active && enabled) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(3.dp).background(tint, CircleShape))
        }
    }
}

@Composable internal fun LiveLyricsPanel(vm: LumaViewModel, track: Track?, modifier: Modifier) {
    val playback by vm.playback.state.collectAsStateWithLifecycle()
    LyricsPanel(vm, track, playback.position, modifier)
}

@Composable fun LyricsPanel(vm: LumaViewModel, track: Track?, position: Long, modifier: Modifier = Modifier) {
    val (text, lyricsLoadFailed) = rememberTrackLyrics(vm, track)
    val lines = remember(text) { parseLrc(text) }
    Column(modifier.fillMaxWidth()) {
        TextButton({ track?.let { vm.studio.value = StudioRoute(it, lyrics = true) } }, enabled = track != null) {
            Icon(Icons.Rounded.Edit, null)
            Text(stringResource(R.string.player_lyrics_edit))
        }
        if (lines.isEmpty()) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(stringResource(if (lyricsLoadFailed) R.string.player_lyrics_load_failed else R.string.player_lyrics_empty), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        else SyncedLyricsList(lines, position, Modifier.weight(1f), seek = vm.playback::seek)
    }
}

@Composable
internal fun rememberTrackLyrics(vm: LumaViewModel, track: Track?): Pair<String, Boolean> = key(track?.uri) {
    val state by produceState("" to false, track?.embeddedLyrics, track?.externalLyrics, track?.modified) {
        if (track == null) {
            value = "" to false
        } else vm.library.dao.savedLyrics(track.uri).collect { saved ->
            value = try { (saved ?: vm.library.lyrics(track)) to false }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { "" to true }
        }
    }
    state
}

@Composable
internal fun SyncedLyricsList(
    lines: List<jp.noppy.lumamusic.core.LyricLine>, position: Long, modifier: Modifier,
    seek: (Long) -> Unit, canSeek: Boolean = true,
) {
    val current = lines.indexOfLast { (it.timeMs ?: Long.MAX_VALUE) <= position }
    val list = rememberLazyListState()
    val reducedMotion = LocalReducedMotion.current
    LaunchedEffect(current, reducedMotion) { if (current >= 0) { val index = (current - 1).coerceAtLeast(0); if (reducedMotion) list.scrollToItem(index) else list.animateScrollToItem(index) } }
    LazyColumn(state = list, modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        itemsIndexed(lines) { index, line -> Text(line.text.ifBlank { "♪" }, fontSize = 27.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, color = if (current == index || line.timeMs == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(.35f), modifier = Modifier.fillMaxWidth().clickable(enabled = canSeek && line.timeMs != null) { line.timeMs?.let(seek) }) }
    }
}

@Composable internal fun QueuePanel(vm: LumaViewModel, playback: PlaybackUi, modifier: Modifier = Modifier) {
    var editOriginalOrder by rememberSaveable(playback.shuffle) { mutableStateOf(false) }
    val showPlaybackOrder = playback.shuffle && !editOriginalOrder
    val upcoming = playback.upcomingIndices
    val remaining = remember(playback.queue, playback.index, upcoming) {
        val shown = upcoming.toSet()
        playback.queue.indices.filter { it != playback.index && it !in shown }
    }
    LazyColumn(modifier) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TrackText(
                    if (editOriginalOrder) stringResource(R.string.player_queue_original) else stringResource(R.string.player_queue_up_next),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
                if (playback.shuffle) {
                    TextButton({ editOriginalOrder = !editOriginalOrder }) {
                        TrackText(if (editOriginalOrder) stringResource(R.string.player_queue_play_order) else stringResource(R.string.player_queue_edit_order), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (editOriginalOrder) {
                Text(stringResource(R.string.player_queue_shuffling), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            } else if (playback.shuffle || playback.repeat == Player.REPEAT_MODE_ONE) {
                val mode = when {
                    playback.shuffle && playback.repeat == Player.REPEAT_MODE_ONE -> stringResource(R.string.player_queue_shuffle_repeat_one)
                    playback.shuffle -> stringResource(R.string.player_queue_shuffle_order)
                    else -> stringResource(R.string.player_queue_repeating_one)
                }
                Text(mode, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            }
            if (!showPlaybackOrder) {
                val nextTitle = playback.nextItem?.mediaMetadata?.title?.toString()
                if (!nextTitle.isNullOrBlank()) {
                    val label = if (playback.repeat == Player.REPEAT_MODE_ONE) stringResource(R.string.player_queue_manual_next) else stringResource(R.string.player_queue_next)
                    TrackText("$label · $nextTitle", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
        }
        if (showPlaybackOrder) {
            queueRows(vm, playback, listOf(playback.index) + upcoming, reorder = false)
            if (remaining.isNotEmpty()) {
                item { Text(stringResource(R.string.player_queue_other), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 12.dp)) }
                queueRows(vm, playback, remaining, reorder = false)
            }
        } else {
            queueRows(vm, playback, playback.queue.indices.toList(), reorder = true)
        }
    }
}

private fun LazyListScope.queueRows(vm: LumaViewModel, playback: PlaybackUi, indices: List<Int>, reorder: Boolean) {
    val rows = indices.mapNotNull { index -> playback.queue.getOrNull(index)?.let { index to it } }
    items(rows, key = { (index, item) -> "${item.mediaId}-$index" }) { (index, item) ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable { vm.playback.skip(index, item) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val marker = when (index) {
                playback.index -> stringResource(R.string.player_queue_now_playing)
                playback.nextIndex -> if (playback.repeat == Player.REPEAT_MODE_ONE) stringResource(R.string.player_queue_manual_next) else stringResource(R.string.player_queue_next)
                else -> null
            }
            Column(Modifier.weight(1f)) {
                TrackText(item.mediaMetadata.title?.toString().orEmpty())
                if (marker != null) Text(marker, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            }
            if (reorder) {
                DragHandle(index, playback.queue.size, vm.playback::move)
                IconButton({ vm.playback.move(index, index - 1) }, enabled = index > 0) {
                    Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.player_queue_move_up))
                }
            }
            IconButton({ vm.playback.remove(index) }) { Icon(Icons.Rounded.Close, stringResource(R.string.player_queue_remove)) }
        }
    }
}
