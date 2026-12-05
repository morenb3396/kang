package xyz.mpv.rex.kang.recording

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Flight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import xyz.mpv.rex.ui.theme.kangAmbientBackground
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.database.entities.RecentlyPlayedEntity
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.ui.browser.recentlyplayed.toVideo
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.ui.KangImageItem
import xyz.mpv.rex.kang.ui.openImageDeck
import xyz.mpv.rex.kang.ui.openRecentMedia
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.media.MediaUtils
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FlightHomeActions(onOpenRecords: () -> Unit) {
  val recording = koinInject<FlightRecording>()
  val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
  val clock by recording.clock.collectAsState()
  val haptic = LocalHapticFeedback.current
  val ready = keepHistory && clock == null
  val active = clock != null

  var launchTrigger by remember { mutableIntStateOf(0) }
  val launchProgress = remember { Animatable(0f) }
  LaunchedEffect(launchTrigger) {
    if (launchTrigger > 0) {
      launchProgress.snapTo(0f)
      launchProgress.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
      )
      launchProgress.snapTo(0f)
    }
  }

  var now by remember(clock?.elapsedStart) { mutableStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(clock?.elapsedStart, clock?.pausedMs) {
    val activeClock = clock ?: return@LaunchedEffect
    while (activeClock.pausedMs == null) {
      now = SystemClock.elapsedRealtime()
      delay(250)
    }
  }
  val elapsed = clock?.let { it.pausedMs ?: (now - it.elapsedStart).coerceAtLeast(0) } ?: 0L

  val cardInteraction = remember { MutableInteractionSource() }
  val cardPressed by cardInteraction.collectIsPressedAsState()
  val cardScale by animateFloatAsState(
    targetValue = if (cardPressed && ready) 0.98f else 1f,
    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    label = "flightHeroScale",
  )

  val pulseTransition = rememberInfiniteTransition(label = "flightHeroPulse")
  val cruiseFloat by pulseTransition.animateFloat(
    initialValue = -2.5f,
    targetValue = 2.5f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "flightCruiseFloat",
  )
  val activeDotAlpha by pulseTransition.animateFloat(
    initialValue = 0.35f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "flightActiveDot",
  )

  val badgeContainer by animateColorAsState(
    targetValue = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
    animationSpec = tween(durationMillis = 280),
    label = "flightBadgeContainer",
  )
  val badgeTint by animateColorAsState(
    targetValue = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
    animationSpec = tween(durationMillis = 280),
    label = "flightBadgeTint",
  )

  val density = LocalDensity.current
  val primaryColor = MaterialTheme.colorScheme.primary
  val p = launchProgress.value

  Box(
    Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp)
      .graphicsLayer {
        scaleX = cardScale
        scaleY = cardScale
      },
  ) {
    FlightGlass(
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(28.dp),
      emphasized = true,
    ) {
      Row(
        Modifier
          .fillMaxWidth()
          .heightIn(min = 96.dp)
          .clickable(
            enabled = ready,
            interactionSource = cardInteraction,
            indication = null,
            role = Role.Button,
          ) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            launchTrigger++
            recording.start()
          }
          .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Box(
          modifier = Modifier.size(56.dp),
          contentAlignment = Alignment.Center,
        ) {
          Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            if (p > 0f && p < 1f) {
              val wave1 = (p / 0.75f).coerceIn(0f, 1f)
              drawCircle(
                color = primaryColor.copy(alpha = (1f - wave1) * 0.42f),
                radius = size.minDimension * (0.48f + wave1 * 0.58f),
                center = center,
                style = Stroke(width = 2.5.dp.toPx()),
              )
              if (p > 0.16f) {
                val wave2 = ((p - 0.16f) / 0.78f).coerceIn(0f, 1f)
                drawCircle(
                  color = primaryColor.copy(alpha = (1f - wave2) * 0.28f),
                  radius = size.minDimension * (0.48f + wave2 * 0.72f),
                  center = center,
                  style = Stroke(width = 1.8.dp.toPx()),
                )
              }
            } else if (active) {
              drawCircle(
                color = primaryColor.copy(alpha = activeDotAlpha * 0.18f),
                radius = size.minDimension * (0.52f + activeDotAlpha * 0.08f),
                center = center,
              )
            }
          }

          Box(
            Modifier
              .size(52.dp)
              .clip(CircleShape)
              .background(badgeContainer),
            contentAlignment = Alignment.Center,
          ) {
            val planeDxPx = with(density) {
              when {
                p == 0f -> 0f
                p < 0.60f -> {
                  val t = FastOutLinearInEasing.transform(p / 0.60f)
                  (t * 42f).dp.toPx()
                }
                else -> {
                  val t = FastOutSlowInEasing.transform((p - 0.60f) / 0.40f)
                  ((-34f) * (1f - t)).dp.toPx()
                }
              }
            }
            val planeDyPx = with(density) {
              when {
                p == 0f -> if (active) cruiseFloat.dp.toPx() else 0f
                p < 0.60f -> {
                  val t = FastOutLinearInEasing.transform(p / 0.60f)
                  (-t * 42f).dp.toPx()
                }
                else -> {
                  val t = FastOutSlowInEasing.transform((p - 0.60f) / 0.40f)
                  (34f * (1f - t)).dp.toPx()
                }
              }
            }
            val planeAlpha = when {
              p == 0f -> 1f
              p < 0.45f -> 1f
              p < 0.60f -> 1f - ((p - 0.45f) / 0.15f)
              p < 0.70f -> (p - 0.60f) / 0.10f
              else -> 1f
            }
            val planeRotation = when {
              p > 0f && p < 0.60f -> 42f
              active -> 45f
              else -> 32f
            }
            val planeScale = if (p > 0f && p < 0.60f) 1f + (p / 0.60f) * 0.18f else 1f

            if (p in 0.04f..0.58f) {
              Canvas(Modifier.fillMaxSize()) {
                val tailAlpha = (1f - (p / 0.58f)) * 0.65f
                val head = Offset(size.width / 2f + planeDxPx * 0.65f, size.height / 2f + planeDyPx * 0.65f)
                val tail = Offset(head.x - 18.dp.toPx(), head.y + 18.dp.toPx())
                drawLine(
                  color = badgeTint.copy(alpha = tailAlpha),
                  start = tail,
                  end = head,
                  strokeWidth = 3.dp.toPx(),
                  cap = StrokeCap.Round,
                )
              }
            }

            Icon(
              Icons.Default.Flight,
              contentDescription = null,
              tint = badgeTint,
              modifier = Modifier
                .size(26.dp)
                .graphicsLayer {
                  translationX = planeDxPx
                  translationY = planeDyPx
                  rotationZ = planeRotation
                  alpha = planeAlpha
                  scaleX = planeScale
                  scaleY = planeScale
                },
            )
          }
        }

        AnimatedContent(
          targetState = active,
          modifier = Modifier.weight(1f),
          transitionSpec = {
            (fadeIn(tween(220)) + scaleIn(initialScale = 0.94f, animationSpec = tween(220))) togetherWith
              (fadeOut(tween(150)) + scaleOut(targetScale = 0.96f, animationSpec = tween(150)))
          },
          label = "flightHeroText",
        ) { isTiming ->
          if (isTiming) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Box(
                  Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = activeDotAlpha), CircleShape),
                )
                Text(
                  "起飞计时中",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                )
              }
              Text(
                "已用时 ${flightTime(elapsed)} · 侧边方块可随时结束",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
              Text(
                "开始起飞",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (ready) 1f else 0.5f),
                maxLines = 1,
              )
              Text(
                if (keepHistory) "点击开始记录本次观看与用时" else "开启观看历史后可使用",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }

        Surface(
          onClick = onOpenRecords,
          enabled = keepHistory,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (keepHistory) 0.78f else 0.4f),
          contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(
              "记录",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }
}

