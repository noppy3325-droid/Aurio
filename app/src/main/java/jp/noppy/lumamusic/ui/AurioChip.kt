package jp.noppy.lumamusic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun AurioChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.heightIn(min = 48.dp).clip(LumaShapes.Pill)
            .selectable(selected, onClick = onClick, role = Role.Tab),
        contentAlignment = Alignment.Center,
    ) {
        TrackText(
            label,
            Modifier.clip(LumaShapes.Pill)
                .background(if (selected) colors.secondaryContainer else colors.surfaceVariant.copy(alpha = .58f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        )
    }
}
