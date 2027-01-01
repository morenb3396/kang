package xyz.mpv.rex.ui.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Telegram + Apple iOS 26 tactile jelly spring modifier.
 * Gives cards, rows, and chips a subtle, damped spring squish on press and elastic bounce on release.
 */
internal fun Modifier.kangJellyScale(
  pressed: Boolean,
  targetScale: Float = 0.965f,
): Modifier = composed {
  val scale by animateFloatAsState(
    targetValue = if (pressed) targetScale else 1f,
    animationSpec = spring(dampingRatio = 0.56f, stiffness = 460f),
    label = "kang_jelly_scale",
  )
  graphicsLayer {
    scaleX = scale
    scaleY = scale
  }
}

internal fun Modifier.kangJellyClickable(
  enabled: Boolean = true,
  targetScale: Float = 0.965f,
  onClick: () -> Unit,
): Modifier = composed {
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  this
    .kangJellyScale(pressed = pressed && enabled, targetScale = targetScale)
    .clickable(
      interactionSource = interactionSource,
      indication = LocalIndication.current,
      enabled = enabled,
      onClick = onClick,
    )
}

// ---------------------------------------------------------------------------
// Ported from Kyant0/AndroidLiquidGlass (v1.0.6) official catalog primitives
// ---------------------------------------------------------------------------

internal suspend fun PointerInputScope.kangInspectDragGestures(
  onDragStart: (down: PointerInputChange) -> Unit = {},
  onDragEnd: (change: PointerInputChange) -> Unit = {},
  onDragCancel: () -> Unit = {},
  onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
) {
  awaitEachGesture {
    val initialDown = awaitFirstDown(false, PointerEventPass.Initial)
    val down = awaitFirstDown(false)
    val drag = initialDown
    onDragStart(down)
    onDrag(drag, Offset.Zero)
    val upEvent = kangDragLoop(pointerId = drag.id) { change ->
      onDrag(change, change.positionChange())
    }
    if (upEvent == null) onDragCancel() else onDragEnd(upEvent)
  }
}

private suspend inline fun AwaitPointerEventScope.kangDragLoop(
  pointerId: PointerId,
  onDrag: (PointerInputChange) -> Unit,
): PointerInputChange? {
  val isPointerUp = currentEvent.changes.fastFirstOrNull { it.id == pointerId }?.pressed != true
  if (isPointerUp) return null
  var pointer = pointerId
  while (true) {
    val change = kangAwaitDragOrUp(pointer) ?: return null
    if (change.isConsumed) return null
    if (change.changedToUpIgnoreConsumed()) return change
    onDrag(change)
    pointer = change.id
  }
}

private suspend inline fun AwaitPointerEventScope.kangAwaitDragOrUp(
  pointerId: PointerId,
): PointerInputChange? {
  var pointer = pointerId
  while (true) {
    val event = awaitPointerEvent()
    val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
    if (dragEvent.changedToUpIgnoreConsumed()) {
      val otherDown = event.changes.fastFirstOrNull { it.pressed }
      if (otherDown == null) return dragEvent else pointer = otherDown.id
    } else if (dragEvent.previousPosition != dragEvent.position) {
      return dragEvent
    }
  }
}