private enum class FlightClockVisual { Folded, Expanded, Confirming, Saving, Failed }

@Composable
internal fun FlightClockOverlay(visible: Boolean = true) {
  val recording = koinInject<FlightRecording>()
  val clock by recording.clock.collectAsState()
  var lastClock by remember { mutableStateOf(clock) }
  if (clock != null) lastClock = clock
  val activeVisible = visible && clock != null

  val state = lastClock ?: return
  val dock by recording.dock.collectAsState()
  val haptic = LocalHapticFeedback.current
  val coroutineScope = rememberCoroutineScope()

  var now by remember(state.elapsedStart) { mutableStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(state.elapsedStart, state.pausedMs, state.confirmUntil, activeVisible) {
    if (!activeVisible) return@LaunchedEffect
    while (state.pausedMs == null) {
      now = SystemClock.elapsedRealtime()
      delay(if (state.confirmUntil != null) 40L else 200L)
    }
  }
  val elapsed = state.pausedMs ?: (now - state.elapsedStart).coerceAtLeast(0)
  val confirmLeftMs = state.confirmUntil?.let { (it - now).coerceAtLeast(0L) }
  val remaining = confirmLeftMs?.let { ((it.coerceAtLeast(1L) + 999L) / 1000L) }
  val confirmFraction = confirmLeftMs?.let { (it / 3_000f).coerceIn(0f, 1f) } ?: 0f

  var expanded by remember(state.elapsedStart) { mutableStateOf(false) }
  var interactedAt by remember(state.elapsedStart) { mutableStateOf(0L) }
  var isDragging by remember(state.elapsedStart) { mutableStateOf(false) }
  var dragPosition by remember(state.elapsedStart) { mutableStateOf(Offset.Zero) }
  val folded = !expanded && !state.saving && !state.saveFailed && state.confirmUntil == null && !isDragging
  LaunchedEffect(expanded, interactedAt, state.confirmUntil, state.saving, state.saveFailed, isDragging) {
    if (expanded && state.confirmUntil == null && !state.saving && !state.saveFailed && !isDragging) {
      delay(4_000)
      expanded = false
    }
  }

  val visualMode = when {
    state.saving -> FlightClockVisual.Saving
    state.saveFailed -> FlightClockVisual.Failed
    remaining != null -> FlightClockVisual.Confirming
    folded -> FlightClockVisual.Folded
    else -> FlightClockVisual.Expanded
  }
  val description = when (visualMode) {
    FlightClockVisual.Saving -> "正在保存"
    FlightClockVisual.Failed -> "保存失败，点击重试"
    FlightClockVisual.Confirming -> "我已起飞，${remaining}秒内确认"
    FlightClockVisual.Folded -> "展开计时"
    FlightClockVisual.Expanded -> "计时 ${flightTime(elapsed)}，点击准备结束"
  }

  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val pressScale by animateFloatAsState(
    targetValue = when {
      pressed -> 0.89f
      isDragging -> 1.07f
      else -> 1f
    },
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMedium,
    ),
    label = "flightClockScale",
  )

  val targetBoxSizeDp = when (visualMode) {
    FlightClockVisual.Folded -> 50.dp
    FlightClockVisual.Expanded -> 58.dp
    FlightClockVisual.Confirming -> 64.dp
    FlightClockVisual.Saving, FlightClockVisual.Failed -> 60.dp
  }
  val boxSizeDp by animateDpAsState(
    targetValue = targetBoxSizeDp,
    animationSpec = spring(dampingRatio = 0.74f, stiffness = 380f),
    label = "flightClockSize",
  )

  val breathTransition = rememberInfiniteTransition(label = "flightClockBreath")
  val breathAlpha by breathTransition.animateFloat(
    initialValue = 0.52f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "flightClockBreathAlpha",
  )

  BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().clipToBounds()) {
    val density = LocalDensity.current
    val width = with(density) { maxWidth.toPx() }
    val height = with(density) { maxHeight.toPx() }
    val targetSide = with(density) { targetBoxSizeDp.toPx() }
    val edgeMargin = with(density) { 8.dp.toPx() }
    val edgeRight = (width - targetSide - edgeMargin).coerceAtLeast(0f)
    val edgeLeft = edgeMargin.coerceAtMost(edgeRight)
    val top = minOf(with(density) { 66.dp.toPx() }, height * 0.18f)
    val bottom = (height - targetSide - minOf(with(density) { 96.dp.toPx() }, height * 0.26f)).coerceAtLeast(top)
    val travel = bottom - top
    val onEnd = dock.substringBefore(':') != "start"
    val fraction = dock.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.65f
    val y = top + travel * fraction
    val center = (height - targetSide) / 2f
    val reserved = with(density) { 38.dp.toPx() }
    fun avoidFavorite(proposedY: Float, end: Boolean): Float {
      if (!end || kotlin.math.abs(proposedY - center) >= reserved) return proposedY
      return (if (proposedY < center) center - reserved else center + reserved).coerceIn(top, bottom)
    }

    val foldedX = if (onEnd) width - targetSide * 0.44f else -targetSide * 0.56f
    val expandedX = if (onEnd) edgeRight else edgeLeft
    val parked = Offset(expandedX, avoidFavorite(y, onEnd))
    val targetOffset = Offset(if (folded) foldedX else expandedX, parked.y)

    val animOffset = remember(state.elapsedStart) { Animatable(targetOffset, Offset.VectorConverter) }
    var initialized by remember(state.elapsedStart) { mutableStateOf(false) }
    LaunchedEffect(targetOffset, isDragging) {
      if (isDragging) return@LaunchedEffect
      if (!initialized) {
        animOffset.snapTo(targetOffset)
        initialized = true
      } else {
        animOffset.animateTo(
          targetValue = targetOffset,
          animationSpec = spring(dampingRatio = 0.76f, stiffness = 340f),
        )
      }
    }

    val outerCorner by animateDpAsState(
      targetValue = if (folded) 10.dp else 18.dp,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "flightOuterCorner",
    )
    val boxShape = if (onEnd) {
      RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp, topEnd = outerCorner, bottomEnd = outerCorner)
    } else {
      RoundedCornerShape(topStart = outerCorner, bottomStart = outerCorner, topEnd = 18.dp, bottomEnd = 18.dp)
    }

    val accentColor by animateColorAsState(
      targetValue = when (visualMode) {
        FlightClockVisual.Failed -> MaterialTheme.colorScheme.error
        FlightClockVisual.Confirming -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
      },
      animationSpec = tween(220),
      label = "flightClockAccent",
    )

    AnimatedVisibility(
      visible = activeVisible,
      enter = fadeIn(tween(240)) + scaleIn(
        initialScale = 0.65f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
      ),
      exit = fadeOut(tween(200)) + scaleOut(
        targetScale = 0.65f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
      ),
      modifier = Modifier.offset {
        val point = animOffset.value
        IntOffset(point.x.roundToInt(), point.y.roundToInt())
      },
    ) {
      FlightGlass(
        shape = boxShape,
        emphasized = visualMode == FlightClockVisual.Confirming,
        modifier = Modifier
          .size(boxSizeDp)
          .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
          }
          .pointerInput(state.elapsedStart, width, height, top, bottom) {
            detectDragGestures(
              onDragStart = {
                isDragging = true
                expanded = true
                dragPosition = animOffset.value
              },
              onDragCancel = {
                isDragging = false
              },
              onDragEnd = {
                val moved = dragPosition
                val end = moved.x + targetSide / 2f >= width / 2f
                val snapped = avoidFavorite(moved.y, end)
                recording.dock.set("${if (end) "end" else "start"}:${if (travel > 0f) (snapped - top) / travel else 0.65f}")
                isDragging = false
                interactedAt = SystemClock.elapsedRealtime()
              },
              onDrag = { change, amount ->
                change.consume()
                val next = Offset(
                  (dragPosition.x + amount.x).coerceIn(0f, (width - targetSide).coerceAtLeast(0f)),
                  (dragPosition.y + amount.y).coerceIn(top, bottom),
                )
                dragPosition = next
                coroutineScope.launch { animOffset.snapTo(next) }
              },
            )
          }
          .clickable(
            enabled = !state.saving,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClickLabel = description,
          ) {
            haptic.performHapticFeedback(
              if (visualMode == FlightClockVisual.Confirming) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
            )
            if (folded) expanded = true else recording.tapClock()
            interactedAt = SystemClock.elapsedRealtime()
          }
          .semantics { contentDescription = description },
      ) {
        if (visualMode == FlightClockVisual.Confirming) {
          Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 2.5.dp.toPx()
            val insetPx = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
              color = accentColor.copy(alpha = 0.18f),
              startAngle = -90f,
              sweepAngle = 360f,
              useCenter = false,
              topLeft = Offset(insetPx, insetPx),
              size = arcSize,
              style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
              color = accentColor,
              startAngle = -90f,
              sweepAngle = 360f * confirmFraction,
              useCenter = false,
              topLeft = Offset(insetPx, insetPx),
              size = arcSize,
              style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
          }
        }

        AnimatedContent(
          targetState = visualMode,
          modifier = Modifier.fillMaxSize(),
          transitionSpec = {
            (fadeIn(tween(180)) + scaleIn(initialScale = 0.84f, animationSpec = tween(180))) togetherWith
              (fadeOut(tween(130)) + scaleOut(targetScale = 0.84f, animationSpec = tween(130)))
          },
          label = "flightClockContent",
        ) { mode ->
          Box(Modifier.fillMaxSize()) {
            when (mode) {
              FlightClockVisual.Folded -> {
                Icon(
                  Icons.Default.Flight,
                  contentDescription = null,
                  tint = accentColor.copy(alpha = breathAlpha),
                  modifier = (if (onEnd) {
                    Modifier.align(Alignment.CenterStart).padding(start = 5.dp)
                  } else {
                    Modifier.align(Alignment.CenterEnd).padding(end = 5.dp)
                  })
                    .size(18.dp)
                    .graphicsLayer { rotationZ = if (onEnd) -45f else 45f },
                )
              }

              FlightClockVisual.Saving -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = accentColor,
                  )
                  Text(
                    "保存",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                  )
                }
              }

              FlightClockVisual.Failed -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Icon(Icons.Default.Refresh, null, tint = accentColor, modifier = Modifier.size(19.dp))
                  Text(
                    "重试",
                    color = accentColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                  )
                }
              }

              FlightClockVisual.Confirming -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                  Icon(Icons.Default.Check, null, tint = accentColor, modifier = Modifier.size(20.dp))
                  Text(
                    "确认 ${remaining ?: 1}",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                  )
                }
              }

              FlightClockVisual.Expanded -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                  ) {
                    Box(
                      Modifier
                        .size(5.dp)
                        .background(accentColor.copy(alpha = breathAlpha), CircleShape),
                    )
                    Icon(
                      Icons.Default.Flight,
                      null,
                      tint = accentColor,
                      modifier = Modifier
                        .size(17.dp)
                        .graphicsLayer { rotationZ = 45f },
                    )
                  }
                  Text(
                    flightTime(elapsed),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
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

@Serializable
internal object FlightRecordsRoute : Screen {
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val dao = koinInject<MpvExDatabase>().flightRecordDao()
    val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
    val records by remember(dao, keepHistory) {
      if (keepHistory) dao.observeRecords() else flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    FlightRecordsScaffold("起飞记录") { padding ->
      if (!keepHistory || records.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
          Text(if (keepHistory) "还没有起飞记录" else "观看历史已关闭")
        }
      } else {
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
          items(records, key = { it.record.id }) { summary ->
            FlightGlass(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
              ListItem(
                headlineContent = { Text(flightDate(summary.record.finishedAt)) },
                supportingContent = { Text("总用时 ${flightTime(summary.record.elapsedMs)}") },
                leadingContent = { FlightVideoThumbnail(summary.coverUri) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { backStack.add(FlightRecordRoute(summary.record.id)) },
              )
            }
          }
        }
      }
    }
  }
}

