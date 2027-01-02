package xyz.mpv.rex.kang.recording

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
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
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.KangLiquidButton
import xyz.mpv.rex.ui.theme.KangLiquidDialog
import xyz.mpv.rex.ui.theme.kangAmbientBackground
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable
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
import androidx.compose.ui.unit.sp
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
import xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.ProvideActiveThumbnailPage
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.ui.KangImageItem
import xyz.mpv.rex.kang.ui.openImageDeck
import xyz.mpv.rex.kang.ui.openRecentMedia
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.media.MediaUtils
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private val FLIGHT_PAUSED_AMBER = Color(0xFFF59E0B)

private enum class FlightHeroVisual { Idle, Running, Paused, Confirming, Saving, Failed, Landed }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FlightHomeActions(onOpenRecords: () -> Unit) {
  val recording = koinInject<FlightRecording>()
  val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
  val clock by recording.clock.collectAsState()
  val haptic = LocalHapticFeedback.current
  val context = LocalContext.current
  val ready = keepHistory && clock == null
  val active = clock != null
  val isPaused = clock?.isPaused == true
  val saving = clock?.saving == true
  val saveFailed = clock?.saveFailed == true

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

  // Brief celebratory "已降落" state when an active flight finishes saving.
  var hadSavingClock by remember { mutableStateOf(false) }
  var justLanded by remember { mutableStateOf(false) }
  val landBurst = remember { Animatable(0f) }
  LaunchedEffect(clock?.saving, clock == null) {
    if (clock?.saving == true) {
      hadSavingClock = true
    } else if (clock == null && hadSavingClock) {
      hadSavingClock = false
      justLanded = true
      landBurst.snapTo(0f)
      landBurst.animateTo(1f, animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing))
      delay(620)
      justLanded = false
      landBurst.snapTo(0f)
    } else if (clock == null) {
      hadSavingClock = false
    }
  }

  var now by remember(clock?.elapsedStart) { mutableStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(clock?.elapsedStart, clock?.pausedMs, clock?.confirmUntil) {
    val activeClock = clock ?: return@LaunchedEffect
    while (activeClock.pausedMs == null || activeClock.confirmUntil != null) {
      now = SystemClock.elapsedRealtime()
      delay(if (activeClock.confirmUntil != null) 40L else 200L)
    }
  }
  val elapsed = clock?.let { it.pausedMs ?: (now - it.elapsedStart).coerceAtLeast(0) } ?: 0L
  val confirmLeftMs = clock?.confirmUntil?.let { (it - now).coerceAtLeast(0L) }
  val confirmRemaining = confirmLeftMs?.let { ((it.coerceAtLeast(1L) + 999L) / 1000L) }
  val confirmFraction = confirmLeftMs?.let { (it / 3_000f).coerceIn(0f, 1f) } ?: 0f

  val heroVisual = when {
    saving -> FlightHeroVisual.Saving
    saveFailed -> FlightHeroVisual.Failed
    confirmRemaining != null -> FlightHeroVisual.Confirming
    active && isPaused -> FlightHeroVisual.Paused
    active -> FlightHeroVisual.Running
    justLanded -> FlightHeroVisual.Landed
    else -> FlightHeroVisual.Idle
  }

  // Spring pop on the icon badge whenever entering Confirming or Landed.
  val badgePop = remember { Animatable(1f) }
  LaunchedEffect(heroVisual) {
    if (heroVisual == FlightHeroVisual.Confirming || heroVisual == FlightHeroVisual.Landed) {
      badgePop.snapTo(0.86f)
      badgePop.animateTo(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
      )
    }
  }

  val clickableEnabled = ready || (active && !saving)
  val cardInteraction = remember { MutableInteractionSource() }
  val cardPressed by cardInteraction.collectIsPressedAsState()
  val cardScale by animateFloatAsState(
    targetValue = if (cardPressed && clickableEnabled) 0.972f else 1f,
    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    label = "flightHeroScale",
  )

  val pulseTransition = rememberInfiniteTransition(label = "flightHeroPulse")
  val cruiseFloat by pulseTransition.animateFloat(
    initialValue = -2.4f,
    targetValue = 2.4f,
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
    targetValue = when (heroVisual) {
      FlightHeroVisual.Confirming -> MaterialTheme.colorScheme.tertiary
      FlightHeroVisual.Paused -> FLIGHT_PAUSED_AMBER
      FlightHeroVisual.Failed -> MaterialTheme.colorScheme.error
      FlightHeroVisual.Running, FlightHeroVisual.Saving, FlightHeroVisual.Landed -> MaterialTheme.colorScheme.primary
      FlightHeroVisual.Idle -> MaterialTheme.colorScheme.primaryContainer
    },
    animationSpec = tween(durationMillis = 260),
    label = "flightBadgeContainer",
  )
  val badgeTint by animateColorAsState(
    targetValue = when (heroVisual) {
      FlightHeroVisual.Confirming -> MaterialTheme.colorScheme.onTertiary
      FlightHeroVisual.Paused -> Color.Black
      FlightHeroVisual.Failed -> MaterialTheme.colorScheme.onError
      FlightHeroVisual.Running, FlightHeroVisual.Saving, FlightHeroVisual.Landed -> MaterialTheme.colorScheme.onPrimary
      FlightHeroVisual.Idle -> MaterialTheme.colorScheme.onPrimaryContainer
    },
    animationSpec = tween(durationMillis = 260),
    label = "flightBadgeTint",
  )
  val accentColor by animateColorAsState(
    targetValue = when (heroVisual) {
      FlightHeroVisual.Confirming -> MaterialTheme.colorScheme.tertiary
      FlightHeroVisual.Paused -> FLIGHT_PAUSED_AMBER
      FlightHeroVisual.Failed -> MaterialTheme.colorScheme.error
      else -> MaterialTheme.colorScheme.primary
    },
    animationSpec = tween(durationMillis = 240),
    label = "flightHeroAccent",
  )

  val density = LocalDensity.current
  val p = launchProgress.value
  val lb = landBurst.value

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
          .combinedClickable(
            enabled = clickableEnabled,
            interactionSource = cardInteraction,
            indication = null,
            role = Role.Button,
            onClick = {
              if (ready) {
                justLanded = false
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                launchTrigger++
                recording.start()
              } else if (active && !saving) {
                haptic.performHapticFeedback(
                  if (heroVisual == FlightHeroVisual.Confirming) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
                )
                recording.tapClock()
              }
            },
            onLongClick = {
              if (active && !saving && !saveFailed) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val nowPaused = recording.togglePause()
                Toast.makeText(context, if (nowPaused) "已暂停飞行计时" else "已继续飞行计时", Toast.LENGTH_SHORT).show()
              }
            },
          )
          .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Box(
          modifier = Modifier
            .size(58.dp)
            .graphicsLayer {
              scaleX = badgePop.value
              scaleY = badgePop.value
            },
          contentAlignment = Alignment.Center,
        ) {
          Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            if (p > 0f && p < 1f) {
              val wave1 = (p / 0.75f).coerceIn(0f, 1f)
              drawCircle(
                color = accentColor.copy(alpha = (1f - wave1) * 0.42f),
                radius = size.minDimension * (0.48f + wave1 * 0.56f),
                center = center,
                style = Stroke(width = 2.5.dp.toPx()),
              )
              if (p > 0.16f) {
                val wave2 = ((p - 0.16f) / 0.78f).coerceIn(0f, 1f)
                drawCircle(
                  color = accentColor.copy(alpha = (1f - wave2) * 0.28f),
                  radius = size.minDimension * (0.48f + wave2 * 0.70f),
                  center = center,
                  style = Stroke(width = 1.8.dp.toPx()),
                )
              }
            } else if (lb > 0f && lb < 1f) {
              drawCircle(
                color = accentColor.copy(alpha = (1f - lb) * 0.46f),
                radius = size.minDimension * (0.46f + lb * 0.48f),
                center = center,
                style = Stroke(width = 2.6.dp.toPx()),
              )
            } else if (heroVisual == FlightHeroVisual.Confirming) {
              val stroke = 2.8.dp.toPx()
              val insetPx = stroke / 2f
              val arcSize = Size(size.width - stroke, size.height - stroke)
              drawArc(
                color = accentColor.copy(alpha = 0.20f),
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
            } else if (heroVisual == FlightHeroVisual.Running) {
              drawCircle(
                color = accentColor.copy(alpha = activeDotAlpha * 0.18f),
                radius = size.minDimension * (0.50f + activeDotAlpha * 0.08f),
                center = center,
              )
            }
          }

          Box(
            Modifier
              .size(50.dp)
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
                p == 0f -> if (heroVisual == FlightHeroVisual.Running) cruiseFloat.dp.toPx() else 0f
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
              heroVisual == FlightHeroVisual.Running -> 45f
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

            AnimatedContent(
              targetState = heroVisual,
              transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.72f, animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f))) togetherWith
                  (fadeOut(tween(120)) + scaleOut(targetScale = 0.78f, animationSpec = tween(120)))
              },
              label = "flightHeroIcon",
            ) { visual ->
              when (visual) {
                FlightHeroVisual.Saving -> {
                  CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.4.dp,
                    color = badgeTint,
                  )
                }
                FlightHeroVisual.Failed -> {
                  Icon(Icons.Default.Refresh, contentDescription = null, tint = badgeTint, modifier = Modifier.size(24.dp))
                }
                FlightHeroVisual.Paused -> {
                  Icon(Icons.Default.Pause, contentDescription = null, tint = badgeTint, modifier = Modifier.size(25.dp))
                }
                FlightHeroVisual.Confirming, FlightHeroVisual.Landed -> {
                  Icon(Icons.Default.Check, contentDescription = null, tint = badgeTint, modifier = Modifier.size(26.dp))
                }
                FlightHeroVisual.Idle, FlightHeroVisual.Running -> {
                  Icon(
                    Icons.Default.Flight,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier
                      .size(25.dp)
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
            }
          }
        }

        AnimatedContent(
          targetState = heroVisual,
          modifier = Modifier.weight(1f),
          transitionSpec = {
            (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 4 }) togetherWith
              (fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 4 })
          },
          label = "flightHeroText",
        ) { visual ->
          when (visual) {
            FlightHeroVisual.Confirming -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    "再点结束",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = accentColor,
                    maxLines = 1,
                  )
                  Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.16f),
                  ) {
                    Text(
                      "${confirmRemaining ?: 1}s",
                      style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                      fontWeight = FontWeight.Bold,
                      color = accentColor,
                      modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                  }
                }
                Text(
                  "已用时 ${flightTime(elapsed)}",
                  style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                )
              }
            }

            FlightHeroVisual.Paused -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                  Text(
                    if (clock?.restoredFromCrash == true) "已恢复(暂停)" else "已暂停",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = accentColor,
                    maxLines = 1,
                  )
                  Text(
                    flightTime(elapsed),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                  )
                }
                Text(
                  "长按继续 · 连点两次结束",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                )
              }
            }

            FlightHeroVisual.Running -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                  Box(
                    Modifier
                      .size(8.dp)
                      .background(accentColor.copy(alpha = activeDotAlpha), CircleShape),
                  )
                  Text(
                    "飞行中",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                  )
                  Text(
                    flightTime(elapsed),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                    maxLines = 1,
                  )
                }
                Text(
                  "长按暂停 · 连点两次结束",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                )
              }
            }

            FlightHeroVisual.Saving -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  "保存中…",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                )
                Text(
                  "正在保存记录",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                )
              }
            }

            FlightHeroVisual.Failed -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  "保存失败",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = accentColor,
                  maxLines = 1,
                )
                Text(
                  "点击重试",
                  style = MaterialTheme.typography.bodySmall,
                  color = accentColor,
                  maxLines = 1,
                )
              }
            }

            FlightHeroVisual.Landed -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  "已降落",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = accentColor,
                  maxLines = 1,
                )
                Text(
                  "本次记录已保存",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                )
              }
            }

            FlightHeroVisual.Idle -> {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                  "开始起飞",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (ready) 1f else 0.5f),
                  maxLines = 1,
                )
                Text(
                  if (keepHistory) "点击记录本次时长" else "请先开启观看历史",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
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

private enum class FlightClockVisual { IdleFolded, IdleExpanded, Folded, Expanded, Paused, Confirming, Saving, Failed }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FlightClockOverlay(
  visible: Boolean = true,
  showIdleTakeoff: Boolean = false,
) {
  val recording = koinInject<FlightRecording>()
  val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
  val clock by recording.clock.collectAsState()
  val reminder by recording.reminder.collectAsState()
  val context = LocalContext.current
  var finishedBanner by remember { mutableStateOf<FlightFinishedSummary?>(null) }

  LaunchedEffect(recording) {
    recording.notices.collect { notice ->
      Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
    }
  }
  LaunchedEffect(recording) {
    recording.finishedEvents.collect { summary ->
      if (summary.saved) {
        finishedBanner = summary
      }
    }
  }
  LaunchedEffect(finishedBanner) {
    if (finishedBanner != null) {
      delay(2_400L)
      finishedBanner = null
    }
  }

  val activeReminder = reminder?.takeIf { clock == null && keepHistory && showIdleTakeoff }
  LaunchedEffect(activeReminder?.nonce) {
    val active = activeReminder ?: return@LaunchedEffect
    delay(5_000L)
    if (recording.reminder.value?.nonce == active.nonce) {
      recording.dismissReminder(resetTracker = true)
    }
  }

  val canShowIdle = showIdleTakeoff && keepHistory && clock == null
  val activeVisible = visible && (clock != null || canShowIdle)
  val isRunningState = clock != null
  val dock by recording.dock.collectAsState()
  val haptic = LocalHapticFeedback.current
  val coroutineScope = rememberCoroutineScope()

  var now by remember(clock?.elapsedStart) { mutableStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(clock?.elapsedStart, clock?.pausedMs, clock?.confirmUntil, activeVisible) {
    val activeClock = clock ?: return@LaunchedEffect
    if (!activeVisible) return@LaunchedEffect
    while (activeClock.pausedMs == null || activeClock.confirmUntil != null) {
      now = SystemClock.elapsedRealtime()
      delay(if (activeClock.confirmUntil != null) 40L else 200L)
    }
  }
  val elapsed = clock?.let { it.pausedMs ?: (now - it.elapsedStart).coerceAtLeast(0) } ?: 0L
  val confirmLeftMs = clock?.confirmUntil?.let { (it - now).coerceAtLeast(0L) }
  val remaining = confirmLeftMs?.let { ((it.coerceAtLeast(1L) + 999L) / 1000L) }
  val confirmFraction = confirmLeftMs?.let { (it / 3_000f).coerceIn(0f, 1f) } ?: 0f

  var expanded by remember { mutableStateOf(false) }
  var interactedAt by remember { mutableStateOf(0L) }
  var isDragging by remember { mutableStateOf(false) }
  var dragPosition by remember { mutableStateOf(Offset.Zero) }

  LaunchedEffect(clock?.elapsedStart) {
    if (clock != null) {
      expanded = true
      interactedAt = SystemClock.elapsedRealtime()
    } else {
      expanded = false
    }
  }

  // 45s reminder pops out the exact same sleek `✈ 起飞` square button (auto-folds after 5s).
  val folded = !expanded &&
    activeReminder == null &&
    clock?.saving != true &&
    clock?.saveFailed != true &&
    clock?.confirmUntil == null &&
    !isDragging

  LaunchedEffect(expanded, interactedAt, clock?.confirmUntil, clock?.saving, clock?.saveFailed, isDragging, isRunningState) {
    if (expanded && clock?.confirmUntil == null && clock?.saving != true && clock?.saveFailed != true && !isDragging) {
      delay(4_000)
      expanded = false
    }
  }

  val visualMode = when {
    clock == null && folded -> FlightClockVisual.IdleFolded
    clock == null -> FlightClockVisual.IdleExpanded
    clock!!.saving -> FlightClockVisual.Saving
    clock!!.saveFailed -> FlightClockVisual.Failed
    remaining != null -> FlightClockVisual.Confirming
    folded -> FlightClockVisual.Folded
    clock!!.isPaused -> FlightClockVisual.Paused
    else -> FlightClockVisual.Expanded
  }
  val description = when (visualMode) {
    FlightClockVisual.IdleFolded -> "展开起飞按钮"
    FlightClockVisual.IdleExpanded -> "点击开始起飞"
    FlightClockVisual.Saving -> "保存中"
    FlightClockVisual.Failed -> "点击重试"
    FlightClockVisual.Confirming -> "再点结束"
    FlightClockVisual.Folded -> "展开计时"
    FlightClockVisual.Paused -> "已暂停 ${flightTime(elapsed)}，长按继续"
    FlightClockVisual.Expanded -> "飞行中 ${flightTime(elapsed)}，长按暂停"
  }

  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val pressScale by animateFloatAsState(
    targetValue = when {
      pressed -> 0.88f
      isDragging -> 1.08f
      else -> 1f
    },
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMedium,
    ),
    label = "flightClockScale",
  )

  val modePop = remember { Animatable(1f) }
  LaunchedEffect(visualMode, activeReminder?.nonce) {
    if (visualMode == FlightClockVisual.Confirming ||
      visualMode == FlightClockVisual.Expanded ||
      visualMode == FlightClockVisual.IdleExpanded
    ) {
      modePop.snapTo(0.86f)
      modePop.animateTo(
        targetValue = 1f,
        animationSpec = spring(
          dampingRatio = Spring.DampingRatioMediumBouncy,
          stiffness = Spring.StiffnessMedium,
        ),
      )
    }
  }

  val targetBoxWidthDp = when (visualMode) {
    FlightClockVisual.IdleFolded, FlightClockVisual.Folded -> 48.dp
    FlightClockVisual.IdleExpanded -> 62.dp
    FlightClockVisual.Expanded, FlightClockVisual.Paused -> 66.dp
    FlightClockVisual.Confirming -> 68.dp
    FlightClockVisual.Saving, FlightClockVisual.Failed -> 62.dp
  }
  val targetBoxHeightDp = targetBoxWidthDp
  val boxWidthDp by animateDpAsState(
    targetValue = targetBoxWidthDp,
    animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
    label = "flightClockWidth",
  )
  val boxHeightDp by animateDpAsState(
    targetValue = targetBoxHeightDp,
    animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
    label = "flightClockHeight",
  )

  val breathTransition = rememberInfiniteTransition(label = "flightClockBreath")
  val breathAlpha by breathTransition.animateFloat(
    initialValue = 0.48f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "flightClockBreathAlpha",
  )
  val planeHoverDy by breathTransition.animateFloat(
    initialValue = -1.4f,
    targetValue = 1.4f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 1350, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "flightClockPlaneHover",
  )

  BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().clipToBounds()) {
    val density = LocalDensity.current
    val width = with(density) { maxWidth.toPx() }
    val height = with(density) { maxHeight.toPx() }
    val targetW = with(density) { targetBoxWidthDp.toPx() }
    val targetH = with(density) { targetBoxHeightDp.toPx() }
    val edgeMargin = with(density) { 8.dp.toPx() }
    val edgeRight = (width - targetW - edgeMargin).coerceAtLeast(0f)
    val edgeLeft = edgeMargin.coerceAtMost(edgeRight)
    val top = minOf(with(density) { 66.dp.toPx() }, height * 0.18f)
    val bottom = (height - targetH - minOf(with(density) { 96.dp.toPx() }, height * 0.26f)).coerceAtLeast(top)
    val travel = bottom - top
    val onEnd = dock.substringBefore(':') != "start"
    val fraction = dock.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.65f
    val y = top + travel * fraction
    val center = (height - targetH) / 2f
    val reserved = with(density) { 38.dp.toPx() }
    fun avoidFavorite(proposedY: Float, end: Boolean): Float {
      if (!end || kotlin.math.abs(proposedY - center) >= reserved) return proposedY
      return (if (proposedY < center) center - reserved else center + reserved).coerceIn(top, bottom)
    }

    val foldedX = if (onEnd) width - targetW * 0.44f else -targetW * 0.56f
    val expandedX = if (onEnd) edgeRight else edgeLeft
    val parked = Offset(expandedX, avoidFavorite(y, onEnd))
    val targetOffset = Offset(if (folded) foldedX else expandedX, parked.y)

    val animOffset = remember { Animatable(targetOffset, Offset.VectorConverter) }
    var initialized by remember { mutableStateOf(false) }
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
      targetValue = when (visualMode) {
        FlightClockVisual.IdleFolded, FlightClockVisual.Folded -> 10.dp
        FlightClockVisual.Confirming -> 22.dp
        else -> 20.dp
      },
      animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMedium),
      label = "flightOuterCorner",
    )
    val innerCorner by animateDpAsState(
      targetValue = if (visualMode == FlightClockVisual.Confirming) 22.dp else 20.dp,
      animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMedium),
      label = "flightInnerCorner",
    )
    val boxShape = if (onEnd) {
      RoundedCornerShape(topStart = innerCorner, bottomStart = innerCorner, topEnd = outerCorner, bottomEnd = outerCorner)
    } else {
      RoundedCornerShape(topStart = outerCorner, bottomStart = outerCorner, topEnd = innerCorner, bottomEnd = innerCorner)
    }

    val accentColor by animateColorAsState(
      targetValue = when (visualMode) {
        FlightClockVisual.Failed -> MaterialTheme.colorScheme.error
        FlightClockVisual.Paused -> FLIGHT_PAUSED_AMBER
        FlightClockVisual.Confirming -> MaterialTheme.colorScheme.tertiary
        FlightClockVisual.Folded -> if (clock?.isPaused == true) FLIGHT_PAUSED_AMBER else MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.primary
      },
      animationSpec = tween(220),
      label = "flightClockAccent",
    )

    AnimatedVisibility(
      visible = finishedBanner != null,
      enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { -it / 2 },
      exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { -it / 2 },
      modifier = Modifier
        .align(Alignment.TopCenter)
        .padding(top = 18.dp),
    ) {
      val summary = finishedBanner
      if (summary != null) {
        Box(
          modifier = Modifier
            .kangGlass(CircleShape, Color(0xFF14131D), darkSurface = true, emphasized = true, tier = KangGlassTier.Chrome)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Default.Check, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(16.dp))
            Text(
              text = "本次飞行 ${flightTime(summary.elapsedMs)} · 已保存",
              color = Color.White,
              style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }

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
        emphasized = visualMode == FlightClockVisual.Confirming || activeReminder != null,
        modifier = Modifier
          .size(width = boxWidthDp, height = boxHeightDp)
          .graphicsLayer {
            val totalScale = pressScale * modePop.value
            scaleX = totalScale
            scaleY = totalScale
          }
          .pointerInput(width, height, top, bottom, targetW) {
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
                val end = moved.x + targetW / 2f >= width / 2f
                val snapped = avoidFavorite(moved.y, end)
                recording.dock.set("${if (end) "end" else "start"}:${if (travel > 0f) (snapped - top) / travel else 0.65f}")
                isDragging = false
                interactedAt = SystemClock.elapsedRealtime()
              },
              onDrag = { change, amount ->
                change.consume()
                val next = Offset(
                  (dragPosition.x + amount.x).coerceIn(0f, (width - targetW).coerceAtLeast(0f)),
                  (dragPosition.y + amount.y).coerceIn(top, bottom),
                )
                dragPosition = next
                coroutineScope.launch { animOffset.snapTo(next) }
              },
            )
          }
          .combinedClickable(
            enabled = clock?.saving != true,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClickLabel = description,
            onClick = {
              when (visualMode) {
                FlightClockVisual.IdleFolded -> {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  expanded = true
                }
                FlightClockVisual.IdleExpanded -> {
                  haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                  if (activeReminder != null) {
                    recording.startFromReminder()
                  } else {
                    recording.start()
                  }
                }
                FlightClockVisual.Folded -> {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  expanded = true
                }
                FlightClockVisual.Confirming -> {
                  haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                  recording.tapClock()
                }
                else -> {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  recording.tapClock()
                }
              }
              interactedAt = SystemClock.elapsedRealtime()
            },
            onLongClick = {
              if (!isDragging && clock != null && clock?.saving != true && clock?.saveFailed != true) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                expanded = true
                val nowPaused = recording.togglePause()
                Toast.makeText(context, if (nowPaused) "已暂停飞行计时" else "已继续飞行计时", Toast.LENGTH_SHORT).show()
                interactedAt = SystemClock.elapsedRealtime()
              }
            },
          )
          .semantics { contentDescription = description },
      ) {
        if (visualMode == FlightClockVisual.Confirming) {
          Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 2.8.dp.toPx()
            val insetPx = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawCircle(
              color = accentColor.copy(alpha = 0.08f * breathAlpha),
              radius = size.minDimension * 0.44f,
            )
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
            (fadeIn(tween(180)) + scaleIn(
              initialScale = 0.80f,
              animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
            )) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.84f, animationSpec = tween(120)))
          },
          label = "flightClockContent",
        ) { mode ->
          Box(Modifier.fillMaxSize()) {
            when (mode) {
              FlightClockVisual.IdleFolded -> {
                Icon(
                  Icons.Default.Flight,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                  modifier = (if (onEnd) {
                    Modifier.align(Alignment.CenterStart).padding(start = 5.dp)
                  } else {
                    Modifier.align(Alignment.CenterEnd).padding(end = 5.dp)
                  })
                    .size(17.dp)
                    .graphicsLayer {
                      rotationZ = if (onEnd) -45f else 45f
                    },
                )
              }

              FlightClockVisual.IdleExpanded -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Icon(
                    Icons.Default.Flight,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier
                      .size(20.dp)
                      .graphicsLayer { rotationZ = 36f },
                  )
                  Text(
                    "起飞",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }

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
                    .graphicsLayer {
                      rotationZ = if (onEnd) -45f else 45f
                      translationY = planeHoverDy
                    },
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
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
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
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }

              FlightClockVisual.Confirming -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                  Icon(Icons.Default.Check, null, tint = accentColor, modifier = Modifier.size(21.dp))
                  Text(
                    "结束",
                    color = accentColor,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }

              FlightClockVisual.Paused -> {
                Column(
                  Modifier.align(Alignment.Center),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                  ) {
                    Icon(Icons.Default.Pause, contentDescription = null, tint = accentColor, modifier = Modifier.size(11.dp))
                    Text(
                      "已暂停",
                      color = accentColor,
                      fontSize = 10.sp,
                      lineHeight = 12.sp,
                      fontWeight = FontWeight.Bold,
                      maxLines = 1,
                      softWrap = false,
                    )
                  }
                  Text(
                    flightTime(elapsed),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall.copy(
                      fontSize = 11.sp,
                      lineHeight = 13.sp,
                      fontFeatureSettings = "tnum",
                    ),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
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
                    Text(
                      "飞行中",
                      color = accentColor,
                      fontSize = 10.sp,
                      lineHeight = 12.sp,
                      fontWeight = FontWeight.Bold,
                      maxLines = 1,
                      softWrap = false,
                    )
                  }
                  Text(
                    flightTime(elapsed),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall.copy(
                      fontSize = 11.sp,
                      lineHeight = 13.sp,
                      fontFeatureSettings = "tnum",
                    ),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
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
    ProvideActiveThumbnailPage(key = "flight_records") {
      FlightRecordsRouteBody()
    }
  }
}

internal data class FlightRhythmStats(
  val monthCount: Int,
  val daysSinceLast: Int?,
  val avg30DayDurationMs: Long,
  val activeDaysInCurrentMonth: Set<Int>,
  val currentYear: Int,
  val currentMonthOneBased: Int,
  val firstDayOfWeekMondayZero: Int,
  val daysInMonth: Int,
)

internal fun computeFlightRhythmStats(
  records: List<FlightRecord>,
  nowMs: Long = System.currentTimeMillis(),
): FlightRhythmStats {
  val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
  val curYear = nowCal.get(Calendar.YEAR)
  val curMonth = nowCal.get(Calendar.MONTH)
  val daysInMonth = nowCal.getActualMaximum(Calendar.DAY_OF_MONTH)
  val firstOfMonth = Calendar.getInstance().apply {
    set(curYear, curMonth, 1, 0, 0, 0)
    set(Calendar.MILLISECOND, 0)
  }
  val dow = firstOfMonth.get(Calendar.DAY_OF_WEEK) // Sun=1, Mon=2 .. Sat=7
  val mondayOffset = (dow + 5) % 7

  val activeDays = linkedSetOf<Int>()
  var monthCount = 0
  val thirtyDaysAgo = nowMs - 30L * 24L * 60L * 60L * 1000L
  var last30Sum = 0L
  var last30Count = 0
  var latestFinishedAt = 0L
  val cal = Calendar.getInstance()

  for (record in records) {
    val ts = record.finishedAt
    if (ts > latestFinishedAt) latestFinishedAt = ts
    if (ts in thirtyDaysAgo..nowMs) {
      last30Sum += record.elapsedMs.coerceAtLeast(0L)
      last30Count++
    }
    cal.timeInMillis = ts
    if (cal.get(Calendar.YEAR) == curYear && cal.get(Calendar.MONTH) == curMonth) {
      monthCount++
      activeDays.add(cal.get(Calendar.DAY_OF_MONTH))
    }
  }

  val daysSinceLast = if (latestFinishedAt > 0L) {
    val startOfToday = Calendar.getInstance().apply {
      timeInMillis = nowMs
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val startOfLast = Calendar.getInstance().apply {
      timeInMillis = latestFinishedAt
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    ((startOfToday - startOfLast) / (24L * 60L * 60L * 1000L)).toInt().coerceAtLeast(0)
  } else {
    null
  }

  return FlightRhythmStats(
    monthCount = monthCount,
    daysSinceLast = daysSinceLast,
    avg30DayDurationMs = if (last30Count > 0) last30Sum / last30Count else 0L,
    activeDaysInCurrentMonth = activeDays,
    currentYear = curYear,
    currentMonthOneBased = curMonth + 1,
    firstDayOfWeekMondayZero = mondayOffset,
    daysInMonth = daysInMonth,
  )
}

@Composable
private fun FlightRecordsRouteBody() {
    val backStack = LocalBackStack.current
    val dao = koinInject<MpvExDatabase>().flightRecordDao()
    val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
    val records by remember(dao, keepHistory) {
      if (keepHistory) dao.observeRecords() else flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    var selectedDayOfMonth by remember { mutableStateOf<Int?>(null) }
    val stats = remember(records) { computeFlightRhythmStats(records.map { it.record }) }
    val visibleRecords = remember(records, selectedDayOfMonth, stats.currentYear, stats.currentMonthOneBased) {
      val day = selectedDayOfMonth ?: return@remember records
      val cal = Calendar.getInstance()
      records.filter { summary ->
        cal.timeInMillis = summary.record.finishedAt
        cal.get(Calendar.YEAR) == stats.currentYear &&
          (cal.get(Calendar.MONTH) + 1) == stats.currentMonthOneBased &&
          cal.get(Calendar.DAY_OF_MONTH) == day
      }
    }
    FlightRecordsScaffold("起飞记录") { padding ->
      if (!keepHistory || records.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
          Text(if (keepHistory) "还没有起飞记录" else "观看历史已关闭")
        }
      } else {
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
          item(key = "flight_rhythm_dashboard") {
            FlightRhythmDashboardCard(
              stats = stats,
              selectedDay = selectedDayOfMonth,
              onSelectDay = { day ->
                selectedDayOfMonth = if (selectedDayOfMonth == day) null else day
              },
            )
          }
          if (selectedDayOfMonth != null) {
            item(key = "flight_day_filter_bar") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  "${stats.currentMonthOneBased}月${selectedDayOfMonth}日（${visibleRecords.size} 次）",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                  fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = { selectedDayOfMonth = null }) {
                  Text("查看全部")
                }
              }
            }
          }
          items(visibleRecords, key = { it.record.id }) { summary ->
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

@Composable
private fun FlightRhythmDashboardCard(
  stats: FlightRhythmStats,
  selectedDay: Int?,
  onSelectDay: (Int) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // 3-metric Apple Health style rhythm summary card
    FlightGlass(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), emphasized = true) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FlightMetricColumn(
          value = "${stats.monthCount}",
          unit = "次",
          label = "${stats.currentMonthOneBased}月累计",
        )
        FlightMetricColumn(
          value = when (val d = stats.daysSinceLast) {
            null -> "--"
            0 -> "今天"
            else -> "$d"
          },
          unit = if ((stats.daysSinceLast ?: 0) > 0) "天" else "",
          label = "距上次",
        )
        FlightMetricColumn(
          value = if (stats.avg30DayDurationMs > 0L) flightTime(stats.avg30DayDurationMs) else "--",
          unit = "",
          label = "近30天均长",
        )
      }
    }

    // 7-column current month dot calendar card
    FlightGlass(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "${stats.currentYear}年${stats.currentMonthOneBased}月节奏",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "点日期可筛选",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        val weekLabels = listOf("一", "二", "三", "四", "五", "六", "日")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
          weekLabels.forEach { w ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
              Text(
                text = w,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        val totalSlots = stats.firstDayOfWeekMondayZero + stats.daysInMonth
        val rows = (totalSlots + 6) / 7
        for (r in 0 until rows) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (c in 0 until 7) {
              val slot = r * 7 + c
              val day = slot - stats.firstDayOfWeekMondayZero + 1
              Box(
                modifier = Modifier
                  .weight(1f)
                  .heightIn(min = 32.dp)
                  .clip(CircleShape)
                  .clickable(enabled = day in 1..stats.daysInMonth) { onSelectDay(day) },
                contentAlignment = Alignment.Center,
              ) {
                if (day in 1..stats.daysInMonth) {
                  val hasFlight = day in stats.activeDaysInCurrentMonth
                  val isSelected = selectedDay == day
                  Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                      modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                          when {
                            isSelected -> MaterialTheme.colorScheme.primary
                            hasFlight -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                            else -> Color.Transparent
                          },
                        ),
                      contentAlignment = Alignment.Center,
                    ) {
                      Text(
                        text = "$day",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (hasFlight || isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = when {
                          isSelected -> MaterialTheme.colorScheme.onPrimary
                          hasFlight -> MaterialTheme.colorScheme.primary
                          else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                        },
                      )
                    }
                    Box(
                      modifier = Modifier
                        .padding(top = 2.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(
                          if (hasFlight) MaterialTheme.colorScheme.primary else Color.Transparent,
                        ),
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
}

@Composable
private fun FlightMetricColumn(value: String, unit: String, label: String) {
  Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = value,
        style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
      )
      if (unit.isNotEmpty()) {
        Text(
          text = unit,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
          modifier = Modifier.padding(bottom = 3.dp),
        )
      }
    }
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Serializable
internal data class FlightRecordRoute(val id: String) : Screen {
  @Composable
  override fun Content() {
    ProvideActiveThumbnailPage(key = "flight_record:$id") {
      FlightRecordRouteBody(id)
    }
  }
}

@Composable
private fun FlightRecordRouteBody(id: String) {
    val backStack = LocalBackStack.current
    val context = LocalContext.current
    val database = koinInject<MpvExDatabase>()
    val network = koinInject<NetworkRepository>()
    val privacy = koinInject<PrivacyPreferences>()
    val prefs = koinInject<PreferenceStore>()
    val favoritesPref = remember(prefs) { prefs.shortsFavorites() }
    val favorites by favoritesPref.collectAsState()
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
            val isFav = video.mediaUri in favorites
            FlightGlass(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
              ListItem(
                leadingContent = { FlightVideoThumbnail(video.mediaUri) },
                headlineContent = { Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                trailingContent = {
                  IconButton(
                    onClick = {
                      val current = favoritesPref.get()
                      val added = video.mediaUri !in current
                      favoritesPref.set(if (added) current + video.mediaUri else current - video.mediaUri)
                      Toast.makeText(context, if (added) "已加入 Kang 收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
                    },
                  ) {
                    Icon(
                      imageVector = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                      contentDescription = if (isFav) "取消收藏" else "收藏",
                      tint = if (isFav) Color(0xFFFF4D6D) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                },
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
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
              KangLiquidButton(
                onClick = { confirmDelete = true },
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text("删除记录", fontWeight = FontWeight.SemiBold, color = Color.White)
              }
            }
          }
        }
      }
    }
    if (confirmDelete && keepHistory) {
      KangLiquidDialog(
        onDismissRequest = { confirmDelete = false },
        title = "删除这条记录？",
        confirmLabel = "删除",
        confirmDestructive = true,
        onConfirm = {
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
        },
        dismissLabel = "取消",
        onDismissAction = { confirmDelete = false },
      ) {
        Text(
          "删除后无法恢复该次飞行记录。",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    message?.let { text ->
      KangLiquidDialog(
        onDismissRequest = { message = null },
        title = "提示",
        confirmLabel = "确定",
        onConfirm = { message = null },
        dismissLabel = null,
        onDismissAction = null,
      ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
}

@Composable
private fun FlightVideoThumbnail(mediaUri: String?) {
  val repository = koinInject<ThumbnailRepository>()
  val network = koinInject<NetworkRepository>()
  val cache = koinInject<MemoryThumbnailLoader>()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = rememberIsActiveThumbnailPage()
  val connectionStatuses by network.connectionStatuses.collectAsState()
  val density = LocalDensity.current
  val width = with(density) { 104.dp.roundToPx() }
  val height = with(density) { 60.dp.roundToPx() }
  val parsedRef = remember(mediaUri) { mediaUri?.let { SmbMediaReference.fromUri(Uri.parse(it)) } }
  val isOnline = parsedRef?.connectionId?.let { connectionStatuses[it]?.isConnected } == true
  val dim = maxOf(width, height, 320)

  val initialCached = remember(mediaUri, parsedRef, dim) {
    if (parsedRef != null) {
      if (MediaKinds.isImage(parsedRef.path)) {
        cache.get("flight_img:${parsedRef.connectionId}:320:${parsedRef.path}")
      } else {
        repository.getThumbnailViaProxyFromMemory(parsedRef.connectionId, parsedRef.path, dim)
      }
    } else null
  }
  var bitmap by remember(mediaUri, dim) { mutableStateOf(initialCached) }

  LaunchedEffect(mediaUri, parsedRef, width, height, dim, isOnline, isPageActive) {
    if (bitmap != null || mediaUri == null) return@LaunchedEffect
    if (parsedRef != null) {
      if (MediaKinds.isImage(parsedRef.path)) {
        val key = "flight_img:${parsedRef.connectionId}:320:${parsedRef.path}"
        cache.getOrLoadFromDisk(key)?.let {
          bitmap = it
          return@LaunchedEffect
        }
        if (!isPageActive) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
          val conn = network.getConnectionById(parsedRef.connectionId) ?: return@withContext null
          try {
            loadSmbImageBitmap(network, conn, parsedRef.path, 320, pageToken = pageToken)
          } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            null
          }
        }
        if (loaded != null) {
          cache.putAndPersist(key, loaded)
          bitmap = loaded
        }
      } else {
        if (!isPageActive) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
          val conn = network.getConnectionById(parsedRef.connectionId) ?: return@withContext null
          val name = parsedRef.path.substringAfterLast('/').ifBlank { "video.mp4" }
          repository.getThumbnailViaProxy(
            path = parsedRef.path,
            name = name,
            size = -1L,
            connection = conn,
            dimension = dim,
            pageToken = pageToken,
          )
        }
        if (loaded != null) {
          bitmap = loaded
        }
      }
    } else {
      val video = withContext(Dispatchers.IO) {
        RecentlyPlayedEntity(
          filePath = mediaUri,
          fileName = Uri.parse(mediaUri).lastPathSegment.orEmpty(),
          timestamp = 0,
        ).toVideo()
      }
      repository.getThumbnail(video, width, height)?.let { bitmap = it }
    }
  }
  Box(
    Modifier.size(104.dp, 60.dp).clip(MaterialTheme.shapes.medium)
      .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    contentAlignment = Alignment.Center,
  ) {
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
      ?: Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlightRecordsScaffold(title: String, content: @Composable (PaddingValues) -> Unit) {
  val backStack = LocalBackStack.current
  xyz.mpv.rex.ui.theme.KangAmbientBackdropContainer {
    Scaffold(
      containerColor = Color.Transparent,
      contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
      topBar = {
        TopAppBar(
          title = { Text(title, fontWeight = FontWeight.Bold) },
          colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
          navigationIcon = {
            Box(
              modifier = Modifier
                .padding(start = 10.dp, end = 6.dp)
                .size(40.dp)
                .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome)
                .kangJellyClickable(targetScale = 0.90f) { backStack.navigateBack() },
              contentAlignment = Alignment.Center,
            ) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", modifier = Modifier.size(20.dp))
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
