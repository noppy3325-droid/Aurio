package jp.noppy.lumamusic.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import jp.noppy.lumamusic.R

@Composable
internal fun CraftedPageHeader(title: String, onBack: () -> Unit, backLabel: String = stringResource(R.string.settings_back)) {
    CraftedPageHeader(title, onBack, backLabel) {}
}

@Composable
internal fun CraftedPageHeader(
    title: String,
    onBack: () -> Unit,
    backLabel: String = stringResource(R.string.settings_back),
    trailing: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        CraftedIconButton(Icons.AutoMirrored.Rounded.ArrowBack, backLabel, onBack)
        Text(
            title,
            Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
        )
        trailing()
    }
}

@Composable
internal fun CraftedGroup(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(
                title,
                Modifier.padding(horizontal = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Surface(
            shape = LumaShapes.Group,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun CraftedDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .12f),
    )
}

@Composable
internal fun CraftedNote(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun CraftedRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    titleWithBreaks: String? = null,
    valueWithBreaks: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val action = if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    CraftedRowLayout(
        title, subtitle, value, icon, enabled, action,
        titleWithBreaks = titleWithBreaks,
        valueWithBreaks = valueWithBreaks,
        trailing = trailing ?: if (onClick != null) {
            { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else null,
    )
}

@Composable
internal fun CraftedCheckRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    titleWithBreaks: String? = null,
    leading: @Composable (() -> Unit)? = null,
) {
    CraftedRowLayout(
        title, subtitle, null, icon, enabled,
        Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        leading = leading,
        titleWithBreaks = titleWithBreaks,
        trailing = {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
            }
        },
    )
}

@Composable
internal fun CraftedSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) = CraftedSwitchRow(title, checked, enabled, titleWithBreaks = null, onChange = onChange)

@Composable
internal fun CraftedSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    titleWithBreaks: String?,
    onChange: (Boolean) -> Unit,
) {
    CraftedRowLayout(
        title, null, null, null, enabled,
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        titleWithBreaks = titleWithBreaks,
    ) {
        val colors = MaterialTheme.colorScheme
        val reduced = LocalReducedMotion.current
        val thumbOffset by animateDpAsState(
            if (checked) 19.dp else 3.dp,
            animationSpec = if (reduced) snap() else tween(AurioMotion.ControlMillis),
            label = "switch thumb",
        )
        val track by animateColorAsState(
            if (checked) colors.primary.copy(alpha = if (enabled) 1f else .38f)
            else colors.outline.copy(alpha = if (enabled) 1f else .30f),
            animationSpec = if (reduced) snap() else tween(AurioMotion.ControlMillis),
            label = "switch track",
        )
        Box(Modifier.size(44.dp, 28.dp).background(track, CircleShape), contentAlignment = Alignment.CenterStart) {
            val thumb = if (checked) colors.onPrimary else colors.surface
            Box(Modifier.offset(x = thumbOffset).size(22.dp).background(thumb, CircleShape))
        }
    }
}

@Composable
private fun CraftedRowLayout(
    title: String,
    subtitle: String?,
    value: String?,
    icon: ImageVector?,
    enabled: Boolean,
    modifier: Modifier,
    leading: @Composable (() -> Unit)? = null,
    titleWithBreaks: String? = null,
    valueWithBreaks: String? = null,
    trailing: @Composable (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val alpha = if (enabled) 1f else .44f
    val titleStyle = MaterialTheme.typography.titleMedium
    val detailStyle = MaterialTheme.typography.bodySmall
    val detailColor = colors.onSurfaceVariant.copy(alpha = alpha)
    val gap = 12.dp
    val gapPx = with(LocalDensity.current) { gap.roundToPx() }
    val textMeasurer = rememberTextMeasurer()
    val announcesValue = value != null && modifier != Modifier
    Row(
        modifier.fillMaxWidth().heightIn(min = 54.dp)
            .semantics {
                if (announcesValue && value != null) stateDescription = value
            }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (leading != null) leading()
        else if (icon != null) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(22.dp), tint = detailColor)
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = constraints.maxWidth
            val layout = remember(textMeasurer, title, titleWithBreaks, value, valueWithBreaks, titleStyle, detailStyle, width, gapPx) {
                textMeasurer.craftedRowText(title, titleWithBreaks, value, valueWithBreaks, titleStyle, detailStyle, width, gapPx)
            }
            val valueForTextSemantics = if (announcesValue) null else value
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CraftedRowLabel(
                        layout.title, title,
                        style = titleStyle,
                        color = colors.onSurface.copy(alpha = alpha),
                    )
                    if (subtitle != null) Text(subtitle, color = detailColor, style = detailStyle)
                    if (!layout.inline && layout.value != null) {
                        CraftedRowLabel(layout.value, valueForTextSemantics, detailStyle, detailColor)
                    }
                }
                if (layout.inline && layout.value != null) {
                    CraftedRowLabel(layout.value, valueForTextSemantics, detailStyle, detailColor)
                }
            }
        }
        trailing?.invoke()
    }
}