internal class KangDampedDragAnimation(
  private val animationScope: CoroutineScope,
  val initialValue: Float,
  val valueRange: ClosedRange<Float>,
  val visibilityThreshold: Float,
  val initialScale: Float,
  val pressedScale: Float,
  val onDragStarted: KangDampedDragAnimation.(position: Offset) -> Unit,
  val onDragStopped: KangDampedDragAnimation.() -> Unit,
  val onDrag: KangDampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
) {
  private val valueAnimationSpec = spring(1f, 1000f, visibilityThreshold)
  private val velocityAnimationSpec = spring(0.5f, 300f, visibilityThreshold * 10f)
  private val pressProgressAnimationSpec = spring(1f, 1000f, 0.001f)
  private val scaleXAnimationSpec = spring(0.6f, 250f, 0.001f)
  private val scaleYAnimationSpec = spring(0.7f, 250f, 0.001f)

  private val valueAnimation = Animatable(initialValue, visibilityThreshold)
  private val velocityAnimation = Animatable(0f, 5f)
  private val pressProgressAnimation = Animatable(0f, 0.001f)
  private val scaleXAnimation = Animatable(initialScale, 0.001f)
  private val scaleYAnimation = Animatable(initialScale, 0.001f)
  private val mutatorMutex = MutatorMutex()
  private val velocityTracker = VelocityTracker()

  val value: Float get() = valueAnimation.value
  val progress: Float
    get() = if (valueRange.endInclusive == valueRange.start) 0f
    else (value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
  val targetValue: Float get() = valueAnimation.targetValue
  val pressProgress: Float get() = pressProgressAnimation.value
  val scaleX: Float get() = scaleXAnimation.value
  val scaleY: Float get() = scaleYAnimation.value
  val velocity: Float get() = velocityAnimation.value

  val modifier: Modifier = Modifier.pointerInput(Unit) {
    kangInspectDragGestures(
      onDragStart = { down ->
        onDragStarted(down.position)
        press()
      },
      onDragEnd = {
        onDragStopped()
        release()
      },
      onDragCancel = {
        onDragStopped()
        release()
      },
    ) { _, dragAmount ->
      onDrag(size, dragAmount)
    }
  }

  fun press() {
    velocityTracker.resetTracking()
    animationScope.launch {
      launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
      launch { scaleXAnimation.animateTo(pressedScale, scaleXAnimationSpec) }
      launch { scaleYAnimation.animateTo(pressedScale, scaleYAnimationSpec) }
    }
  }

  fun release() {
    animationScope.launch {
      awaitFrame()
      if (value != targetValue) {
        val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
        snapshotFlow { valueAnimation.value }
          .filter { abs(it - valueAnimation.targetValue) < threshold }
          .first()
      }
      launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
      launch { scaleXAnimation.animateTo(initialScale, scaleXAnimationSpec) }
      launch { scaleYAnimation.animateTo(initialScale, scaleYAnimationSpec) }
    }
  }

  fun updateValue(value: Float) {
    val targetValue = value.coerceIn(valueRange)
    animationScope.launch {
      launch { valueAnimation.animateTo(targetValue, valueAnimationSpec) { updateVelocity() } }
    }
  }

  fun animateToValue(value: Float) {
    animationScope.launch {
      mutatorMutex.mutate {
        press()
        val targetValue = value.coerceIn(valueRange)
        launch { valueAnimation.animateTo(targetValue, valueAnimationSpec) }
        if (velocity != 0f) {
          launch { velocityAnimation.animateTo(0f, velocityAnimationSpec) }
        }
        release()
      }
    }
  }

  private fun updateVelocity() {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-4f)
    velocityTracker.addPosition(System.currentTimeMillis(), Offset(value, 0f))
    val targetVelocity = velocityTracker.calculateVelocity().x / span
    animationScope.launch { velocityAnimation.animateTo(targetVelocity, velocityAnimationSpec) }
  }
}

internal class KangInteractiveHighlight(
  val animationScope: CoroutineScope,
  val position: (size: Size, offset: Offset) -> Offset = { _, offset -> offset },
) {
  private val pressProgressAnimationSpec = spring(0.5f, 300f, 0.001f)
  private val positionAnimationSpec = spring(0.5f, 300f, Offset.VisibilityThreshold)

  private val pressProgressAnimation = Animatable(0f, 0.001f)
  private val positionAnimation = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)

  private var startPosition = Offset.Zero
  val pressProgress: Float get() = pressProgressAnimation.value
  val offset: Offset get() = positionAnimation.value - startPosition

  private val shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    RuntimeShader(
      """
      uniform float2 size;
      layout(color) uniform half4 color;
      uniform float radius;
      uniform float2 position;
      half4 main(float2 coord) {
          float dist = distance(coord, position);
          float intensity = smoothstep(radius, radius * 0.5, dist);
          return color * intensity;
      }
      """.trimIndent(),
    )
  } else {
    null
  }

  val modifier: Modifier = Modifier.drawWithContent {
    val progress = pressProgressAnimation.value
    if (progress > 0f) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
        drawRect(Color.White.copy(0.08f * progress), blendMode = BlendMode.Plus)
        shader.apply {
          val pos = position(size, positionAnimation.value)
          setFloatUniform("size", size.width, size.height)
          setColorUniform("color", Color.White.copy(0.16f * progress).toArgb())
          setFloatUniform("radius", size.minDimension * 1.5f)
          setFloatUniform("position", pos.x.fastCoerceIn(0f, size.width), pos.y.fastCoerceIn(0f, size.height))
        }
        drawRect(ShaderBrush(shader), blendMode = BlendMode.Plus)
      } else {
        drawRect(Color.White.copy(0.22f * progress), blendMode = BlendMode.Plus)
      }
    }
    drawContent()
  }

  val gestureModifier: Modifier = Modifier.pointerInput(animationScope) {
    kangInspectDragGestures(
      onDragStart = { down ->
        startPosition = down.position
        animationScope.launch {
          launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
          launch { positionAnimation.snapTo(startPosition) }
        }
      },
      onDragEnd = {
        animationScope.launch {
          launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
          launch { positionAnimation.animateTo(startPosition, positionAnimationSpec) }
        }
      },
      onDragCancel = {
        animationScope.launch {
          launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
          launch { positionAnimation.animateTo(startPosition, positionAnimationSpec) }
        }
      },
    ) { change, _ ->
      animationScope.launch { positionAnimation.snapTo(change.position) }
    }
  }
}