@Serializable
internal data class FlightRecordRoute(val id: String) : Screen {
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val context = LocalContext.current
    val database = koinInject<MpvExDatabase>()
    val network = koinInject<NetworkRepository>()
    val privacy = koinInject<PrivacyPreferences>()
    val keepHistory by privacy.keepHistory.collectAsState()
    val scope = rememberCoroutineScope()
    val details by remember(id, database, keepHistory) {
      if (keepHistory) database.flightRecordDao().observeDetails(id) else flowOf(null)
    }.collectAsState(initial = null)
    var pendingVideo by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    FlightRecordsScaffold("记录详情") { padding ->
      val entry = details.takeIf { keepHistory }
      if (entry == null) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
          Text(if (keepHistory) "记录不可用" else "观看历史已关闭")
        }
      } else {
        val orderedItems = remember(entry.videos) { entry.videos.sortedBy { it.visitOrder } }
        val recordedImages = remember(orderedItems) {
          orderedItems.mapNotNull { item ->
            val ref = SmbMediaReference.fromUri(Uri.parse(item.mediaUri))
            if (ref != null && (MediaKinds.isImage(item.name) || MediaKinds.isImage(ref.path))) {
              item.mediaUri to KangImageItem(ref.connectionId, ref.path)
            } else {
              null
            }
          }
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
          item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
              FlightGlass(Modifier.fillMaxWidth(), emphasized = true) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text("总用时 ${flightTime(entry.record.elapsedMs)}", style = MaterialTheme.typography.headlineSmall)
                  Text("开始 ${flightDate(entry.record.startedAt)}")
                  Text("结束 ${flightDate(entry.record.finishedAt)}")
                }
              }
              val hasImages = entry.videos.any {
                MediaKinds.isImage(it.name) ||
                  SmbMediaReference.fromUri(Uri.parse(it.mediaUri))?.let { ref -> MediaKinds.isImage(ref.path) } == true
              }
              Text(
                when {
                  entry.videos.isEmpty() -> "本次未观看媒体"
                  hasImages -> "看过的内容"
                  else -> "看过的视频"
                },
                Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.titleMedium,
              )
            }
          }
          items(orderedItems, key = { it.mediaUri }) { video ->
            val isImage = remember(video.mediaUri, video.name) {
              MediaKinds.isImage(video.name) ||
                SmbMediaReference.fromUri(Uri.parse(video.mediaUri))?.let { MediaKinds.isImage(it.path) } == true
            }
            FlightGlass(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
              ListItem(
                leadingContent = { FlightVideoThumbnail(video.mediaUri) },
                headlineContent = { Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                  Column {
                    Text(if (isImage) "浏览 ${flightTime(video.watchedMs)}" else "观看 ${flightTime(video.watchedMs)}")
                    val position = video.lastPositionMs
                    Text(
                      when {
                        pendingVideo == video.mediaUri -> "正在打开…"
                        isImage -> "查看图片"
                        position == null -> "从头播放"
                        else -> "续播 ${flightTime(position)}"
                      },
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(enabled = pendingVideo == null) {
                  pendingVideo = video.mediaUri
                  scope.launch {
                    try {
                      if (canLaunchRecordedVideo(context, network, video.mediaUri) && privacy.keepHistory.get()) {
                        if (isImage) {
                          val idx = recordedImages.indexOfFirst { it.first == video.mediaUri }
                          if (idx >= 0 && recordedImages.isNotEmpty()) {
                            backStack.openImageDeck(recordedImages.map { it.second }, idx)
                          } else {
                            backStack.openRecentMedia(video.mediaUri, context, "flight_record")
                          }
                        } else {
                          MediaUtils.playFile(video.mediaUri, context, "flight_record", initialPositionMs = video.lastPositionMs ?: 0L)
                        }
                      } else {
                        message = if (isImage) "图片不可用，请检查文件或服务器连接。" else "视频不可用，请检查文件或服务器连接。"
                      }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                      throw cancelled
                    } catch (_: Exception) {
                      message = if (isImage) "无法打开图片，请重试。" else "无法打开视频，请重试。"
                    } finally {
                      pendingVideo = null
                    }
                  }
                },
              )
            }
          }
          item {
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(8.dp)) {
              Text("删除记录", color = MaterialTheme.colorScheme.error)
            }
          }
        }
      }
    }
    if (confirmDelete && keepHistory) {
      AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("删除这条记录？") },
        confirmButton = {
          TextButton(onClick = {
            confirmDelete = false
            scope.launch {
              try {
                database.flightRecordDao().delete(id)
                backStack.navigateBack()
              } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
              } catch (_: Exception) {
                message = "删除失败，请重试。"
              }
            }
          }) { Text("删除") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
      )
    }
    message?.let { text ->
      AlertDialog(
        onDismissRequest = { message = null },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { message = null }) { Text("确定") } },
      )
    }
  }
}

