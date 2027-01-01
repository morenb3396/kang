package xyz.mpv.rex.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

enum class KangGlassMode(val label: String) {
  Soft("柔和"), Clear("通透"), Off("关闭"),
}

/**
 * Apple iOS 26 Frost-Balanced two-tier material hierarchy:
 * - [Card]: Balanced frosted glass for list rows, grouped settings, and content cards (razor-sharp legibility).
 * - [Chrome]: High-refraction clear optical liquid glass for floating bars, bottom dock, dialogs, sheets, and player HUD.
 */
enum class KangGlassTier {
  Card,
  Chrome,
}

internal val LocalKangGlassMode = compositionLocalOf { KangGlassMode.Soft }

/**
 * Ambient sibling [LayerBackdrop] behind scrolling lists (used by [KangGlassTier.Card] items).
 */
internal val LocalKangLayerBackdrop = compositionLocalOf<LayerBackdrop?> { null }

/**
 * Live screen-content [LayerBackdrop] recording scrolling content + ambient canvas
 * (used by floating bars, bottom tabs, dialogs, sheets, and HUD overlays to optically refract
 * real scrolling thumbnails and text underneath).
 */
internal val LocalKangChromeBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
internal fun kangPreferredChromeBackdrop(): Backdrop? =
  LocalKangChromeBackdrop.current ?: LocalKangLayerBackdrop.current

@Composable
internal fun kangChromeColor(base: Color): Color = when (LocalKangGlassMode.current) {
  KangGlassMode.Soft -> base.copy(alpha = 0.72f)
  KangGlassMode.Clear -> base.copy(alpha = 0.52f)
  KangGlassMode.Off -> base
}

/**
 * Apple iOS 26 luminous porcelain-ice (light) & obsidian-sapphire (dark) aurora canvas.
 * Rich layered tonal pools give real Kyant0 Liquid Glass lenses authentic color depth & chromatic
 * refraction across every screen while keeping text contrast crisp and dark mode pure.
 */
@Composable
internal fun Modifier.kangAmbientBackground(): Modifier {
  val colors = MaterialTheme.colorScheme
  if (LocalKangGlassMode.current == KangGlassMode.Off) return background(colors.background)
  val isLight = colors.background.luminance() > 0.5f
  return drawWithCache {
    val baseBg = if (isLight) Color(0xFFEDF2FA) else Color(0xFF060912)
    val orb1Color = if (isLight) {
      lerp(Color(0xFFC2DCFF), colors.primaryContainer, 0.35f).copy(alpha = 0.85f)
    } else {
      lerp(Color(0xFF173D82), colors.primaryContainer, 0.30f).copy(alpha = 0.58f)
    }
    val orb2Color = if (isLight) {
      lerp(Color(0xFFDDD1FF), colors.tertiaryContainer, 0.38f).copy(alpha = 0.72f)
    } else {
      lerp(Color(0xFF341E6E), colors.tertiaryContainer, 0.30f).copy(alpha = 0.48f)
    }
    val orb3Color = if (isLight) {
      Color(0xFFBFEFFF).copy(alpha = 0.64f)
    } else {
      Color(0xFF0B4666).copy(alpha = 0.44f)
    }
    val orb4Color = if (isLight) {
      Color(0xFFFFDDF0).copy(alpha = 0.36f)
    } else {
      Color(0xFF1F2752).copy(alpha = 0.36f)
    }

    val topLeftGlow = Brush.radialGradient(
      colors = listOf(orb1Color, Color.Transparent),
      center = Offset(size.width * 0.14f, size.height * 0.07f),
      radius = maxOf(size.width * 0.94f, size.height * 0.48f, 1f),
    )
    val midRightGlow = Brush.radialGradient(
      colors = listOf(orb3Color, Color.Transparent),
      center = Offset(size.width * 0.92f, size.height * 0.36f),
      radius = maxOf(size.width * 0.82f, size.height * 0.42f, 1f),
    )
    val bottomLeftGlow = Brush.radialGradient(
      colors = listOf(orb4Color, Color.Transparent),
      center = Offset(size.width * 0.10f, size.height * 0.72f),
      radius = maxOf(size.width * 0.72f, size.height * 0.36f, 1f),
    )
    val bottomRightGlow = Brush.radialGradient(
      colors = listOf(orb2Color, Color.Transparent),
      center = Offset(size.width * 0.82f, size.height * 0.86f),
      radius = maxOf(size.width * 0.92f, size.height * 0.48f, 1f),
    )
    onDrawBehind {
      drawRect(baseBg)
      drawRect(topLeftGlow)
      drawRect(midRightGlow)
      drawRect(bottomLeftGlow)
      drawRect(bottomRightGlow)
    }
  }
}

/**
 * Provides a non-recursive sibling ambient [LayerBackdrop] behind [content] so every descendant
 * [kangGlass] card refracts the luminous iOS 26 aurora canvas in real time.
 */
