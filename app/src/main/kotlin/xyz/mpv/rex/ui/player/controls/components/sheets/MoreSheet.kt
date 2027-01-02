package xyz.mpv.rex.ui.player.controls.components.sheets

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOn
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.mpv.rex.kang.player.AB_LOOP_A_COLOR
import xyz.mpv.rex.kang.player.AB_LOOP_ACTIVE_COLOR
import xyz.mpv.rex.kang.player.KangAbLoopController
import xyz.mpv.rex.kang.player.KangAbLoopState
import xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore
import xyz.mpv.rex.kang.player.formatQuickMemoryTime
import xyz.mpv.rex.presentation.components.PlayerSheet
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.RepeatMode
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.VideoAspect
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.KangLiquidSlider
import xyz.mpv.rex.ui.theme.kangGlass
import kotlin.math.abs

/**
 * Lightweight process-scoped sleep timer for Kang's player Control Center (zero disk writes).
 */
internal object KangSleepTimer {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var job: Job? = null
  private val _endWallMs = MutableStateFlow<Long?>(null)
  val endWallMs: StateFlow<Long?> = _endWallMs.asStateFlow()

  fun scheduleMinutes(minutes: Int, onExpire: () -> Unit) {
    cancel()
    if (minutes <= 0) return
    val durationMs = minutes * 60_000L
    val target = System.currentTimeMillis() + durationMs
    _endWallMs.value = target
    job = scope.launch {
      delay(durationMs)
      _endWallMs.value = null
      runCatching { MPVLib.setPropertyBoolean("pause", true) }
      onExpire()
    }
  }

  fun cancel() {
    job?.cancel()
    job = null
    _endWallMs.value = null
  }
}