// ---------------------------------------------------------------------------
// Apple iOS 26 Draggable Liquid Bottom Tabs (Kyant0 rememberCombinedBackdrop)
// ---------------------------------------------------------------------------

internal val LocalKangLiquidBottomTabScale = staticCompositionLocalOf { { 1f } }

@Composable
internal fun RowScope.KangLiquidBottomTab(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  val scale = LocalKangLiquidBottomTabScale.current
  Column(
    modifier = modifier
      .clip(CircleShape)
      .clickable(
        interactionSource = null,
        indication = null,
        role = Role.Tab,
        onClick = onClick,
      )
      .fillMaxHeight()
      .weight(1f)
      .graphicsLayer {
        val s = scale()
        scaleX = s
        scaleY = s
      },
    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
    content = content,
  )
}

@Composable
internal fun KangLiquidBottomTabs(
  selectedTabIndex: () -> Int,
  onTabSelected: (index: Int) -> Unit,
  tabsCount: Int,
  modifier: Modifier = Modifier,
  backdrop: Backdrop? = kangPreferredChromeBackdrop(),
  darkOverride: Boolean = false,
  content: @Composable RowScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val isLightTheme = !darkOverride && colors.background.luminance() > 0.5f
  val accentColor = if (darkOverride) Color(0xFF38A4FF) else colors.primary
  val containerColor = when {
    darkOverride -> Color(0xFF101522).copy(alpha = 0.42f)
    isLightTheme -> Color(0xFFFAFAFD).copy(alpha = 0.46f)
    else -> Color(0xFF121726).copy(alpha = 0.42f)
  }

  val mode = LocalKangGlassMode.current
  val canUseLiquidBackdrop =
    mode != KangGlassMode.Off && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

  if (!canUseLiquidBackdrop) {
    Row(
      modifier = modifier
        .kangGlass(CircleShape, emphasized = true, darkSurface = darkOverride, tier = KangGlassTier.Chrome)
        .height(64.dp)
        .fillMaxWidth()
        .padding(4.dp),
      verticalAlignment = Alignment.CenterVertically,
      content = content,
    )
    return
  }

  val activeBackdrop = backdrop!!
  val tabsBackdrop = rememberLayerBackdrop()

  BoxWithConstraints(
    modifier = modifier,
    contentAlignment = Alignment.CenterStart,
  ) {
    val density = LocalDensity.current
    val tabWidth = with(density) {
      (constraints.maxWidth.toFloat() - 8.dp.toPx()).coerceAtLeast(1f) / tabsCount
    }

    val offsetAnimation = remember { Animatable(0f) }
    val panelOffset by remember(density, constraints.maxWidth) {
      derivedStateOf {
        val maxW = constraints.maxWidth.coerceAtLeast(1).toFloat()
        val fraction = (offsetAnimation.value / maxW).fastCoerceIn(-1f, 1f)
        with(density) {
          4.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
        }
      }
    }

    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    var currentIndex by remember(selectedTabIndex) {
      mutableIntStateOf(selectedTabIndex().coerceIn(0, (tabsCount - 1).coerceAtLeast(0)))
    }
    val dampedDragAnimation = remember(animationScope, tabsCount) {
      KangDampedDragAnimation(
        animationScope = animationScope,
        initialValue = selectedTabIndex().coerceIn(0, (tabsCount - 1).coerceAtLeast(0)).toFloat(),
        valueRange = 0f..(tabsCount - 1).coerceAtLeast(1).toFloat(),
        visibilityThreshold = 0.001f,
        initialScale = 1f,
        pressedScale = 76f / 56f,
        onDragStarted = {},
        onDragStopped = {
          val targetIndex = targetValue.fastRoundToInt().fastCoerceIn(0, tabsCount - 1)
          currentIndex = targetIndex
          animateToValue(targetIndex.toFloat())
          animationScope.launch {
            offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
          }
        },
        onDrag = { _, dragAmount ->
          updateValue(
            (targetValue + dragAmount.x / tabWidth * if (isLtr) 1f else -1f)
              .fastCoerceIn(0f, (tabsCount - 1).toFloat()),
          )
          animationScope.launch {
            offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
          }
        },
      )
    }
    LaunchedEffect(selectedTabIndex) {
      snapshotFlow { selectedTabIndex().coerceIn(0, (tabsCount - 1).coerceAtLeast(0)) }
        .collectLatest { index ->
          if (currentIndex != index) {
            currentIndex = index
            dampedDragAnimation.animateToValue(index.toFloat())
          }
        }
    }
    LaunchedEffect(dampedDragAnimation) {
      snapshotFlow { currentIndex }
        .drop(1)
        .collectLatest { index ->
          dampedDragAnimation.animateToValue(index.toFloat())
          onTabSelected(index)
        }
    }

    val interactiveHighlight = remember(animationScope, tabWidth, isLtr) {
      KangInteractiveHighlight(
        animationScope = animationScope,
        position = { size, _ ->
          Offset(
            if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidth + panelOffset
            else size.width - (dampedDragAnimation.value + 0.5f) * tabWidth + panelOffset,
            size.height / 2f,
          )
        },
      )
    }

    // Outer floating Liquid Glass dock
    Row(
      Modifier
        .graphicsLayer { translationX = panelOffset }
        .drawBackdrop(
          backdrop = activeBackdrop,
          shape = { CircleShape },
          effects = {
            vibrancy()
            blur(if (mode == KangGlassMode.Clear) 8.dp.toPx() else 12.dp.toPx())
            lens(22.dp.toPx(), 26.dp.toPx(), depthEffect = true)
          },
          highlight = { Highlight.Default },
          shadow = {
            Shadow(
              radius = 20.dp,
              color = Color.Black.copy(alpha = if (isLightTheme) 0.12f else 0.38f),
            )
          },
          layerBlock = {
            val progress = dampedDragAnimation.pressProgress
            val s = lerp(1f, 1f + 14.dp.toPx() / size.width.coerceAtLeast(1f), progress)
            scaleX = s
            scaleY = s
          },
          onDrawSurface = { drawRect(containerColor) },
        )
        .then(interactiveHighlight.modifier)
        .height(64.dp)
        .fillMaxWidth()
        .padding(4.dp),
      verticalAlignment = Alignment.CenterVertically,
      content = content,
    )

    // Hidden magnified accent-tinted tab layer sampled inside the liquid glass lens droplet
    CompositionLocalProvider(
      LocalKangLiquidBottomTabScale provides {
        lerp(1f, 1.18f, dampedDragAnimation.pressProgress)
      },
    ) {
      Row(
        Modifier
          .clearAndSetSemantics {}
          .alpha(0f)
          .layerBackdrop(tabsBackdrop)
          .graphicsLayer { translationX = panelOffset }
          .drawBackdrop(
            backdrop = activeBackdrop,
            shape = { CircleShape },
            effects = {
              val progress = dampedDragAnimation.pressProgress
              vibrancy()
              blur(8.dp.toPx())
              lens(22.dp.toPx() * progress, 24.dp.toPx() * progress)
            },
            highlight = {
              val progress = dampedDragAnimation.pressProgress
              Highlight.Default.copy(alpha = progress)
            },
            onDrawSurface = { drawRect(containerColor) },
          )
          .then(interactiveHighlight.modifier)
          .height(56.dp)
          .fillMaxWidth()
          .padding(horizontal = 4.dp)
          .graphicsLayer(colorFilter = ColorFilter.tint(accentColor)),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
      )
    }

    // Active draggable iOS 26 mercury-glass droplet indicator refracting both background + magnified active icon
    Box(
      Modifier
        .padding(horizontal = 4.dp)
        .graphicsLayer {
          translationX = if (isLtr) {
            dampedDragAnimation.value * tabWidth + panelOffset
          } else {
            size.width - (dampedDragAnimation.value + 1f) * tabWidth + panelOffset
          }
        }
        .then(interactiveHighlight.gestureModifier)
        .then(dampedDragAnimation.modifier)
        .drawBackdrop(
          backdrop = rememberCombinedBackdrop(activeBackdrop, tabsBackdrop),
          shape = { CircleShape },
          effects = {
            val progress = dampedDragAnimation.pressProgress
            lens(
              10.dp.toPx() * progress,
              14.dp.toPx() * progress,
              chromaticAberration = true,
            )
          },
          highlight = {
            val progress = dampedDragAnimation.pressProgress
            Highlight.Default.copy(alpha = 0.35f + 0.65f * progress)
          },
          shadow = {
            val progress = dampedDragAnimation.pressProgress
            Shadow(alpha = progress * 0.85f)
          },
          innerShadow = {
            val progress = dampedDragAnimation.pressProgress
            InnerShadow(radius = 8.dp * progress, alpha = progress)
          },
          layerBlock = {
            scaleX = dampedDragAnimation.scaleX
            scaleY = dampedDragAnimation.scaleY
            val velocity = dampedDragAnimation.velocity / 10f
            scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
            scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
          },
          onDrawSurface = {
            val progress = dampedDragAnimation.pressProgress
            drawRect(
              if (isLightTheme) Color.Black.copy(0.08f) else Color.White.copy(0.12f),
              alpha = 1f - progress,
            )
            drawRect(Color.Black.copy(alpha = 0.03f * progress))
          },
        )
        .height(56.dp)
        .fillMaxWidth(1f / tabsCount),
    )
  }
}

