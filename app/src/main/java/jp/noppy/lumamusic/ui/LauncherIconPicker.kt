package jp.noppy.lumamusic.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jp.noppy.lumamusic.LauncherIcon
import jp.noppy.lumamusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LauncherIconPicker() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var selected by remember(context) { mutableStateOf(LauncherIcon.selected(context)) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.icon_settings)

    CraftedRow(title, value = stringResource(selected.label), icon = Icons.Rounded.Apps, onClick = {
        failed = false
        open = true
    })
    if (open) CraftedSheet(title, { open = false }) {
        CraftedGroup(modifier = Modifier.selectableGroup()) {
            LauncherIcon.entries.forEachIndexed { index, icon ->
                if (index > 0) CraftedDivider()
                CraftedCheckRow(
                    stringResource(icon.label), icon == selected, enabled = !saving,
                    leading = { Image(painterResource(icon.preview), null, Modifier.size(44.dp)) },
                    onClick = {
                        if (icon != selected) {
                            saving = true
                            failed = false
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { icon.apply(context) }
                                    selected = icon
                                } catch (_: SecurityException) {
                                    failed = true
                                } catch (_: IllegalArgumentException) {
                                    failed = true
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    },
                )
            }
        }
        if (failed) CraftedNote(stringResource(R.string.icon_change_failed), error = true)
    }
}
