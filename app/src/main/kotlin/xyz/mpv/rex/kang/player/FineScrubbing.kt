package xyz.mpv.rex.kang.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.abs
import kotlin.math.roundToInt

enum class FineScrubTier(
  val level: Int,
  val speedMultiplier: Float,
  val label: String,
  val shortTag: String,
  val enterUpwardDp: Float,
) {
  Normal(level = 0, speedMultiplier = 1.0f, label = "上滑精调进度", shortTag = "1x", enterUpwardDp = 0f),
  Half(level = 1, speedMultiplier = 0.5f, label = "精调模式", shortTag = "1/2x", enterUpwardDp = 36f),
  Quarter(level = 2, speedMultiplier = 0.25f, label = "精细微调", shortTag = "1/4x", enterUpwardDp = 84f),
  Fine(level = 3, speedMultiplier = 0.10f, label = "逐秒微调", shortTag = "1/10x", enterUpwardDp = 140f),
  ;

  val isFine: Boolean get() = level > 0

  companion object {
    private const val HYSTERESIS_DP = 6f

    fun resolve(upwardDp: Float, previous: FineScrubTier = Normal): FineScrubTier {
      val clamped = upwardDp.coerceAtLeast(0f)
      return when {
        clamped >= Fine.enterUpwardDp ||
          (previous == Fine && clamped >= Fine.enterUpwardDp - HYSTERESIS_DP) -> Fine

        clamped >= Quarter.enterUpwardDp ||
          (previous == Quarter && clamped >= Quarter.enterUpwardDp - HYSTERESIS_DP) -> Quarter

        clamped >= Half.enterUpwardDp ||
          (previous == Half && clamped >= Half.enterUpwardDp - HYSTERESIS_DP) -> Half

        else -> Normal
      }
    }
  }
}

data class FineScrubSnapshot(
  val positionSeconds: Float,
  val durationSeconds: Float,
  val startSeconds: Float,
  val tier: FineScrubTier,
  val everEnteredFine: Boolean,
) {
  val deltaSeconds: Float get() = positionSeconds - startSeconds
}

/**
 * Pure, continuity-preserving state machine for seekbar scrubbing with upward vertical precision control.
 *
 * Sliding the finger upward while dragging reduces horizontal seek sensitivity without any sudden
 * timestamp jump, and sliding back down smoothly restores full speed from the fine-tuned timestamp.
 */
class FineScrubSession {
  var isActive: Boolean = false
    private set
  var currentPosition: Float = 0f
    private set
  var startPosition: Float = 0f
    private set
  var duration: Float = 0f
    private set
  var tier: FineScrubTier = FineScrubTier.Normal
    private set
  var everEnteredFine: Boolean = false
    private set
  private var baselineY: Float = 0f
  private var useAbsoluteInitialJump: Boolean = true

  fun begin(
    currentPlaybackSeconds: Float,
    durationSeconds: Float,
    pointerX: Float,
    pointerY: Float,
    trackWidthPx: Float,
    useRelativeSeeking: Boolean,
  ): FineScrubSnapshot {
    isActive = true
    duration = durationSeconds.coerceAtLeast(0f)
    baselineY = pointerY
    tier = FineScrubTier.Normal
    everEnteredFine = false
    useAbsoluteInitialJump = !useRelativeSeeking

    val safeStart = currentPlaybackSeconds.coerceIn(0f, duration)
    startPosition = safeStart
    currentPosition = if (!useRelativeSeeking && trackWidthPx > 0f && duration > 0f) {
      ((pointerX / trackWidthPx).coerceIn(0f, 1f) * duration).coerceIn(0f, duration)
    } else {
      safeStart
    }
    return snapshot()
  }

  fun update(
    dragDeltaX: Float,
    pointerY: Float,
    trackWidthPx: Float,
    density: Float,
    durationSeconds: Float = duration,
  ): Pair<FineScrubSnapshot, Boolean> {
    if (!isActive) return snapshot() to false
    duration = durationSeconds.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0.5f)
    val upwardDp = ((baselineY - pointerY) / safeDensity).coerceAtLeast(0f)
    val nextTier = FineScrubTier.resolve(upwardDp, previous = tier)
    val tierChanged = nextTier != tier
    tier = nextTier
    if (nextTier.isFine) {
      everEnteredFine = true
    }