@Composable
internal fun KangAmbientBackdropContainer(
  modifier: Modifier = Modifier,
  darkOverride: Boolean = false,
  content: @Composable BoxScope.() -> Unit,
) {
  val ambientBackdrop = rememberLayerBackdrop()
  Box(modifier = modifier.fillMaxSize()) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .layerBackdrop(ambientBackdrop)
        .then(if (darkOverride) Modifier.background(Color(0xFF05070D)) else Modifier.kangAmbientBackground()),
    )
    CompositionLocalProvider(LocalKangLayerBackdrop provides ambientBackdrop) {
      content()
    }
  }
}

/**
 * Dual-backdrop Apple iOS 26 screen stage:
 * - [content] sits above a sibling ambient aurora [LayerBackdrop] (so cards refract the aurora),
 * - The entire [content] layer is simultaneously captured into [LocalKangChromeBackdrop],
 * - [overlay] (floating top bar, floating bottom bar, FABs, sheets, dialogs) draws above [content]
 *   and optically refracts the live scrolling thumbnails and text passing underneath it.
 */
@Composable
internal fun KangLiquidStage(
  modifier: Modifier = Modifier,
  darkOverride: Boolean = false,
  content: @Composable BoxScope.() -> Unit,
  overlay: @Composable BoxScope.() -> Unit = {},
) {
  val ambientBackdrop = rememberLayerBackdrop()
  val chromeBackdrop = rememberLayerBackdrop()
  Box(modifier = modifier.fillMaxSize()) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .layerBackdrop(chromeBackdrop),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .layerBackdrop(ambientBackdrop)
          .then(if (darkOverride) Modifier.background(Color(0xFF05070D)) else Modifier.kangAmbientBackground()),
      )
      CompositionLocalProvider(LocalKangLayerBackdrop provides ambientBackdrop) {
        content()
      }
    }
    CompositionLocalProvider(
      LocalKangLayerBackdrop provides ambientBackdrop,
      LocalKangChromeBackdrop provides chromeBackdrop,
    ) {
      overlay()
    }
  }
}

/**
 * Full Apple iOS 26 Frost-Balanced Liquid Glass surface powered by Kyant0 AndroidLiquidGlass
 * (`io.github.kyant0:backdrop:1.0.6`).
 *
 * - [KangGlassTier.Chrome] (or [emphasized] = true): High-refraction clear optical liquid glass
 *   for floating top/bottom bars, dialogs, bottom sheets, pills, and player HUD.
 * - [KangGlassTier.Card]: Frost-balanced glass for content cards and grouped list sections with
 *   maximum text readability and authentic Apple specular edges.
 */
