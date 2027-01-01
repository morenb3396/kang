package xyz.mpv.rex.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.ui.theme.KangGlassMode
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.LocalKangGlassMode
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable

enum class GroupPosition { FIRST, MIDDLE, LAST, ONLY }

@Composable
fun groupedItemShape(position: GroupPosition): CornerBasedShape {
    val outerShape = MaterialTheme.shapes.extraLarge
    val innerShape = MaterialTheme.shapes.extraSmall
    return when (position) {
        GroupPosition.FIRST -> {
            outerShape.copy(
                bottomStart = innerShape.bottomStart,
                bottomEnd = innerShape.bottomEnd,
            )
        }

        GroupPosition.MIDDLE -> {
            innerShape
        }

        GroupPosition.LAST -> {
            outerShape.copy(
                topStart = innerShape.topStart,
                topEnd = innerShape.topEnd,
            )
        }

        GroupPosition.ONLY -> {
            outerShape
        }
    }
}

@Composable
fun GroupedListItem(
    position: GroupPosition,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    color: Color? = null,
    tonalElevation: Dp = 1.dp,
    content: @Composable () -> Unit,
) {
    val shape = groupedItemShape(position)
    val glass = LocalKangGlassMode.current != KangGlassMode.Off
    val baseColor = color ?: MaterialTheme.colorScheme.surfaceContainerHigh
    if (glass) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .kangGlass(shape = shape, base = baseColor, tier = KangGlassTier.Card)
                .then(
                    if (onClick != null) {
                        Modifier.kangJellyClickable(enabled = enabled, targetScale = 0.98f, onClick = onClick)
                    } else {
                        Modifier
                    },
                ),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                content()
            }
        }
    } else if (onClick != null) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
                .fillMaxWidth()
                .clip(shape),
            shape = shape,
            color = baseColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = tonalElevation,
            shadowElevation = 0.dp,
        ) {
            content()
        }
    } else {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape),
            shape = shape,
            color = baseColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = tonalElevation,
            shadowElevation = 0.dp,
        ) {
            content()
        }
    }
}

@Composable
fun GroupedListColumn(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        content()
    }
}