    if (trackWidthPx > 0f && duration > 0f) {
      val baseDeltaSeconds = (dragDeltaX / trackWidthPx) * duration
      val scaledDelta = baseDeltaSeconds * tier.speedMultiplier
      currentPosition = (currentPosition + scaledDelta).coerceIn(0f, duration)
    }
    return snapshot() to tierChanged
  }

  fun finish(): FineScrubSnapshot {
    val result = snapshot()
    isActive = false
    tier = FineScrubTier.Normal
    return result
  }

  fun snapshot(): FineScrubSnapshot = FineScrubSnapshot(
    positionSeconds = currentPosition,
    durationSeconds = duration,
    startSeconds = startPosition,
    tier = tier,
    everEnteredFine = everEnteredFine,
  )
}

internal fun formatFineScrubTime(seconds: Float): String {
  val total = seconds.coerceAtLeast(0f).roundToInt()
  val h = total / 3600
  val m = (total % 3600) / 60
  val s = total % 60
  return if (h > 0) {
    "%d:%02d:%02d".format(h, m, s)
  } else {
    "%02d:%02d".format(m, s)
  }
}

internal fun formatFineScrubDelta(deltaSeconds: Float): String {
  val rounded = deltaSeconds.roundToInt()
  if (rounded == 0) return "±0:00"
  val sign = if (rounded > 0) "+" else "-"
  val absSec = abs(rounded)
  val m = absSec / 60
  val s = absSec % 60
  return "$sign$m:${s.toString().padStart(2, '0')}"
}

