package jp.noppy.lumamusic.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.update.AurioReleasesUrl
import jp.noppy.lumamusic.update.CheckPhase
import jp.noppy.lumamusic.update.InstallFailure
import jp.noppy.lumamusic.update.InstallState
import jp.noppy.lumamusic.update.NoticeDeferral
import jp.noppy.lumamusic.update.TransferPhase
import jp.noppy.lumamusic.update.UpdateManager
import jp.noppy.lumamusic.update.UpdateNotifier
import jp.noppy.lumamusic.update.UpdateProblem
import java.text.DateFormat
import java.util.Date

@Composable
internal fun UpdateScreen(updates: UpdateManager, savePlayback: suspend () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state by updates.state.collectAsStateWithLifecycle()
    val installer = updates.installer
    val install by installer.state.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var confirmMobile by rememberSaveable { mutableStateOf(false) }
    var confirmInstall by rememberSaveable { mutableStateOf<String?>(null) }
    var installTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var permissionTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var installingFromHere by rememberSaveable { mutableStateOf(false) }
    var externalError by remember { mutableStateOf(false) }
    var installLaunchError by remember { mutableStateOf(false) }
    val requestInstall = { digest: String ->
        installTarget = digest
        installingFromHere = true
        installLaunchError = false
        updates.install(digest, savePlayback)
    }
    val installPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Settings does not define an activity result; check the actual permission again.
        val target = permissionTarget
        permissionTarget = null
        if (target != null && installer.canInstall()) requestInstall(target)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) updates.setNotifications(true)
    }
    val launchExternal = { intent: Intent ->
        externalError = !launchSafely {
            activity?.startActivity(intent)
            activity != null
        }
    }
    val openConfirmation = {
        installingFromHere = false
        installLaunchError = !launchSafely {
            activity?.let { host -> installer.launchConfirmation(host::startActivity) } == true
        }
    }
    LaunchedEffect(install, lifecycle, installingFromHere) {
        if (installingFromHere && install == InstallState.AwaitingUserAction && lifecycle == Lifecycle.State.RESUMED) {
            openConfirmation()
        }
    }
    val busy = state.installRequested || install == InstallState.Preparing ||
        install == InstallState.Installing || install == InstallState.AwaitingUserAction || install == InstallState.Confirming
    val showInstall = install != InstallState.Idle || state.installRequested
    val candidate = state.candidate
    val locale = LocalConfiguration.current.locales[0]
    val lastChecked = remember(state.lastChecked, locale) {
        state.lastChecked.takeIf { it > 0 }?.let {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(it))
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = LumaSpacing.Page, end = LumaSpacing.Page, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UpdatePageHeader(close)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UpdateCard {
                Text(stringResource(R.string.update_current, updates.currentVersion), style = MaterialTheme.typography.titleMedium)
                val unknown = stringResource(R.string.update_not_checked)
                Text(stringResource(R.string.update_latest, state.latestVersion ?: unknown))
                Text(stringResource(R.string.update_last_checked, lastChecked ?: unknown), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (state.check) {
                    CheckPhase.Idle, CheckPhase.Available -> Unit
                    CheckPhase.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    CheckPhase.UpToDate -> Text(stringResource(R.string.update_up_to_date))
                    CheckPhase.Failed -> Text(stringResource(updateProblemText(state.checkProblem)), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(updates::refresh, enabled = state.check != CheckPhase.Checking && !state.transferring && !busy) {
                    Text(stringResource(R.string.update_check))
                }
            }

            if (candidate != null || showInstall) UpdateCard {
                if (candidate != null) {
                    val size = Formatter.formatFileSize(context, candidate.size)
                    Text(stringResource(R.string.update_notification_title, candidate.versionName), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.update_size, size))
                    if (candidate.notes.isNotBlank()) {
                        Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.titleSmall)
                        Text(candidate.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                    when (state.transfer) {
                        TransferPhase.Downloading -> {
                            val progress = (state.bytes.toDouble() / candidate.size).toFloat().coerceIn(0f, 1f)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.update_received, Formatter.formatFileSize(context, state.bytes), size))
                            TextButton(updates::cancelDownload) { Text(stringResource(R.string.update_cancel)) }
                        }
                        TransferPhase.Verifying -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(R.string.update_verifying))
                            TextButton(updates::cancelDownload) { Text(stringResource(R.string.update_cancel)) }
                        }
                        TransferPhase.Ready -> {
                            Button({ confirmInstall = candidate.sha256 }, enabled = !busy && install != InstallState.AwaitingPermission) {
                                Text(stringResource(R.string.update_install))
                            }
                        }
                        TransferPhase.Idle, TransferPhase.Cancelled, TransferPhase.Failed -> {
                            if (state.transfer == TransferPhase.Failed) Text(stringResource(updateProblemText(state.transferProblem)),
                                color = MaterialTheme.colorScheme.error)
                            if (state.transfer == TransferPhase.Cancelled) Text(stringResource(R.string.update_download_cancelled))
                            Button(
                                onClick = {
                                    if (updates.needsMobileConfirmation()) confirmMobile = true
                                    else updates.download(mobileConfirmed = false)
                                },
                                enabled = state.check != CheckPhase.Checking && !busy,
                            ) {
                                Text(stringResource(if (state.transfer == TransferPhase.Idle) R.string.update_download else R.string.update_retry_download))
                            }
                        }
                    }
                }

                when (val result = if (state.installRequested) InstallState.Preparing else install) {
                    InstallState.Idle -> Unit
                    InstallState.AwaitingPermission -> {
                        Text(stringResource(R.string.update_unknown_sources))
                        TextButton({
                            permissionTarget = installTarget
                            installLaunchError = !launchSafely {
                                installPermission.launch(installer.permissionIntent())
                                true
                            }
                            if (installLaunchError) permissionTarget = null
                        }) { Text(stringResource(R.string.update_device_settings)) }
                        TextButton({
                            installTarget = null
                            installingFromHere = false
                            installLaunchError = false
                            installer.cancel()
                        }) { Text(stringResource(R.string.update_cancel)) }
                    }
                    InstallState.Preparing -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_preparing))
                    }
                    InstallState.AwaitingUserAction -> {
                        TextButton(openConfirmation) { Text(stringResource(R.string.update_open_confirmation)) }
                        TextButton(installer::cancel) { Text(stringResource(R.string.update_cancel)) }
                    }
                    InstallState.Confirming -> {
                        Text(stringResource(R.string.update_installing))
                        TextButton(installer::cancel) { Text(stringResource(R.string.update_cancel)) }
                    }
                    InstallState.Installing -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_processing))
                        TextButton(installer::cancel) { Text(stringResource(R.string.update_cancel)) }
                    }
                    InstallState.Cancelled -> Text(stringResource(R.string.update_install_cancelled))
                    is InstallState.Succeeded -> Text(stringResource(R.string.update_installed, updates.currentVersion))
                    is InstallState.Failed -> Text(stringResource(installFailureText(result.reason)), color = MaterialTheme.colorScheme.error)
                }
                if (installLaunchError && (install == InstallState.AwaitingPermission || install == InstallState.AwaitingUserAction)) {
                    Text(stringResource(R.string.update_cannot_open), color = MaterialTheme.colorScheme.error)
                }
                if (candidate != null) {
                    when (state.noticeDeferral) {
                        NoticeDeferral.Postponed -> Text(stringResource(R.string.update_postponed))
                        NoticeDeferral.Skipped -> Text(stringResource(R.string.update_skipped))
                        null -> Unit
                    }
                    if (state.noticeDeferral != NoticeDeferral.Skipped) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.noticeDeferral == null) {
                                TextButton({ updates.postpone(skip = false) }, enabled = !busy) {
                                    Text(stringResource(R.string.update_later))
                                }
                            }
                            TextButton({ updates.postpone(skip = true) }, enabled = !busy) {
                                Text(stringResource(R.string.update_skip))
                            }
                        }
                    }
                }
            }

            CraftedGroup {
                CraftedSwitchRow(stringResource(R.string.update_auto_check), state.autoCheck, onChange = updates::setAutoCheck)
                CraftedDivider()
                CraftedSwitchRow(stringResource(R.string.update_notifications), state.notifications) { enabled ->
                    updates.setNotifications(enabled)
                    if (enabled && Build.VERSION.SDK_INT >= 33 && !UpdateNotifier.allowed(context)) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                if (state.notifications && !UpdateNotifier.allowed(context)) {
                    TextButton({
                        launchExternal(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }) { Text(stringResource(R.string.update_notification_settings)) }
                }
                CraftedDivider()
                CraftedSwitchRow(
                    stringResource(R.string.update_wifi_only), state.wifiOnly,
                    titleWithBreaks = stringResource(R.string.update_wifi_only_wrap),
                    onChange = updates::setWifiOnly,
                )
            }
            TextButton({ launchExternal(Intent(Intent.ACTION_VIEW, Uri.parse(AurioReleasesUrl))) }) {
                Text(stringResource(R.string.update_github))
            }
            if (externalError) Text(stringResource(R.string.update_cannot_open), color = MaterialTheme.colorScheme.error)
        }
    }

    if (candidate != null && confirmMobile) CraftedDialog(
        title = stringResource(R.string.update_mobile_title),
        onDismiss = { confirmMobile = false },
        confirmLabel = stringResource(R.string.update_download),
        onConfirm = { confirmMobile = false; updates.download(mobileConfirmed = true) },
        dismissLabel = stringResource(R.string.update_cancel),
    ) { Text(stringResource(R.string.update_mobile_explanation, Formatter.formatFileSize(context, candidate.size))) }
    if (candidate != null && confirmInstall == candidate.sha256) CraftedDialog(
        title = stringResource(R.string.update_install_title, candidate.versionName),
        onDismiss = { confirmInstall = null },
        confirmLabel = stringResource(R.string.update_install),
        onConfirm = {
            confirmInstall = null
            requestInstall(candidate.sha256)
        },
        dismissLabel = stringResource(R.string.update_cancel),
    ) { Text(stringResource(R.string.update_install_explanation)) }
}