// ---------------------------------------------------------------------------
// Apple iOS 26 Interactive Liquid Button (Kyant0 jelly stretch + AGSL glow)
// ---------------------------------------------------------------------------

@Composable
internal fun KangLiquidButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  shape: Shape = CircleShape,
  tint: Color = Color.Unspecified,
  darkSurface: Boolean = false,
  height: Dp = 44.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
  backdrop: Backdrop? = kangPreferredChromeBackdrop(),
  content: @Composable RowScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val isLight = !darkSurface && colors.background.luminance() > 0.5f
  val mode = LocalKangGlassMode.current
  val animationScope = rememberCoroutineScope()
  val interactiveHighlight = remember(animationScope) { KangInteractiveHighlight(animationScope) }
  val canUseLiquid =
    mode != KangGlassMode.Off && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

  val surfaceColor = when {
    tint.isSpecified -> Color.Unspecified
    darkSurface -> Color(0xFF141B2B).copy(alpha = 0.42f)
    isLight -> Color.White.copy(alpha = 0.46f)
    else -> Color(0xFF182034).copy(alpha = 0.42f)
  }

  val glassMod = if (canUseLiquid) {
    Modifier.drawBackdrop(
      backdrop = backdrop!!,
      shape = { shape },
      effects = {
        vibrancy()
        blur(4.dp.toPx())
        lens(12.dp.toPx(), 24.dp.toPx(), chromaticAberration = true)
      },
      highlight = { Highlight.Default },
      shadow = {
        Shadow(
          radius = 12.dp,
          color = Color.Black.copy(alpha = if (isLight) 0.09f else 0.30f),
        )
      },
      layerBlock = if (enabled) {
        {
          val width = size.width.coerceAtLeast(1f)
          val heightPx = size.height.coerceAtLeast(1f)
          val progress = interactiveHighlight.pressProgress
          val s = lerp(1f, 1f + 4.dp.toPx() / heightPx, progress)
          val maxOffset = size.minDimension.coerceAtLeast(1f)
          val offset = interactiveHighlight.offset
          translationX = maxOffset * tanh(0.05f * offset.x / maxOffset)
          translationY = maxOffset * tanh(0.05f * offset.y / maxOffset)
          val maxDragScale = 4.dp.toPx() / heightPx
          val offsetAngle = atan2(offset.y, offset.x)
          scaleX = s + maxDragScale * abs(cos(offsetAngle) * offset.x / size.maxDimension.coerceAtLeast(1f)) *
            (width / heightPx).fastCoerceAtMost(1f)
          scaleY = s + maxDragScale * abs(sin(offsetAngle) * offset.y / size.maxDimension.coerceAtLeast(1f)) *
            (heightPx / width).fastCoerceAtMost(1f)
        }
      } else {
        null
      },
      onDrawSurface = {
        if (tint.isSpecified) {
          drawRect(tint, blendMode = BlendMode.Hue)
          drawRect(tint.copy(alpha = 0.78f))
        }
        if (surfaceColor.isSpecified) {
          drawRect(surfaceColor)
        }
      },
    )
  } else {
    Modifier.kangGlass(
      shape = shape,
      base = if (tint.isSpecified) tint else colors.surfaceContainerHigh,
      emphasized = true,
      darkSurface = darkSurface,
      tier = KangGlassTier.Chrome,
    )
  }

  Row(
    modifier = modifier
      .alpha(if (enabled) 1f else 0.45f)
      .then(glassMod)
      .clickable(
        enabled = enabled,
        interactionSource = null,
        indication = if (canUseLiquid) null else LocalIndication.current,
        role = Role.Button,
        onClick = onClick,
      )
      .then(
        if (enabled && canUseLiquid) {
          Modifier
            .then(interactiveHighlight.modifier)
            .then(interactiveHighlight.gestureModifier)
        } else {
          Modifier
        },
      )
      .height(height)
      .padding(contentPadding),
    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
  )
}

