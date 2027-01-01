package xyz.mpv.rex.ui.player.controls.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CatchingPokemon
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.controls.LocalPlayerButtonsClickEvent
import xyz.mpv.rex.ui.theme.KangGlassMode
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.LocalKangGlassMode
import xyz.mpv.rex.ui.theme.controlColor
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyScale
import xyz.mpv.rex.ui.theme.spacing
import androidx.compose.foundation.interaction.collectIsPressedAsState
import org.koin.compose.koinInject

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalInControlsDock = staticCompositionLocalOf { false }

@Suppress("ModifierClickableOrder")
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ControlsButton(
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onDoubleClick: (() -> Unit)? = null,
  onLongClick: (() -> Unit)? = null,
  title: String? = null,
  color: Color? = null,
  isActive: Boolean = false,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val appearancePreferences = koinInject<AppearancePreferences>()
  val hideBackground by appearancePreferences.hidePlayerButtonsBackground.collectAsState()
  val enableGlassPref by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val enableGlass = enableGlassPref || LocalKangGlassMode.current != KangGlassMode.Off
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val inDock = LocalInControlsDock.current
  val clickEvent = LocalPlayerButtonsClickEvent.current

  val buttonShape = CircleShape

  val activeSurfaceColor = when {
    hideBackground -> Color.Transparent
    enableGlass -> Color.White.copy(alpha = 0.20f)
    matchTheme -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
    else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.90f)
  }

  val activeContentColor = when {
    enableGlass -> Color.White
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.secondary
      else MaterialTheme.colorScheme.onSecondaryContainer
    }
    else -> MaterialTheme.colorScheme.primary
  }

  val activeBorderColor = when {
    hideBackground -> null
    enableGlass -> BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))
    matchTheme -> BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
  }

  val normalSurfaceColor = when {
    inDock -> Color.Transparent
    enableGlass && !hideBackground -> Color.Transparent
    hideBackground -> Color.Transparent
    matchTheme -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
  }

  val normalContentColor = when {
    color != null -> color
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.primary
      else MaterialTheme.colorScheme.onPrimaryContainer
    }
    else -> if (hideBackground) controlColor else MaterialTheme.colorScheme.onSurface
  }

  val normalBorderColor = if (inDock || enableGlass || hideBackground) {
    null
  } else {
    BorderStroke(
      1.dp,
      if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
      else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
    )
  }

  val surfaceColor = if (isActive) activeSurfaceColor else normalSurfaceColor
  val contentColor = if (isActive) activeContentColor else normalContentColor
  val border = if (isActive) activeBorderColor else normalBorderColor

  val glassModifier = if (enableGlass && !inDock && !hideBackground) {
    Modifier.kangGlass(
      shape = buttonShape,
      base = if (isActive) MaterialTheme.colorScheme.primary else Color(0xFF141824),
      emphasized = true,
      darkSurface = true,
      tier = KangGlassTier.Chrome,
    )
  } else {
    Modifier
  }

  Surface(
    modifier =
      modifier
        .kangJellyScale(pressed = pressed, targetScale = 0.89f)
        .then(glassModifier)
        .clip(buttonShape)
        .combinedClickable(
          onClick = {
            clickEvent()
            onClick()
          },
          onDoubleClick = onDoubleClick?.let {
            {
              clickEvent()
              it()
            }
          },
          onLongClick = onLongClick,
          interactionSource = interactionSource,
          indication = ripple(),
        ),
    shape = buttonShape,
    color = if (enableGlass && !inDock && !hideBackground) Color.Transparent else surfaceColor,
    contentColor = if (enableGlass) (color ?: Color.White) else contentColor,
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
    border = if (enableGlass && !inDock && !hideBackground) null else border,
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      Icon(
        imageVector = icon,
        contentDescription = title,
        tint = when {
          color != null -> color
          hideBackground && isActive -> normalContentColor
          enableGlass -> if (isActive) MaterialTheme.colorScheme.primary else Color.White
          else -> contentColor
        },
        modifier =
          Modifier
            .padding(MaterialTheme.spacing.smaller)
            .size(24.dp)
            .align(Alignment.Center),
      )

      if (hideBackground && isActive) {
        androidx.compose.foundation.layout.Box(
          modifier =
            Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 3.dp)
              .size(width = 12.dp, height = 2.dp)
              .clip(CircleShape)
              .background(normalContentColor),
        )
      }
    }
  }
}

@Composable
fun ControlsGroup(
  modifier: Modifier = Modifier,
  shape: RoundedCornerShape = RoundedCornerShape(16.dp),
  content: @Composable RowScope.() -> Unit,
) {
  val appearancePreferences = koinInject<AppearancePreferences>()
  val hideBackground by appearancePreferences.hidePlayerButtonsBackground.collectAsState()
  val enableGlassPref by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val enableGlass = enableGlassPref || LocalKangGlassMode.current != KangGlassMode.Off
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val resolvedShape = if (enableGlass) CircleShape else shape

  val surfaceColor = when {
    hideBackground -> Color.Transparent
    enableGlass -> Color.Transparent
    matchTheme -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
  }

  val contentColor = when {
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.primary
      else MaterialTheme.colorScheme.onPrimaryContainer
    }
    else -> if (hideBackground) controlColor else MaterialTheme.colorScheme.onSurface
  }

  val borderColor = if (hideBackground || enableGlass) null else BorderStroke(
    1.dp,
    if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
  )

  val glassModifier = if (enableGlass && !hideBackground) {
    Modifier.kangGlass(
      shape = resolvedShape,
      base = Color(0xFF141824),
      emphasized = true,
      darkSurface = true,
      tier = KangGlassTier.Chrome,
    )
  } else {
    Modifier
  }

  CompositionLocalProvider(LocalInControlsDock provides true) {
    if (hideBackground) {
      Row(
        modifier = modifier.height(42.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
        content = content,
      )
    } else {
      Surface(
        modifier = modifier
          .height(42.dp)
          .then(glassModifier),
        shape = resolvedShape,
        color = surfaceColor,
        contentColor = if (enableGlass) Color.White else contentColor,
        border = borderColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
          content = content,
        )
      }
    }
  }
}

@Preview
@Composable
private fun PreviewControlsButton() {
  ControlsButton(
    Icons.Default.CatchingPokemon,
    onClick = {},
  )
}