@Composable
private fun UpdatePageHeader(close: () -> Unit) {
    TextButton(
        onClick = close,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
        contentPadding = PaddingValues(end = 12.dp),
    ) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.update_back))
    }

    val title = stringResource(R.string.update_title)
    val wrappedTitle = stringResource(R.string.crafted_settings_update_wrap)
    val style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, lineHeight = 38.sp)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val availableWidth = constraints.maxWidth
        val visibleTitle = if (measurer.measure(title, style, softWrap = false).size.width <= availableWidth) {
            title
        } else {
            wrappedTitle
        }
        Box(Modifier.clearAndSetSemantics {
            heading()
            text = AnnotatedString(title)
        }) {
            Text(visibleTitle, style = style)
        }
    }
}

@Composable
private fun UpdateCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    CraftedGroup {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

private fun updateProblemText(problem: UpdateProblem?): Int = when (problem) {
    UpdateProblem.RateLimit -> R.string.update_problem_rate
    UpdateProblem.Release -> R.string.update_problem_release
    UpdateProblem.Compatibility -> R.string.update_problem_compatibility
    UpdateProblem.Storage -> R.string.update_problem_storage
    UpdateProblem.Integrity -> R.string.update_problem_integrity
    UpdateProblem.Wifi -> R.string.update_problem_wifi
    UpdateProblem.Network, null -> R.string.update_problem_network
}

private inline fun launchSafely(action: () -> Boolean): Boolean = try {
    action()
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private fun installFailureText(failure: InstallFailure): Int = when (failure) {
    InstallFailure.INVALID_APK -> R.string.update_problem_integrity
    InstallFailure.SAVE_PLAYBACK -> R.string.update_problem_playback
    InstallFailure.STORAGE -> R.string.update_problem_storage
    InstallFailure.BLOCKED -> R.string.update_unknown_sources
    InstallFailure.CONFLICT -> R.string.update_problem_conflict
    InstallFailure.INCOMPATIBLE -> R.string.update_problem_compatibility
    InstallFailure.INTERRUPTED, InstallFailure.SYSTEM -> R.string.update_problem_install
    InstallFailure.UPDATE_CHANGED -> R.string.update_problem_changed
}