// ---------------------------------------------------------------------------
// Apple iOS 26 Liquid Glass Toggle Switch (Kyant0 transparent magnifying droplet)
// ---------------------------------------------------------------------------

@Composable
internal fun KangLiquidToggle(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  backdrop: Backdrop? = LocalKangLayerBackdrop.current ?: LocalKangChromeBackdrop.current,
) {
  val colors = MaterialTheme.colorScheme
  val isLightTheme = colors.background.luminance() > 0.5f
  val accentColor = if (isLightTheme) Color(0xFF34C759) else Color(0xFF30D158)
  val trackColor = if (isLightTheme) Color(0xFF787880).copy(0.22f) else Color(0xFF787880).copy(0.38f)

  val density = LocalDensity.current
  val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
  val dragWidth = with(density) { 20.dp.toPx() }
  val animationScope = rememberCoroutineScope()
  var didDrag by remember { mutableStateOf(false) }
  var fraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }

  val dampedDragAnimation = remember(animationScope) {
    KangDampedDragAnimation(
      animationScope = animationScope,
      initialValue = fraction,
      valueRange = 0f..1f,
      visibilityThreshold = 0.001f,
      initialScale = 1f,
      pressedScale = 1.48f,
      onDragStarted = {},
      onDragStopped = {
        if (!enabled) return@KangDampedDragAnimation
        if (didDrag) {
          fraction = if (targetValue >= 0.5f) 1f else 0f
          onCheckedChange(fraction == 1f)
          didDrag = false
        } else {
          val next = !checked
          fraction = if (next) 1f else 0f
          onCheckedChange(next)
        }
      },
      onDrag = { _, dragAmount ->
        if (!enabled) return@KangDampedDragAnimation
        if (!didDrag) didDrag = dragAmount.x != 0f
        val delta = dragAmount.x / dragWidth
        fraction = if (isLtr) (fraction + delta).fastCoerceIn(0f, 1f)
        else (fraction - delta).fastCoerceIn(0f, 1f)
      },
    )
  }

  LaunchedEffect(dampedDragAnimation) {
    snapshotFlow { fraction }.collectLatest { dampedDragAnimation.updateValue(it) }
  }
  LaunchedEffect(checked) {
    val target = if (checked) 1f else 0f
    if (target != fraction) {
      fraction = target
      dampedDragAnimation.animateToValue(target)
    }
  }

  val mode = LocalKangGlassMode.current
  val canUseLiquid =
    mode != KangGlassMode.Off && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
  val trackBackdrop = rememberLayerBackdrop()

  Box(
    modifier = modifier
      .alpha(if (enabled) 1f else 0.45f)
      .semantics { role = Role.Switch }
      .clickable(
        enabled = enabled,
        interactionSource = null,
        indication = null,
      ) { onCheckedChange(!checked) },
    contentAlignment = Alignment.CenterStart,
  ) {
    Box(
      Modifier
        .then(if (canUseLiquid) Modifier.layerBackdrop(trackBackdrop) else Modifier)
        .clip(CircleShape)
        .drawBehind {
          drawRect(lerp(trackColor, accentColor, dampedDragAnimation.value))
        }
        .size(56.dp, 28.dp),
    )

    val thumbMod = if (canUseLiquid) {
      Modifier.drawBackdrop(
        backdrop = rememberCombinedBackdrop(
          backdrop!!,
          rememberBackdrop(trackBackdrop) { drawBg ->
            val progress = dampedDragAnimation.pressProgress
            val sx = lerp(2f / 3f, 0.75f, progress)
            val sy = lerp(0f, 0.75f, progress)
            scale(sx, sy) { drawBg() }
          },
        ),
        shape = { CircleShape },
        effects = {
          val progress = dampedDragAnimation.pressProgress
          blur(8.dp.toPx() * (1f - progress))
          lens(
            5.dp.toPx() * progress,
            10.dp.toPx() * progress,
            chromaticAberration = true,
          )
        },
        highlight = {
          val progress = dampedDragAnimation.pressProgress
          Highlight.Ambient.copy(
            width = Highlight.Ambient.width / 1.5f,
            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
            alpha = progress,
          )
        },
        shadow = { Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.10f)) },
        innerShadow = {
          val progress = dampedDragAnimation.pressProgress
          InnerShadow(radius = 4.dp * progress, alpha = progress)
        },
        layerBlock = {
          scaleX = dampedDragAnimation.scaleX
          scaleY = dampedDragAnimation.scaleY
          val velocity = dampedDragAnimation.velocity / 50f
          scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
          scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
        },
        onDrawSurface = {
          val progress = dampedDragAnimation.pressProgress
          drawRect(Color.White.copy(alpha = 1f - progress * 0.92f))
        },
      )
    } else {
      Modifier
        .clip(CircleShape)
        .background(Color.White)
    }

    Box(
      Modifier
        .graphicsLayer {
          val frac = dampedDragAnimation.value
          val pad = 2.dp.toPx()
          translationX = if (isLtr) lerp(pad, pad + dragWidth, frac)
          else lerp(-pad, -(pad + dragWidth), frac)
        }
        .then(if (enabled) dampedDragAnimation.modifier else Modifier)
        .then(thumbMod)
        .size(32.dp, 24.dp),
    )
  }
}

