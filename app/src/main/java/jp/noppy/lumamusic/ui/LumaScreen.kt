package jp.noppy.lumamusic.ui

import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.data.Preferences
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.Track
import jp.noppy.lumamusic.playback.PlaybackUi
import jp.noppy.lumamusic.update.InstallState
import jp.noppy.lumamusic.ui.audio.SoundSettingsScreen
import jp.noppy.lumamusic.ui.audio.AudioOutputPanel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable fun LumaScreen(vm: LumaViewModel, standby: StandbyController) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val studio by vm.studio.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    // Position is collected only by seek, lyrics, and mini-player composables.
    val playback by vm.playbackSummary.collectAsStateWithLifecycle()
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val output by vm.output.collectAsStateWithLifecycle()
    val scan by vm.scan.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val updateNotice by vm.updateNotice.collectAsStateWithLifecycle()
    val installState by vm.updates.installer.state.collectAsStateWithLifecycle()
    val selected = remember(tracks, playback.mediaId) { tracks.find { it.uri == playback.mediaId } }
    LaunchedEffect(selected?.uri, selected?.size, selected?.modified, selected?.detailState) { selected?.uri?.let { vm.ensureDetails(it) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::addFolder) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val pager = rememberPagerState { LumaTabs.size }
    val sheet = rememberPlayerSheetState()
    val libraryShuffle = remember { LibraryShuffleState() }
    var shuffleRipple by remember { mutableStateOf<Offset?>(null) }
    val playerVisible = playback.mediaId != null && sheet.active
    val playerCoversBars by remember(sheet) { derivedStateOf { sheet.progress > .92f } }
    val playerReachesStatusBar by remember(sheet) { derivedStateOf { sheet.progress == 1f } }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showUpdate by rememberSaveable { mutableStateOf(false) }
    var showSound by rememberSaveable { mutableStateOf(false) }
    var showSleepTimer by rememberSaveable { mutableStateOf(false) }
    var showOutput by remember { mutableStateOf(false) }
    var dockHeightPx by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        vm.feedback.collectLatest { snackbar.showSnackbar(it, duration = SnackbarDuration.Short) }
    }
    LaunchedEffect(vm) {
        vm.updateRequested.collect { requested ->
            if (requested) {
                standby.exit()
                showUpdate = true
                vm.updateRequested.value = false
            }
        }
    }
    val installSuccess = stringResource(R.string.update_installed, vm.updates.currentVersion)
    LaunchedEffect(installState) {
        if (installState is InstallState.Succeeded) {
            snackbar.showSnackbar(installSuccess, duration = SnackbarDuration.Short)
            vm.updates.installer.dismissResult()
        }
    }
    val tabState = rememberSaveableStateHolder()
    val navigationScope = rememberCoroutineScope()
    var tabChange by remember { mutableStateOf<Job?>(null) }
    var lensOwnsPointer by remember { mutableStateOf(false) }
    val quality = effectiveGlassQuality(prefs.glassQuality, prefs.reducedMotion)
    val reducedMotion = prefs.reducedMotion || quality == GlassQuality.REDUCED
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val canSwipeTabs = !playerVisible && !imeVisible
    val density = LocalDensity.current
    val dockScroll = remember(density) {
        with(density) { DockScroll(30.dp.toPx(), 18.dp.toPx()) }
    }
    val hasMiniPlayer = playback.mediaId != null && !imeVisible
    SideEffect { dockScroll.enabled = canSwipeTabs && hasMiniPlayer }
    LaunchedEffect(pager.settledPage, hasMiniPlayer, dockScroll) { dockScroll.expand() }
    val snapDistance = remember(pager, reducedMotion) {
        val adjacent = PagerSnapDistance.atMost(1)
        val acrossTabs = PagerSnapDistance.atMost((LumaTabs.size - 1).coerceAtLeast(1))
        object : PagerSnapDistance {
            override fun calculateTargetPage(
                startPage: Int,
                suggestedTargetPage: Int,
                velocity: Float,
                pageSize: Int,
                pageSpacing: Int,
            ): Int {
                // Pager provides the start-side edge of the visible interval in the fling direction.
                // settledPage may already be the nearest page after the drag releases.
                val travel = abs(pager.currentPage + pager.currentPageOffsetFraction - startPage)
                val speedInPages = abs(velocity) / (pageSize + pageSpacing).coerceAtLeast(1)
                val canSkip = !reducedMotion && travel >= .45f && speedInPages >= 2.4f
                if (!canSkip) {
                    // A zero-length approach leaves the final snap to the two visible bounds.
                    return adjacent.calculateTargetPage(startPage, suggestedTargetPage, velocity, pageSize, pageSpacing)
                }
                // The decay estimate is rounded down before Pager requests its final snap.
                // Give a deliberate fling enough approach distance to pass the adjacent tab.
                val target = if (velocity > 0) maxOf(suggestedTargetPage, startPage + 2)
                else minOf(suggestedTargetPage, startPage - 2)
                return acrossTabs.calculateTargetPage(startPage, target, velocity, pageSize, pageSpacing)
                    .coerceIn(0, LumaTabs.lastIndex)
            }
        }
    }
    val tabFling = if (reducedMotion) {
        PagerDefaults.flingBehavior(pager, pagerSnapDistance = snapDistance, snapPositionalThreshold = .32f, snapAnimationSpec = snap())
    } else {
        PagerDefaults.flingBehavior(pager, pagerSnapDistance = snapDistance, snapPositionalThreshold = .32f)
    }
    fun selectTab(index: Int) {
        focus.clearFocus()
        keyboard?.hide()
        tabChange?.cancel()
        if (!pager.isScrollInProgress && pager.settledPage == index) return
        tabChange = navigationScope.launch {
            if (reducedMotion) pager.scrollToPage(index)
            else pager.animateScrollToPage(index, animationSpec = spring(dampingRatio = .94f, stiffness = Spring.StiffnessMedium))
        }
    }
    val openSound = { standby.exit(); showSound = true }
    val openPlayer = {
        focus.clearFocus()
        keyboard?.hide()
        sheet.open()
    }
    val openSettings = { showSettings = true }
    LumaTheme(prefs.theme) {
        val scheme = MaterialTheme.colorScheme
        val dark = scheme.background == LumaColors.Dark
        val activity = LocalActivity.current
        val view = LocalView.current
        val displaysPlayer = playerVisible && studio == null && !showSound && !showSettings && !showUpdate && !standby.active
        val displaysStandby = standby.active && studio == null
        val lightStatusIcons = if (displaysPlayer && playerReachesStatusBar) sheet.lightStatusBarIcons else dark || displaysStandby
        val lightNavigationIcons = dark || (displaysPlayer && playerCoversBars) || displaysStandby
        SideEffect {
            activity?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !lightStatusIcons
                    isAppearanceLightNavigationBars = !lightNavigationIcons
                }
            }
        }
        CompositionLocalProvider(LocalGlassQuality provides quality, LocalReducedMotion provides reducedMotion, LocalContentColor provides scheme.onBackground) {
            Box(Modifier.fillMaxSize().background(scheme.background)) {
                // Register before child routes so detail/dialog back handlers take precedence.
                BackHandler(showUpdate || showSound || standby.armed || showSettings || playerVisible || pager.settledPage != 0) {
                    when {
                        showUpdate -> showUpdate = false
                        showSound -> showSound = false
                        standby.armed -> standby.exit()
                        showSettings -> showSettings = false
                        playerVisible -> sheet.close()
                        else -> selectTab(0)
                    }
                }
                when {
                    showUpdate -> Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        UpdateScreen(vm.updates, vm.playback::saveForUpdate) { showUpdate = false }
                    }
                    showSound -> Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        SoundSettingsScreen(vm, onOutput = { showOutput = true }) { showSound = false }
                    }
                    standby.active -> VinylStandbyScreen(
                        vm, playback, selected, users.any { it.uri == playback.mediaId && it.favorite },
                        prefs, standby, { showOutput = true }, openSound, output.bitPerfectVolumeRestricted,
                        onSleepTimer = { showSleepTimer = true },
                        coveredBySheet = showOutput || showSleepTimer,
                    )
                    showSettings -> Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        SettingsScreen(vm, prefs, folders, { picker.launch(null) }, { showOutput = true }, openSound,
                            updates = { showUpdate = true }, close = { showSettings = false },
                            sleepTimer = { showSleepTimer = true })
                    }
                    else -> {
                        val bottomContentPadding = with(LocalDensity.current) { dockHeightPx.toDp() } + LumaDock.ListClearance
                        val backgroundSemantics = if (playerVisible) Modifier.semantics { hideFromAccessibility() } else Modifier
                        val shuffleAnchor = libraryShuffle.anchor.takeIf {
                            canSwipeTabs && LumaTabs[pager.settledPage].key == "library" && !pager.isScrollInProgress
                        }
                        LiquidBackdropHost(Modifier.fillMaxSize().imePadding().then(backgroundSemantics), capture = shuffleAnchor != null, content = {
                            HorizontalPager(
                                state = pager,
                                modifier = Modifier.fillMaxSize().nestedScroll(dockScroll)
                                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                                userScrollEnabled = canSwipeTabs && !lensOwnsPointer,
                                flingBehavior = tabFling,
                                key = { LumaTabs[it].key },
                            ) { index ->
                                val tab = LumaTabs[index].key
                                tabState.SaveableStateProvider(tab) {
                                    val active = !playerVisible && pager.settledPage == index
                                    if (tab == "home") {
                                        HomeScreen(vm, tracks, users, playlists, { picker.launch(null) }, openPlayer,
                                            bottomContentPadding, active, updateNotice, openUpdate = { showUpdate = true },
                                            openSettings = openSettings)
                                    } else if (tab == "search") {
                                        SearchScreen(
                                            vm, tracks, folders, users, playlists, entries, { picker.launch(null) }, openPlayer,
                                            bottomContentPadding = bottomContentPadding,
                                            active = active,
                                        )
                                    } else {
                                        LibraryScreen(
                                            vm, tracks, folders, users, playlists, entries, { picker.launch(null) }, openPlayer,
                                            bottomContentPadding = bottomContentPadding,
                                            section = tab,
                                            settings = openSettings,
                                            active = active,
                                            shuffle = libraryShuffle.takeIf { tab == "library" },
                                        )
                                    }
                                }
                            }
                        }, overlay = {
                            val dockInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                                .union(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))
                            val miniPlayer: (@Composable (Modifier, MiniPlayerPresentation) -> Unit)? =
                                if (hasMiniPlayer) ({ dockModifier, presentation ->
                                    MiniPlayerRoute(vm, playback, selected, sheet, dockModifier, presentation)
                                }) else null
                            PlaybackDock(
                                pager, dockScroll.compact, canSwipeTabs, ::selectTab,
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    // Measure the complete dock, including its remaining bottom inset.
                                    // The common parent has already consumed the keyboard inset.
                                    .onSizeChanged { dockHeightPx = it.height }
                                    .windowInsetsPadding(dockInsets)
                                    .padding(
                                        start = LumaDock.HorizontalMargin,
                                        end = LumaDock.HorizontalMargin,
                                        bottom = LumaDock.BottomMargin,
                                    ),
                                miniPlayer = miniPlayer,
                                onExpandNavigation = dockScroll::expand,
                                onLensOwnershipChanged = { lensOwnsPointer = it },
                            )
                            if (shuffleAnchor != null) {
                                LibraryShuffleButton(
                                    enabled = playback.connected && libraryShuffle.tracks.isNotEmpty(),
                                    onHoldingChanged = { libraryShuffle.holding = it },
                                    modifier = Modifier.absoluteOffset {
                                        val radius = LibraryShuffleTouchSize.toPx() / 2f
                                        IntOffset((shuffleAnchor.x - radius).roundToInt(), (shuffleAnchor.y - radius).roundToInt())
                                    },
                                ) {
                                    vm.quickShuffle(libraryShuffle.tracks) {
                                        if (!reducedMotion) shuffleRipple = shuffleAnchor
                                        openPlayer()
                                    }
                                }
                            }
                        })
                        if (playback.mediaId != null) {
                            tabState.SaveableStateProvider("player-overlay") {
                                PlayerSheet(
                                    sheet, vm, playback, selected, users.any { it.uri == playback.mediaId && it.favorite },
                                    standby, { showOutput = true }, openSound, Modifier.matchParentSize(),
                                    onSleepTimer = { showSleepTimer = true },
                                    showVolumeBar = prefs.showPlayerVolumeBar,
                                )
                            }
                        }
                        shuffleRipple?.let { origin ->
                            LibraryShuffleRipple(origin, Modifier.matchParentSize()) { shuffleRipple = null }
                        }
                    }
                }
                val browsing = !showSound && !showSettings && !showUpdate && !standby.active && !playerVisible
                val feedbackAnchor = Modifier.align(Alignment.BottomCenter).imePadding()
                val feedbackPosition = if (browsing) {
                    feedbackAnchor.padding(bottom = with(LocalDensity.current) { dockHeightPx.toDp() })
                } else feedbackAnchor.navigationBarsPadding().padding(bottom = 12.dp)
                if (browsing && libraryShuffle.holding) {
                    Snackbar(feedbackPosition.padding(horizontal = 16.dp).padding(bottom = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }) {
                        Text(stringResource(R.string.shuffle_hold_hint))
                    }
                } else SnackbarHost(snackbar, feedbackPosition)
                if (showOutput) {
                    LaunchedEffect(Unit) { vm.refreshOutputs() }
                    AudioOutputPanel(output, selected, playback.playing, vm::selectOutput) { showOutput = false }
                }
                if (showSleepTimer) SleepTimerSheet(vm.playback) { showSleepTimer = false }
                studio?.let { route ->
                    key(route.track.uri) {
                        Surface(Modifier.matchParentSize().pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent() }
                        }, color = scheme.background) {
                            key(route.id) { StudioScreen(vm, route) { vm.closeStudio(route.id) } }
                        }
                    }
                }
                val error = message ?: playback.error ?: scan.message.takeIf { !scan.running }
                if (error != null) {
                    var dismissed by remember(error) { mutableStateOf(false) }
                    if (!dismissed) {
                        val dismiss = { dismissed = true; vm.dismissMessage() }
                        CraftedDialog(
                            title = stringResource(R.string.common_confirm),
                            onDismiss = dismiss,
                            confirmLabel = stringResource(R.string.common_close),
                            onConfirm = dismiss,
                        ) { Text(error) }
                    }
                }
            }
        }
    }
}