/**
 * Single-page Apple iOS 26 Liquid Glass Control Center sheet for Kang's video player.
 * Replaces the legacy 5-tab upstream MoreSheet with thumb-friendly direct toggles.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MoreSheet(
  onDismissRequest: () -> Unit,
  viewModel: PlayerViewModel,
  onShowSheet: (Sheets) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val activity = context as? PlayerActivity

  val repeatMode by viewModel.repeatMode.collectAsState()
  val videoAspect by viewModel.videoAspect.collectAsState()
  val availableQualities by viewModel.availableVideoQualities.collectAsState()
  val rawSpeed by MPVLib.propFloat["speed"].collectAsState()
  val activePath by MPVLib.propString["path"].collectAsState()
  val abLoopState by KangAbLoopController.state.collectAsState()
  val sleepEndMs by KangSleepTimer.endWallMs.collectAsState()

  val videoKey = remember(activePath) { KangVideoQuickMemoryStore.canonicalKeyFromMpvPath(activePath) }
  val activeLoop = if (abLoopState.videoKey == videoKey) abLoopState else KangAbLoopState(videoKey = videoKey)

  var mirrored by remember {
    mutableStateOf(runCatching { MPVLib.getPropertyString("vf")?.contains("hflip") == true }.getOrDefault(false))
  }
  var nightDim by remember {
    mutableStateOf(runCatching { (MPVLib.getPropertyInt("brightness") ?: 0) <= -12 }.getOrDefault(false))
  }
  var sliderSpeed by remember { mutableFloatStateOf((rawSpeed ?: 1f).coerceIn(0.5f, 3.0f)) }
  LaunchedEffect(rawSpeed) {
    rawSpeed?.let { s ->
      if (abs(s - sliderSpeed) > 0.02f) sliderSpeed = s.coerceIn(0.5f, 3.0f)
    }
  }

  var sleepNowMs by remember(sleepEndMs) { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(sleepEndMs) {
    while (sleepEndMs != null) {
      sleepNowMs = System.currentTimeMillis()
      delay(1_000L)
    }
  }
  val sleepRemainingMin = sleepEndMs?.let { ((it - sleepNowMs).coerceAtLeast(0L) + 59_999L) / 60_000L }

  PlayerSheet(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Header
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "播放控制中心",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (viewModel.hasPlaylistSupport()) {
            ControlMiniPill(
              icon = Icons.AutoMirrored.Filled.PlaylistPlay,
              label = "列表",
              onClick = { onShowSheet(Sheets.Playlist) },
            )
          }
          if (availableQualities.size > 1) {
            ControlMiniPill(
              icon = Icons.Default.HighQuality,
              label = "画质",
              onClick = { onShowSheet(Sheets.VideoQuality) },
            )
          }
        }
      }

      // Row 1 of Control Center 4-column tile grid
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // 1. A-B Loop
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = if (activeLoop.isLooping) Icons.Default.RepeatOn else Icons.Default.Repeat,
          title = when {
            activeLoop.isLooping -> "A⇄B"
            activeLoop.hasAOnly -> "已设 A"
            else -> "A-B 循环"
          },
          subtitle = when {
            activeLoop.isLooping -> "${formatQuickMemoryTime(activeLoop.aSeconds!!)}-${formatQuickMemoryTime(activeLoop.bSeconds!!)}"
            activeLoop.hasAOnly -> formatQuickMemoryTime(activeLoop.aSeconds!!)
            else -> "长按±15s"
          },
          active = activeLoop.isLooping || activeLoop.hasAOnly,
          activeTint = if (activeLoop.isLooping) AB_LOOP_ACTIVE_COLOR else AB_LOOP_A_COLOR,
          onClick = {
            val key = videoKey ?: return@ControlCenterTile
            val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: return@ControlCenterTile
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val next = KangAbLoopController.onTap(key, nowSec)
            val msg = when {
              next.isLooping -> "A-B 循环已开启"
              next.hasAOnly -> "已设 A 点 ${formatQuickMemoryTime(next.aSeconds!!)}"
              else -> "已取消 A-B 循环"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
          },
          onLongClick = {
            val key = videoKey ?: return@ControlCenterTile
            val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: return@ControlCenterTile
            val durSec = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            KangAbLoopController.setQuickWindow(key, nowSec, durSec)
            Toast.makeText(context, "已快捷循环 ±15s", Toast.LENGTH_SHORT).show()
          },
        )

        // 2. Repeat Mode
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = when (repeatMode) {
            RepeatMode.OFF -> Icons.Default.Repeat
            RepeatMode.ONE -> Icons.Default.RepeatOne
            RepeatMode.ALL -> Icons.Default.RepeatOn
          },
          title = "循环模式",
          subtitle = when (repeatMode) {
            RepeatMode.OFF -> "关闭"
            RepeatMode.ONE -> "单曲"
            RepeatMode.ALL -> "列表"
          },
          active = repeatMode != RepeatMode.OFF,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.cycleRepeatMode()
          },
        )

        // 3. Aspect Ratio
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = when (videoAspect) {
            VideoAspect.Fit -> Icons.Default.AspectRatio
            VideoAspect.Stretch -> Icons.Default.ZoomOutMap
            VideoAspect.Crop -> Icons.Default.FitScreen
          },
          title = "画面比例",
          subtitle = when (videoAspect) {
            VideoAspect.Fit -> "适应"
            VideoAspect.Stretch -> "拉伸"
            VideoAspect.Crop -> "裁剪"
          },
          active = videoAspect != VideoAspect.Fit,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            when (videoAspect) {
              VideoAspect.Fit -> viewModel.changeVideoAspect(VideoAspect.Stretch)
              VideoAspect.Stretch -> viewModel.changeVideoAspect(VideoAspect.Crop)
              VideoAspect.Crop -> viewModel.changeVideoAspect(VideoAspect.Fit)
            }
          },
          onLongClick = { onShowSheet(Sheets.AspectRatios) },
        )

        // 4. Horizontal Mirror Flip
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.Flip,
          title = "镜像翻转",
          subtitle = if (mirrored) "已开启" else "正常",
          active = mirrored,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            runCatching { MPVLib.command("vf", "toggle", "hflip") }
            mirrored = !mirrored
          },
        )
      }

      // Row 2 of Control Center 4-column tile grid
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // 5. Screen Rotation
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.ScreenRotation,
          title = "旋转方向",
          subtitle = "横竖切换",
          active = false,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.cycleScreenRotations()
          },
        )

        // 6. Manual PiP (ONLY explicit manual trigger)
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.PictureInPictureAlt,
          title = "手动小窗",
          subtitle = "画中画",
          active = false,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onDismissRequest()
            activity?.enterPipModeHidingOverlay()
          },
        )

        // 7. Night Dim Eye-Comfort Filter
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.DarkMode,
          title = "夜间暗屏",
          subtitle = if (nightDim) "已压暗" else "正常",
          active = nightDim,
          activeTint = Color(0xFF818CF8),
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val next = !nightDim
            runCatching {
              MPVLib.setPropertyInt("brightness", if (next) -18 else 0)
              MPVLib.setPropertyInt("contrast", if (next) -6 else 0)
            }
            nightDim = next
          },
        )

        // 8. Hardware / Software Decoder
        ControlCenterTile(
          modifier = Modifier.weight(1f),
          icon = Icons.Default.Memory,
          title = "解码器",
          subtitle = "硬解/软解",
          active = false,
          onClick = { onShowSheet(Sheets.Decoders) },
        )
      }

      // Playback Speed Control Card (Liquid Slider + Quick Presets)
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .kangGlass(RoundedCornerShape(20.dp), tier = KangGlassTier.Card)
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text("播放倍速", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          }
          Text(
            text = String.format("%.2fx", sliderSpeed),
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
          )
        }
        KangLiquidSlider(
          value = sliderSpeed,
          onValueChange = { raw ->
            val snapped = ((raw * 20f).toInt() / 20f).coerceIn(0.5f, 3.0f)
            sliderSpeed = snapped
            runCatching { MPVLib.setPropertyFloat("speed", snapped.toFixed(2)) }
          },
          valueRange = 0.5f..3.0f,
          modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f).forEach { preset ->
            val selected = abs(sliderSpeed - preset) < 0.03f
            Box(
              modifier = Modifier
                .clip(CircleShape)
                .background(
                  if (selected) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                )
                .clickable {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  sliderSpeed = preset
                  runCatching { MPVLib.setPropertyFloat("speed", preset.toFixed(2)) }
                }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
              Text(
                text = if (preset == 1.0f) "1.0x" else "${preset}x",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }

      // Sleep Timer Card
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .kangGlass(RoundedCornerShape(20.dp), tier = KangGlassTier.Card)
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Default.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text("定时暂停", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          }
          Text(
            text = if (sleepRemainingMin != null) "剩余约 ${sleepRemainingMin} 分钟" else "未开启",
            style = MaterialTheme.typography.labelMedium,
            color = if (sleepRemainingMin != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (sleepRemainingMin != null) FontWeight.SemiBold else FontWeight.Normal,
          )
        }
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          listOf(0 to "关闭", 15 to "15分", 30 to "30分", 45 to "45分", 60 to "60分").forEach { (mins, label) ->
            val selected = (mins == 0 && sleepEndMs == null)
            Box(
              modifier = Modifier
                .clip(CircleShape)
                .background(
                  if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                  else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
                )
                .clickable {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  if (mins == 0) {
                    KangSleepTimer.cancel()
                    Toast.makeText(context, "已关闭定时暂停", Toast.LENGTH_SHORT).show()
                  } else {
                    KangSleepTimer.scheduleMinutes(mins) {
                      Toast.makeText(context, "定时暂停已生效", Toast.LENGTH_SHORT).show()
                    }
                    Toast.makeText(context, "${mins} 分钟后自动暂停", Toast.LENGTH_SHORT).show()
                  }
                }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
              Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }

      Spacer(modifier = Modifier.height(6.dp))
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ControlCenterTile(
  icon: ImageVector,
  title: String,
  subtitle: String,
  active: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  activeTint: Color = MaterialTheme.colorScheme.primary,
  onLongClick: (() -> Unit)? = null,
) {
  val shape = RoundedCornerShape(18.dp)
  val tint = if (active) activeTint else MaterialTheme.colorScheme.onSurface
  val borderColor = if (active) activeTint.copy(alpha = 0.55f) else Color.Transparent
  Box(
    modifier = modifier
      .kangGlass(shape, tier = KangGlassTier.Card, emphasized = active)
      .border(if (active) 1.dp else 0.dp, borderColor, shape)
      .clip(shape)
      .combinedClickable(
        role = Role.Button,
        onClick = onClick,
        onLongClick = onLongClick,
      )
      .padding(horizontal = 6.dp, vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = title,
        tint = tint,
        modifier = Modifier.size(22.dp),
      )
      Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = tint,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
        color = if (active) activeTint.copy(alpha = 0.88f) else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun ControlMiniPill(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .clip(CircleShape)
      .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 5.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
  }
}