// ---------------------------------------------------------------------------
// Apple iOS 26 Liquid Glass Slider (Kyant0 transparent magnifying thumb)
// ---------------------------------------------------------------------------

@Composable
internal fun KangLiquidSlider(
  value: Float,
  onValueChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
  valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
  enabled: Boolean = true,
  accentColor: Color = MaterialTheme.colorScheme.primary,
  backdrop: Backdrop? = LocalKangLayerBackdrop.current ?: LocalKangChromeBackdrop.current,
) {
  val isLightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
  val trackColor = if (isLightTheme) Color(0xFF787880).copy(0.22f) else Color(0xFF787880).copy(0.38f)
  val mode = LocalKangGlassMode.current
  val canUseLiquid =
    mode != KangGlassMode.Off && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
  val trackBackdrop = rememberLayerBackdrop()

  BoxWithConstraints(
    modifier = modifier
      .alpha(if (enabled) 1f else 0.45f)
      .fillMaxWidth()
      .height(32.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    val trackWidth = constraints.maxWidth.coerceAtLeast(1)
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()
    var didDrag by remember { mutableStateOf(false) }

    val dampedDragAnimation = remember(animationScope, valueRange) {
      KangDampedDragAnimation(
        animationScope = animationScope,
        initialValue = value.coerceIn(valueRange),
        valueRange = valueRange,
        visibilityThreshold = ((valueRange.endInclusive - valueRange.start) / 200f).coerceAtLeast(0.001f),
        initialScale = 1f,
        pressedScale = 1.45f,
        onDragStarted = {},
        onDragStopped = {
          if (enabled && didDrag) {
            onValueChange(targetValue)
          }
          didDrag = false
        },
        onDrag = { _, dragAmount ->
          if (!enabled) return@KangDampedDragAnimation
          if (!didDrag) didDrag = dragAmount.x != 0f
          val delta = (valueRange.endInclusive - valueRange.start) * (dragAmount.x / trackWidth)
          val next = if (isLtr) (targetValue + delta).coerceIn(valueRange)
          else (targetValue - delta).coerceIn(valueRange)
          onValueChange(next)
        },
      )
    }

    LaunchedEffect(value) {
      val clamped = value.coerceIn(valueRange)
      if (dampedDragAnimation.targetValue != clamped) {
        dampedDragAnimation.updateValue(clamped)
      }
    }

    Box(Modifier.then(if (canUseLiquid) Modifier.layerBackdrop(trackBackdrop) else Modifier)) {
      Box(
        Modifier
          .clip(CircleShape)
          .background(trackColor)
          .pointerInput(animationScope, enabled, valueRange, trackWidth) {
            if (!enabled) return@pointerInput
            detectTapGestures { position ->
              val delta = (valueRange.endInclusive - valueRange.start) * (position.x / trackWidth)
              val targetValue = (if (isLtr) valueRange.start + delta else valueRange.endInclusive - delta)
                .coerceIn(valueRange)
              dampedDragAnimation.animateToValue(targetValue)
              onValueChange(targetValue)
            }
          }
          .height(6.dp)
          .fillMaxWidth(),
      )
      Box(
        Modifier
          .clip(CircleShape)
          .background(accentColor)
          .height(6.dp)
          .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val width = (constraints.maxWidth * dampedDragAnimation.progress).fastRoundToInt().coerceAtLeast(0)
            layout(width, placeable.height) { placeable.place(0, 0) }
          },
      )
    }

    val thumbMod = if (canUseLiquid) {
      Modifier.drawBackdrop(
        backdrop = rememberCombinedBackdrop(
          backdrop!!,
          rememberBackdrop(trackBackdrop) { drawBg ->
            val progress = dampedDragAnimation.pressProgress
            val sx = lerp(2f / 3f, 1f, progress)
            val sy = lerp(0f, 1f, progress)
            scale(sx, sy) { drawBg() }
          },
        ),
        shape = { CircleShape },
        effects = {
          val progress = dampedDragAnimation.pressProgress
          blur(8.dp.toPx() * (1f - progress))
          lens(10.dp.toPx() * progress, 14.dp.toPx() * progress, chromaticAberration = true)
        },
        highlight = {
          val progress = dampedDragAnimation.pressProgress
          Highlight.Ambient.copy(
            width = Highlight.Ambient.width / 1.5f,
            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
            alpha = progress,
          )
        },
        shadow = { Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.12f)) },
        innerShadow = {
          val progress = dampedDragAnimation.pressProgress
          InnerShadow(radius = 4.dp * progress, alpha = progress)
        },
        layerBlock = {
          scaleX = dampedDragAnimation.scaleX
          scaleY = dampedDragAnimation.scaleY
          val velocity = dampedDragAnimation.velocity / 10f
          scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
          scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
        },
        onDrawSurface = {
          val progress = dampedDragAnimation.pressProgress
          drawRect(Color.White.copy(alpha = 1f - progress * 0.90f))
        },
      )
    } else {
      Modifier
        .clip(CircleShape)
        .background(Color.White)
    }

    Box(
      Modifier
        .graphicsLayer {
          translationX = (-size.width / 2f + trackWidth * dampedDragAnimation.progress)
            .fastCoerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) * if (isLtr) 1f else -1f
        }
        .then(if (enabled) dampedDragAnimation.modifier else Modifier)
        .then(thumbMod)
        .size(34.dp, 22.dp),
    )
  }
}