@Composable private fun MiniPlayerRoute(
    vm: LumaViewModel,
    playback: PlaybackUi,
    track: Track?,
    sheet: PlayerSheetState,
    modifier: Modifier,
    presentation: MiniPlayerPresentation,
) {
    val playbackState = vm.playback.state.collectAsStateWithLifecycle()
    val currentTrack = track?.takeIf { it.uri == playback.mediaId }
    val display = playback.copy(
        title = currentTrack?.title ?: playback.title,
        artist = currentTrack?.artist ?: playback.artist,
        artwork = playback.artwork ?: currentTrack?.artwork ?: currentTrack?.artworkThumbnail,
    )
    val scope = rememberCoroutineScope()
    val motion = remember(scope) { MiniPlayerMotion(scope) }
    val reduced = LocalReducedMotion.current
    val currentDisplay = rememberUpdatedState(display)
    val currentReduced = rememberUpdatedState(reduced)
    val progress = remember(playbackState, motion, currentDisplay, currentReduced) {
        derivedStateOf {
            val playing = playbackState.value
            val presented = motion.base.takeUnless { currentReduced.value } ?: currentDisplay.value
            if (presented.index == playing.index && presented.mediaId == playing.mediaId &&
                presented.mediaItemTransition == playing.mediaItemTransition
            ) {
                miniPlayerFraction(playing.position, playing.duration)
            } else null
        }
    }
    LaunchedEffect(display.index, display.mediaId) { motion.observe(display) }
    SideEffect { sheet.miniPresentation = presentation }
    LumaGlassMiniPlayer(
        display,
        progress,
        modifier = modifier.onGloballyPositioned { sheet.miniBounds = it.boundsInRoot() }
            .graphicsLayer { alpha = if (sheet.progress > 0f) 0f else 1f },
        trackGesture = Modifier.miniPlayerDrag(sheet, motion, currentDisplay, currentReduced, vm.playback),
        open = sheet::open,
        toggle = vm.playback::toggle,
        next = { vm.playback.next() },
        previous = { vm.playback.previousItem() },
        presentation = presentation,
    ) { idle ->
        MiniPlayerTracks(display, motion, reduced, presentation, idle && !sheet.active) { sheet.miniArtworkBounds = it }
    }
}

@Composable internal fun VolumeControl(bitPerfect: Boolean = false) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var volume by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    val fixed = audio.isVolumeFixed
    if (bitPerfect || fixed) {
        val label = if (bitPerfect) stringResource(R.string.volume_bit_perfect) else stringResource(R.string.volume_external)
        Text(label, Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.labelSmall)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.VolumeDown, null)
            LumaSlider(volume, { volume = it; audio.setStreamVolume(AudioManager.STREAM_MUSIC, it.toInt(), 0) },
                range = 0f..max.toFloat().coerceAtLeast(1f), modifier = Modifier.weight(1f), label = stringResource(R.string.common_volume))
            Icon(Icons.Rounded.VolumeUp, stringResource(R.string.common_volume))
        }
    }
}