@Composable
private fun FlightVideoThumbnail(mediaUri: String?) {
  val repository = koinInject<ThumbnailRepository>()
  val network = koinInject<NetworkRepository>()
  val cache = koinInject<MemoryThumbnailLoader>()
  val density = LocalDensity.current
  val width = with(density) { 104.dp.roundToPx() }
  val height = with(density) { 60.dp.roundToPx() }
  val bitmap by produceState<android.graphics.Bitmap?>(null, mediaUri, width, height) {
    value = null
    if (mediaUri != null) {
      val reference = SmbMediaReference.fromUri(Uri.parse(mediaUri))
      if (reference != null && MediaKinds.isImage(reference.path)) {
        val key = "flight_img:${reference.connectionId}:320:${reference.path}"
        value = cache.get(key) ?: withContext(Dispatchers.IO) {
          val conn = network.getConnectionById(reference.connectionId) ?: return@withContext null
          try {
            loadSmbImageBitmap(network, conn, reference.path, 320).also { cache.put(key, it) }
          } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            null
          }
        }
      } else {
        val video = withContext(Dispatchers.IO) {
          RecentlyPlayedEntity(filePath = mediaUri, fileName = Uri.parse(mediaUri).lastPathSegment.orEmpty(), timestamp = 0).toVideo()
        }
        value = repository.getThumbnail(video, width, height)
      }
    }
  }
  Box(
    Modifier.size(104.dp, 60.dp).clip(MaterialTheme.shapes.medium)
      .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    contentAlignment = Alignment.Center,
  ) {
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
      ?: Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlightRecordsScaffold(title: String, content: @Composable (PaddingValues) -> Unit) {
  val backStack = LocalBackStack.current
  Box(Modifier.fillMaxSize().kangAmbientBackground()) {
    Scaffold(
      containerColor = Color.Transparent,
      topBar = {
        TopAppBar(
          title = { Text(title, fontWeight = FontWeight.Bold) },
          colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
          navigationIcon = {
            IconButton(onClick = { backStack.navigateBack() }) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            }
          },
        )
      },
      content = content,
    )
  }
}

private suspend fun canLaunchRecordedVideo(context: Context, network: NetworkRepository, mediaUri: String) =
  withContext(Dispatchers.IO) {
    try {
      val uri = Uri.parse(mediaUri)
      val reference = SmbMediaReference.fromUri(uri)
      when {
        reference != null -> {
          // PlayerActivity opens the recorded path directly with its own SMB stream.
          // Listing the parent can block on a stale session and is not needed to open a file.
          network.getConnectionById(reference.connectionId) != null
        }
        uri.scheme == "file" -> uri.path?.let { File(it).isFile } == true
        uri.scheme == "content" -> context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        else -> false
      }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      false
    }
  }

private fun flightDate(time: Long): String = DateFormat.getDateTimeInstance().format(Date(time))

private fun flightTime(ms: Long): String {
  val time = ms / 1000
  val seconds = (time % 60).toString().padStart(2, '0')
  val minutes = time / 60
  return if (minutes < 60) "$minutes:$seconds"
  else "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$seconds"
}