// ---------------------------------------------------------------------------
// Apple iOS 26 Liquid Glass Dialog (Kyant0 DialogContent + Telegram spring)
// ---------------------------------------------------------------------------

@Composable
internal fun KangLiquidDialog(
  onDismissRequest: () -> Unit,
  title: String,
  modifier: Modifier = Modifier,
  properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
  confirmLabel: String? = null,
  onConfirm: (() -> Unit)? = null,
  confirmDestructive: Boolean = false,
  confirmEnabled: Boolean = true,
  dismissLabel: String? = "取消",
  onDismissAction: (() -> Unit)? = onDismissRequest,
  content: @Composable ColumnScope.() -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  var shown by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { shown = true }
  val entryScale by animateFloatAsState(
    targetValue = if (shown) 1f else 0.90f,
    animationSpec = spring(dampingRatio = 0.68f, stiffness = 440f),
    label = "kang_liquid_dialog_scale",
  )
  val entryAlpha by animateFloatAsState(
    targetValue = if (shown) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
    label = "kang_liquid_dialog_alpha",
  )

  Dialog(
    onDismissRequest = onDismissRequest,
    properties = properties,
  ) {
    val dialogBackdrop = rememberLayerBackdrop()
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .widthIn(max = 420.dp)
        .graphicsLayer {
          scaleX = entryScale
          scaleY = entryScale
          alpha = entryAlpha
        },
      contentAlignment = Alignment.Center,
    ) {
      // Self-contained ambient refraction layer for Android Dialog windows
      Box(
        Modifier
          .matchParentSize()
          .clip(RoundedCornerShape(32.dp))
          .layerBackdrop(dialogBackdrop)
          .kangAmbientBackground(),
      )
      CompositionLocalProvider(
        LocalKangLayerBackdrop provides dialogBackdrop,
        LocalKangChromeBackdrop provides dialogBackdrop,
        LocalContentColor provides colors.onSurface,
      ) {
        Column(
          modifier = modifier
            .fillMaxWidth()
            .kangGlass(
              shape = RoundedCornerShape(32.dp),
              emphasized = true,
              tier = KangGlassTier.Chrome,
            )
            .padding(22.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.onSurface,
          )
          content()
          if (confirmLabel != null || dismissLabel != null) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              if (dismissLabel != null && onDismissAction != null) {
                KangLiquidButton(
                  onClick = onDismissAction,
                  modifier = Modifier.weight(1f),
                  height = 46.dp,
                ) {
                  Text(
                    text = dismissLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.onSurface,
                  )
                }
              }
              if (confirmLabel != null && onConfirm != null) {
                val accent = if (confirmDestructive) colors.error else colors.primary
                KangLiquidButton(
                  onClick = onConfirm,
                  enabled = confirmEnabled,
                  tint = accent,
                  modifier = Modifier.weight(1f),
                  height = 46.dp,
                ) {
                  Text(
                    text = confirmLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * Apple iOS 26 rounded floating Liquid Glass container for bottom sheets and player control drawers.
 */
@Composable
internal fun KangLiquidSheetSurface(
  modifier: Modifier = Modifier,
  darkSurface: Boolean = false,
  showHandle: Boolean = true,
  content: @Composable ColumnScope.() -> Unit,
) {
  val sheetBackdrop = rememberLayerBackdrop()
  val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
  Box(modifier = modifier.fillMaxWidth()) {
    Box(
      Modifier
        .matchParentSize()
        .clip(shape)
        .layerBackdrop(sheetBackdrop)
        .then(if (darkSurface) Modifier.background(Color(0xFF0A0F1D)) else Modifier.kangAmbientBackground()),
    )
    CompositionLocalProvider(
      LocalKangLayerBackdrop provides sheetBackdrop,
      LocalKangChromeBackdrop provides sheetBackdrop,
      LocalContentColor provides (if (darkSurface) Color.White else MaterialTheme.colorScheme.onSurface),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .kangGlass(
            shape = shape,
            emphasized = true,
            darkSurface = darkSurface,
            tier = KangGlassTier.Chrome,
          )
          .padding(top = 10.dp),
      ) {
        if (showHandle) {
          Box(
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .padding(bottom = 10.dp)
              .size(width = 40.dp, height = 4.5.dp)
              .clip(CircleShape)
              .background(
                if (darkSurface) Color.White.copy(alpha = 0.32f)
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f),
              ),
          )
        }
        content()
      }
    }
  }
}
