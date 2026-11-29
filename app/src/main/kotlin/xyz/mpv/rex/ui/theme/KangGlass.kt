package xyz.mpv.rex.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

enum class KangGlassMode(val label: String) {
  Soft("柔和"), Clear("通透"), Off("关闭"),
}

internal val LocalKangGlassMode = compositionLocalOf { KangGlassMode.Soft }

@Composable
internal fun kangChromeColor(base: Color): Color = when (LocalKangGlassMode.current) {
  KangGlassMode.Soft -> base.copy(alpha = 0.84f)
  KangGlassMode.Clear -> base.copy(alpha = 0.68f)
  KangGlassMode.Off -> base
}

@Composable
internal fun Modifier.kangAmbientBackground(): Modifier {
  val colors = MaterialTheme.colorScheme
  if (LocalKangGlassMode.current == KangGlassMode.Off) return background(colors.background)
  val isLight = colors.background.luminance() > 0.5f
  return drawWithCache {
    val primaryGlow = Brush.radialGradient(
      colors = listOf(
        lerp(colors.background, colors.primaryContainer, if (isLight) 0.58f else 0.42f),
        Color.Transparent,
      ),
      center = Offset(size.width * 0.14f, size.height * 0.04f),
      radius = maxOf(size.width * 0.95f, size.height * 0.52f, 1f),
    )
    val secondaryGlow = Brush.radialGradient(
      colors = listOf(
        lerp(colors.background, colors.tertiaryContainer, if (isLight) 0.46f else 0.30f),
        Color.Transparent,
      ),
      center = Offset(size.width * 0.88f, size.height * 0.78f),
      radius = maxOf(size.width * 0.85f, size.height * 0.48f, 1f),
    )
    onDrawBehind {
      drawRect(colors.background)
      drawRect(primaryGlow)
      drawRect(secondaryGlow)
    }
  }
}

@Composable
internal fun Modifier.kangGlass(
  shape: Shape,
  base: Color = MaterialTheme.colorScheme.surfaceContainer,
  emphasized: Boolean = false,
  backdrop: KangBackdrop? = null,
  darkSurface: Boolean = false,
): Modifier {
  val mode = LocalKangGlassMode.current
  if (mode == KangGlassMode.Off) return clip(shape).background(base)
  val colors = MaterialTheme.colorScheme
  val isLight = !darkSurface && colors.background.luminance() > 0.5f
  val opacity = when (mode) {
    KangGlassMode.Clear -> if (isLight) 0.64f else 0.58f
    KangGlassMode.Soft -> if (isLight) 0.84f else 0.78f
    KangGlassMode.Off -> 1f
  }
  val topTint = if (darkSurface) {
    lerp(base, Color.White, if (emphasized) 0.14f else 0.06f)
  } else {
    lerp(base, colors.primaryContainer, if (emphasized) 0.44f else 0.16f)
  }
  val specular = if (isLight) Color.White else if (darkSurface) Color.White else colors.primaryContainer
  val sheenAlpha = when {
    mode == KangGlassMode.Clear && isLight -> 0.56f
    mode == KangGlassMode.Clear -> 0.14f
    isLight -> 0.36f
    else -> 0.09f
  }
  val fill = Brush.linearGradient(
    colors = listOf(
      lerp(topTint, specular, sheenAlpha * 0.55f).copy(alpha = (opacity + 0.06f).coerceAtMost(0.95f)),
      topTint.copy(alpha = opacity),
      base.copy(alpha = (opacity - 0.04f).coerceAtLeast(0.45f)),
    ),
  )
  val rim = Brush.linearGradient(
    colors = listOf(
      if (isLight) Color.White.copy(alpha = if (mode == KangGlassMode.Clear) 0.78f else 0.62f)
      else Color.White.copy(alpha = if (mode == KangGlassMode.Clear) 0.22f else 0.16f),
      if (darkSurface) Color.White.copy(alpha = 0.08f)
      else colors.outlineVariant.copy(alpha = if (mode == KangGlassMode.Clear) 0.26f else 0.18f),
      if (darkSurface) Color.White.copy(alpha = 0.04f)
      else colors.onSurface.copy(alpha = if (isLight) 0.08f else 0.12f),
    ),
  )
  val frosted = if (backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    Modifier.blurKangBackdrop(backdrop, mode)
  } else Modifier
  return clip(shape).then(frosted).background(fill).border(1.dp, rim, shape)
}

@Stable
internal class KangBackdrop(val graphics: GraphicsLayer) {
  var origin by mutableStateOf(Offset.Zero)
}

@Composable
internal fun rememberKangBackdrop(): KangBackdrop {
  val layer = rememberGraphicsLayer()
  return remember(layer) { KangBackdrop(layer) }
}

internal fun Modifier.recordKangBackdrop(backdrop: KangBackdrop): Modifier =
  onGloballyPositioned { backdrop.origin = it.positionInRoot() }.drawWithContent {
    backdrop.graphics.record { this@drawWithContent.drawContent() }
    drawLayer(backdrop.graphics)
  }

@Composable
private fun Modifier.blurKangBackdrop(backdrop: KangBackdrop, mode: KangGlassMode): Modifier {
  val frost = rememberGraphicsLayer()
  var target by remember { mutableStateOf(Offset.Zero) }
  return onGloballyPositioned { target = it.positionInRoot() }.drawWithCache {
    val radius = (if (mode == KangGlassMode.Clear) 18.dp else 25.dp).toPx()
    frost.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
    onDrawBehind {
      if (backdrop.graphics.size.width > 0) {
        val offset = backdrop.origin - target
        frost.record {
          translate(offset.x, offset.y) { drawLayer(backdrop.graphics) }
        }
        drawLayer(frost)
      }
    }
  }
}