@Composable
internal fun FineScrubPopupHud(
  snapshot: FineScrubSnapshot?,
  verticalOffsetDp: Dp = 84.dp,
) {
  if (snapshot == null) return
  val density = LocalDensity.current
  val offsetYPx = with(density) { -verticalOffsetDp.roundToPx() }
  val tier = snapshot.tier
  val isFine = tier.isFine

  val accentColor by animateColorAsState(
    targetValue = when (tier) {
      FineScrubTier.Normal -> Color.White.copy(alpha = 0.85f)
      FineScrubTier.Half -> Color(0xFF64B5F6)
      FineScrubTier.Quarter -> Color(0xFF4DD0E1)
      FineScrubTier.Fine -> Color(0xFFFFCA28)
    },
    animationSpec = tween(180),
    label = "fineScrubAccent",
  )
  val hudScale by animateFloatAsState(
    targetValue = if (isFine) 1.04f else 0.98f,
    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    label = "fineScrubScale",
  )
  val rulerHeight by animateDpAsState(
    targetValue = if (isFine) 18.dp else 10.dp,
    animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
    label = "fineScrubRulerHeight",
  )

  Popup(
    alignment = Alignment.TopCenter,
    offset = IntOffset(0, offsetYPx),
    properties = PopupProperties(
      focusable = false,
      dismissOnBackPress = false,
      dismissOnClickOutside = false,
      clippingEnabled = false,
    ),
  ) {
    Column(
      modifier = Modifier
        .graphicsLayer {
          scaleX = hudScale
          scaleY = hudScale
        }
        .widthIn(min = 196.dp, max = 264.dp)
        .clip(RoundedCornerShape(20.dp))
        .background(Color(0xD812161E))
        .border(
          width = if (isFine) 1.2.dp else 0.8.dp,
          color = if (isFine) accentColor.copy(alpha = 0.58f) else Color.White.copy(alpha = 0.16f),
          shape = RoundedCornerShape(20.dp),
        )
        .padding(horizontal = 14.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = formatFineScrubTime(snapshot.positionSeconds),
          color = Color.White,
          style = MaterialTheme.typography.titleMedium.copy(
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
          ),
          maxLines = 1,
        )
        Text(
          text = "/ ${formatFineScrubTime(snapshot.durationSeconds)}",
          color = Color.White.copy(alpha = 0.56f),
          style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
          maxLines = 1,
        )
        Box(
          modifier = Modifier
            .clip(CircleShape)
            .background(accentColor.copy(alpha = 0.18f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
          Text(
            text = formatFineScrubDelta(snapshot.deltaSeconds),
            color = accentColor,
            style = MaterialTheme.typography.labelSmall.copy(
              fontWeight = FontWeight.SemiBold,
              fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
          )
        }
      }

      // Dynamic micro-ruler ticks that glide proportionally to scrubbed seconds
      Canvas(
        modifier = Modifier
          .fillMaxWidth()
          .height(rulerHeight),
      ) {
        val centerX = size.width / 2f
        val tickSpacing = when (tier) {
          FineScrubTier.Normal -> 10.dp.toPx()
          FineScrubTier.Half -> 12.dp.toPx()
          FineScrubTier.Quarter -> 14.dp.toPx()
          FineScrubTier.Fine -> 16.dp.toPx()
        }
        val secondsPerTick = when (tier) {
          FineScrubTier.Normal -> 5f
          FineScrubTier.Half -> 2f
          FineScrubTier.Quarter -> 1f
          FineScrubTier.Fine -> 0.5f
        }
        val phaseTicks = (snapshot.positionSeconds / secondsPerTick)
        val frac = phaseTicks - kotlin.math.floor(phaseTicks)
        val baseTickIndex = kotlin.math.floor(phaseTicks).toInt()
        val halfCount = ((size.width / 2f) / tickSpacing).toInt() + 1

        for (offsetIndex in -halfCount..halfCount) {
          val x = centerX + (offsetIndex - frac) * tickSpacing
          if (x < 0f || x > size.width) continue
          val distNorm = (abs(x - centerX) / (size.width / 2f)).coerceIn(0f, 1f)
          val edgeFade = (1f - distNorm * distNorm).coerceIn(0.08f, 1f)
          val tickId = baseTickIndex + offsetIndex
          val isMajor = tickId % 5 == 0
          val tickH = if (isMajor) size.height * 0.85f else size.height * 0.48f
          val topY = (size.height - tickH) / 2f
          drawLine(
            color = (if (isMajor && isFine) accentColor else Color.White).copy(alpha = edgeFade * (if (isMajor) 0.72f else 0.34f)),
            start = Offset(x, topY),
            end = Offset(x, topY + tickH),
            strokeWidth = if (isMajor) 1.6.dp.toPx() else 1.1.dp.toPx(),
            cap = StrokeCap.Round,
          )
        }

        // Center playhead indicator needle
        drawLine(
          color = accentColor,
          start = Offset(centerX, 0f),
          end = Offset(centerX, size.height),
          strokeWidth = 2.2.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = if (isFine) Icons.Default.Tune else Icons.Default.KeyboardArrowUp,
          contentDescription = null,
          tint = accentColor,
          modifier = Modifier.size(14.dp),
        )
        AnimatedContent(
          targetState = tier,
          transitionSpec = {
            (fadeIn(tween(140)) + scaleIn(initialScale = 0.92f, animationSpec = tween(140))) togetherWith
              (fadeOut(tween(100)) + scaleOut(targetScale = 0.94f, animationSpec = tween(100)))
          },
          label = "fineScrubTierLabel",
        ) { activeTier ->
          Text(
            text = if (activeTier.isFine) "${activeTier.label} · ${activeTier.shortTag}" else activeTier.label,
            color = if (activeTier.isFine) accentColor else Color.White.copy(alpha = 0.78f),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (activeTier.isFine) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
          )
        }
        // 3 precision dots showing current fine-scrubbing tier (1/2x, 1/4x, 1/10x)
        Row(
          horizontalArrangement = Arrangement.spacedBy(3.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          for (lvl in 1..3) {
            val activeDot = tier.level >= lvl
            Box(
              modifier = Modifier
                .width(if (activeDot) 10.dp else 5.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(if (activeDot) accentColor else Color.White.copy(alpha = 0.22f)),
            )
          }
        }
      }
    }
  }
}