@Composable
internal fun Modifier.kangGlass(
  shape: Shape,
  base: Color = MaterialTheme.colorScheme.surfaceContainer,
  emphasized: Boolean = false,
  backdrop: KangBackdrop? = null,
  darkSurface: Boolean = false,
  tier: KangGlassTier = if (emphasized) KangGlassTier.Chrome else KangGlassTier.Card,
): Modifier {
  val mode = LocalKangGlassMode.current
  if (mode == KangGlassMode.Off) return clip(shape).background(base)

  val colors = MaterialTheme.colorScheme
  val isLight = !darkSurface && colors.background.luminance() > 0.5f
  val activeLayer: LayerBackdrop? = when {
    backdrop != null -> backdrop.layer
    tier == KangGlassTier.Chrome -> LocalKangChromeBackdrop.current ?: LocalKangLayerBackdrop.current
    else -> LocalKangLayerBackdrop.current
  }
  val isChrome = tier == KangGlassTier.Chrome

  if (activeLayer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    val surfaceTint = when {
      darkSurface && isChrome -> Color(0xFF101522).copy(alpha = if (mode == KangGlassMode.Clear) 0.24f else 0.36f)
      darkSurface -> Color(0xFF111625).copy(alpha = if (mode == KangGlassMode.Clear) 0.34f else 0.48f)
      isLight && isChrome -> Color(0xFFFAFAFD).copy(alpha = if (mode == KangGlassMode.Clear) 0.34f else 0.48f)
      isLight -> Color(0xFFFCFDFF).copy(alpha = if (mode == KangGlassMode.Clear) 0.46f else 0.62f)
      isChrome -> Color(0xFF131928).copy(alpha = if (mode == KangGlassMode.Clear) 0.26f else 0.38f)
      else -> Color(0xFF121828).copy(alpha = if (mode == KangGlassMode.Clear) 0.38f else 0.54f)
    }
    val topSpecular = if (isLight) {
      Color.White.copy(alpha = if (isChrome) 0.42f else 0.28f)
    } else {
      Color.White.copy(alpha = if (isChrome) 0.16f else 0.10f)
    }
    val blurDp = when {
      mode == KangGlassMode.Clear && isChrome -> 8.dp
      mode == KangGlassMode.Clear -> 12.dp
      isChrome -> if (isLight) 12.dp else 10.dp
      else -> if (isLight) 18.dp else 16.dp
    }
    val refractHeightDp = when {
      isChrome && mode == KangGlassMode.Clear -> 20.dp
      isChrome -> 16.dp
      mode == KangGlassMode.Clear -> 12.dp
      else -> 10.dp
    }
    val refractAmountDp = when {
      isChrome && mode == KangGlassMode.Clear -> 36.dp
      isChrome -> 28.dp
      mode == KangGlassMode.Clear -> 20.dp
      else -> 16.dp
    }
    val shadowRadius = if (isChrome) 18.dp else 9.dp
    val shadowAlpha = if (isLight) (if (isChrome) 0.11f else 0.055f) else (if (isChrome) 0.36f else 0.22f)

    return this.drawBackdrop(
      backdrop = activeLayer,
      shape = { shape },
      effects = {
        if (isChrome && isLight) {
          colorControls(brightness = 0.08f, saturation = 1.35f)
        } else {
          vibrancy()
        }
        blur(blurDp.toPx())
        lens(
          refractionHeight = refractHeightDp.toPx(),
          refractionAmount = refractAmountDp.toPx(),
          depthEffect = true,
          chromaticAberration = isChrome || mode == KangGlassMode.Clear,
        )
      },
      highlight = { if (isChrome) Highlight.Default else Highlight.Ambient },
      shadow = {
        Shadow(
          radius = shadowRadius,
          color = Color.Black.copy(alpha = shadowAlpha),
        )
      },
      innerShadow = if (isChrome) {
        {
          InnerShadow(
            radius = 6.dp,
            alpha = if (isLight) 0.18f else 0.30f,
          )
        }
      } else {
        null
      },
      onDrawSurface = {
        drawRect(surfaceTint)
        drawRect(
          brush = Brush.verticalGradient(
            colors = listOf(topSpecular, Color.Transparent),
          ),
        )
      },
    )
  }

  // Fallback for Android 8–12 or detached overlays (e.g. system Dialog windows without parent LayerBackdrop).
  val opacity = when {
    mode == KangGlassMode.Clear && isChrome -> if (isLight) 0.64f else 0.54f
    mode == KangGlassMode.Clear -> if (isLight) 0.72f else 0.62f
    isChrome -> if (isLight) 0.80f else 0.72f
    else -> if (isLight) 0.86f else 0.78f
  }
  val topTint = if (darkSurface) {
    lerp(Color(0xFF141A29), Color.White, if (isChrome) 0.12f else 0.06f)
  } else if (isLight) {
    lerp(Color(0xFFF9FBFF), colors.primaryContainer, if (isChrome) 0.18f else 0.09f)
  } else {
    lerp(Color(0xFF131928), colors.primaryContainer, if (isChrome) 0.22f else 0.12f)
  }
  val specular = if (isLight || darkSurface) Color.White else colors.primaryContainer
  val sheenAlpha = when {
    mode == KangGlassMode.Clear && isLight -> 0.56f
    mode == KangGlassMode.Clear -> 0.18f
    isLight -> 0.42f
    else -> 0.14f
  }
  val fill = Brush.linearGradient(
    colors = listOf(
      lerp(topTint, specular, sheenAlpha * 0.55f).copy(alpha = (opacity + 0.06f).coerceAtMost(0.94f)),
      topTint.copy(alpha = opacity),
      (if (darkSurface) Color(0xFF0E1320) else base).copy(alpha = (opacity - 0.06f).coerceAtLeast(0.46f)),
    ),
  )
  val rim = Brush.linearGradient(
    colors = listOf(
      if (isLight) Color.White.copy(alpha = if (isChrome) 0.88f else 0.72f)
      else Color.White.copy(alpha = if (isChrome) 0.30f else 0.20f),
      Color.White.copy(alpha = if (isLight) 0.28f else 0.09f),
      if (darkSurface) Color.White.copy(alpha = 0.07f)
      else colors.onSurface.copy(alpha = if (isLight) 0.08f else 0.12f),
    ),
  )
  return clip(shape).background(fill).border(1.dp, rim, shape)
}

/**
 * Wrapper around Kyant0's [LayerBackdrop] so callers can record arbitrary live content
 * (e.g. scrolling lists, fullscreen images, video containers) and pass it into [kangGlass]
 * or interactive Liquid Glass components without direct dependency boilerplate.
 */
@Stable
class KangBackdrop internal constructor(
  internal val layer: LayerBackdrop,
)

@Composable
internal fun rememberKangBackdrop(): KangBackdrop {
  val layer = rememberLayerBackdrop()
  return remember(layer) { KangBackdrop(layer) }
}

@Composable
internal fun Modifier.recordKangBackdrop(backdrop: KangBackdrop): Modifier =
  this.layerBackdrop(backdrop.layer)