private data class CraftedRowText(val title: String, val value: String?, val inline: Boolean)

private fun TextMeasurer.craftedRowText(
    title: String,
    titleWithBreaks: String?,
    value: String?,
    valueWithBreaks: String?,
    titleStyle: TextStyle,
    valueStyle: TextStyle,
    width: Int,
    gap: Int,
): CraftedRowText {
    val titleWidth = measure(title, titleStyle, softWrap = false).size.width
    val valueLayout = value?.let { measure(it, valueStyle, softWrap = false) }
    val valueWidth = valueLayout?.size?.width ?: 0
    if (valueLayout != null) {
        val inlineTitleWidth = (width - valueWidth) - gap
        if (valueLayout.lineCount == 1 && valueWidth <= width / 2 && inlineTitleWidth >= 0) {
            if (titleWidth <= inlineTitleWidth) return CraftedRowText(title, value, inline = true)
            // Break beside the value only when giving the title the full width would still wrap it.
            if (titleWidth > width && titleWithBreaks != null &&
                measure(titleWithBreaks, titleStyle, softWrap = false).size.width <= inlineTitleWidth
            ) {
                return CraftedRowText(titleWithBreaks, value, inline = true)
            }
        }
    }
    val visibleTitle = if (titleWidth <= width) title else titleWithBreaks
        ?.takeIf { measure(it, titleStyle, softWrap = false).size.width <= width } ?: title
    val visibleValue = if (valueWithBreaks != null && valueWidth > width &&
        measure(valueWithBreaks, valueStyle, softWrap = false).size.width <= width
    ) valueWithBreaks else value
    return CraftedRowText(visibleTitle, visibleValue, inline = false)
}

@Composable
private fun CraftedRowLabel(displayedText: String, accessibleText: String?, style: TextStyle, color: Color) {
    if (displayedText == accessibleText) {
        Text(displayedText, style = style, color = color)
    } else {
        Box(Modifier.clearAndSetSemantics { if (accessibleText != null) text = AnnotatedString(accessibleText) }) {
            Text(displayedText, style = style, color = color)
        }
    }
}

@Composable
internal fun CraftedIconButton(icon: ImageVector, label: String, onClick: () -> Unit, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = if (error) colors.error else colors.onSurface)
    }
}

@Composable
internal fun CraftedButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val foreground = when {
        !enabled -> colors.onSurface.copy(alpha = .45f)
        primary && destructive -> colors.onError
        primary -> colors.onPrimary
        destructive -> colors.error
        else -> colors.onSurface
    }
    val background = when {
        !enabled -> colors.onSurface.copy(alpha = .06f)
        primary && destructive -> colors.error
        primary -> colors.primary
        else -> colors.onSurface.copy(alpha = .07f)
    }
    Box(
        modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(LumaShapes.Pill)
            .clickable(interactionSource = interactions, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .aurioPressScale(interactions).background(background)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun CraftedChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val foreground = when {
        !enabled -> colors.onSurface.copy(alpha = .44f)
        selected -> colors.onPrimary
        else -> colors.onSurface
    }
    val background = if (selected && enabled) colors.primary else colors.onSurface.copy(alpha = .07f)
    Row(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(LumaShapes.Pill)
            .selectable(selected, interactions, LocalIndication.current, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .aurioPressScale(interactions).background(background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = foreground)
        Text(label, color = foreground, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun CraftedInput(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value, onChange, modifier, enabled = enabled, label = { Text(label) },
        isError = error, supportingText = supportingText, singleLine = true,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        shape = LumaShapes.Search,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.onSurface.copy(alpha = .06f),
            unfocusedContainerColor = colors.onSurface.copy(alpha = .06f),
            disabledContainerColor = colors.onSurface.copy(alpha = .05f),
            errorContainerColor = colors.error.copy(alpha = .08f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CraftedSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val height = LocalConfiguration.current.screenHeightDp.dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 560.dp,
        shape = LumaShapes.Sheet,
        containerColor = colors.background,
        contentColor = colors.onBackground,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = .42f),
        dragHandle = {
            Box(
                Modifier.padding(top = 9.dp, bottom = 3.dp).size(34.dp, 4.dp)
                    .background(colors.onBackground.copy(alpha = .26f), CircleShape),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = height * .92f).imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                CraftedIconButton(Icons.Rounded.Close, stringResource(R.string.common_close), onDismiss)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun CraftedDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String? = null,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismiss) {
        Surface(shape = LumaShapes.Dialog, color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * .82f).imePadding()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (dismissLabel != null) CraftedButton(dismissLabel, onDismiss)
                    CraftedButton(confirmLabel, onConfirm, primary = true, enabled = confirmEnabled, destructive = destructive)
                }
            }
        }
    }
}
