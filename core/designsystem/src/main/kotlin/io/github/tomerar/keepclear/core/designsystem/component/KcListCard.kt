// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.tomerar.keepclear.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.tomerar.keepclear.core.designsystem.KcIcons
import io.github.tomerar.keepclear.core.designsystem.KcLane
import io.github.tomerar.keepclear.core.designsystem.KcShapes
import io.github.tomerar.keepclear.core.designsystem.KcSpacing
import io.github.tomerar.keepclear.core.designsystem.KeepClearTheme

private val RowIcon = 40.dp

/**
 * Several entries on one sheet of paper (maintenance S11a): [rows] with a thin line between them, instead of a card
 * for each. Nothing is drawn without rows.
 */
@Composable
fun KcListCard(rows: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    if (rows.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = KcShapes.card,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            rows.forEachIndexed { i, row ->
                if (i > 0) {
                    HorizontalDivider(
                        Modifier.padding(start = KcSpacing.m + RowIcon + KcSpacing.m, end = KcSpacing.m),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
                row()
            }
        }
    }
}

/**
 * One entry of a [KcListCard]: a [badge] (decorative), [title], [numbers] in tabular figures and a [supporting] line.
 * With [onClick] the whole row is one button with a chevron; without it the row only informs. TalkBack reads one label.
 */
@Composable
fun KcListRow(
    title: String,
    modifier: Modifier = Modifier,
    numbers: String? = null,
    supporting: String? = null,
    numbersColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    supportingModifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
) {
    val target = if (onClick == null) {
        modifier.semantics(mergeDescendants = true) { }
    } else {
        modifier.clickable(role = Role.Button, onClick = onClick)
    }
    Row(
        modifier = target.fillMaxWidth().heightIn(min = 64.dp)
            .padding(horizontal = KcSpacing.m, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcSpacing.m),
    ) {
        badge?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (numbers != null) Text(numbers, style = KeepClearTheme.type.number, color = numbersColor)
            if (supporting != null) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = supportingModifier,
                )
            }
        }
        if (onClick != null) {
            Icon(KcIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A lane as one compact row (S11a): the same icon, name and colours as [LaneCard], without its text and pictures. */
@Composable
fun LaneRow(
    lane: KcLane,
    title: String,
    modifier: Modifier = Modifier,
    numbers: String? = null,
    supporting: String? = null,
    onClick: (() -> Unit)? = null,
) = KcListRow(
    title = title,
    modifier = modifier,
    numbers = numbers,
    supporting = supporting,
    numbersColor = KeepClearTheme.colors.lane(lane).accent,
    onClick = onClick,
    badge = { LaneBadge(lane) },
)

/** The icon of a [KcListRow] that is no lane: neutral, and decorative. */
@Composable
fun RowBadge(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(RowIcon).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}
