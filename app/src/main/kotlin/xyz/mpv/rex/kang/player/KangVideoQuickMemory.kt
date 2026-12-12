package xyz.mpv.rex.kang.player

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import xyz.mpv.rex.ui.theme.kangGlass
import kotlin.math.roundToLong

private val QUICK_MEMORY_ACTIVE_COLOR = Color(0xFFFFB300)

@Serializable
data class KangQuickMemoryEntry(
  val s: Double,
  val d: Double = 0.0,
  val b: Long = -1L,
  val f: Long = -1L,
) {
  val seconds: Double get() = s
  val durationSeconds: Double get() = d
  val byteOffset: Long get() = b
  val fileSize: Long get() = f
}

/**
 * Per-video quick timestamp bookmark store persisted in [PreferenceStore].
 *
 * Each video is keyed by its canonical URI (for SMB streams via [NetworkStreamingProxy.smbMediaReference],
 * or raw media path for local/network files), so the main player and Shorts share the exact same
 * remembered timestamp and byte-offset hint for pre-caching the remembered segment on open.
 */
object KangVideoQuickMemoryStore {
  private const val PREF_KEY = "kang_video_quick_memory_v1"
  private const val PREF_META_KEY = "kang_video_quick_memory_meta_v2"
  private const val MAX_ENTRIES = 500
  private val json = Json { ignoreUnknownKeys = true }
  private val serializer = MapSerializer(String.serializer(), Double.serializer())
  private val metaSerializer = MapSerializer(String.serializer(), KangQuickMemoryEntry.serializer())

  private fun pref(prefs: PreferenceStore): Preference<String> = prefs.getString(PREF_KEY, "{}")
  private fun metaPref(prefs: PreferenceStore): Preference<String> = prefs.getString(PREF_META_KEY, "{}")

  fun observeAll(prefs: PreferenceStore): Flow<Map<String, Double>> =
    pref(prefs).changes().map(::decode)

  fun getAll(prefs: PreferenceStore): Map<String, Double> = decode(pref(prefs).get())

  fun getAllEntries(prefs: PreferenceStore): Map<String, KangQuickMemoryEntry> {
    val legacy = decode(pref(prefs).get())
    val meta = decodeEntries(metaPref(prefs).get())
    if (legacy.isEmpty()) return meta
    val merged = LinkedHashMap<String, KangQuickMemoryEntry>(legacy.size)
    for ((k, sec) in legacy) {
      val m = meta[k]
      merged[k] = if (m != null && kotlin.math.abs(m.s - sec) < 0.05) m else KangQuickMemoryEntry(s = sec)
    }
    return merged
  }

  fun get(prefs: PreferenceStore, videoKey: String): Double? {
    val clean = normalizeKey(videoKey) ?: return null
    return getAll(prefs)[clean]
  }

  fun getEntry(prefs: PreferenceStore, videoKey: String): KangQuickMemoryEntry? {
    val clean = normalizeKey(videoKey) ?: return null
    return getAllEntries(prefs)[clean]
  }

  fun getEntryForSmb(prefs: PreferenceStore, connectionId: Long, filePath: String): KangQuickMemoryEntry? {
    if (connectionId <= 0L || filePath.isBlank()) return null
    val uri = SmbMediaReference(connectionId, filePath).toUri().toString()
    return getEntry(prefs, uri)
  }

  fun save(
    prefs: PreferenceStore,
    videoKey: String,
    seconds: Double,
    durationSeconds: Double = 0.0,
    byteOffset: Long = -1L,
    fileSize: Long = -1L,
  ): Double? {
    val clean = normalizeKey(videoKey) ?: return null
    if (!seconds.isFinite()) return null
    val clamped = seconds.coerceAtLeast(0.0)
    val safeDuration = if (durationSeconds.isFinite() && durationSeconds > 0.0) durationSeconds else 0.0
    val safeByteOffset = if (byteOffset >= 0L) byteOffset else -1L
    val safeFileSize = if (fileSize > 0L) fileSize else -1L

    val current = LinkedHashMap(getAll(prefs))
    current.remove(clean)
    current[clean] = clamped
    while (current.size > MAX_ENTRIES) {
      val oldestKey = current.keys.firstOrNull() ?: break
      current.remove(oldestKey)
    }
    pref(prefs).set(encode(current))

    val currentMeta = LinkedHashMap(getAllEntries(prefs))
    currentMeta.remove(clean)
    currentMeta[clean] = KangQuickMemoryEntry(
      s = clamped,
      d = safeDuration,
      b = safeByteOffset,
      f = safeFileSize,
    )
    while (currentMeta.size > MAX_ENTRIES) {
      val oldestKey = currentMeta.keys.firstOrNull() ?: break
      currentMeta.remove(oldestKey)
    }
    metaPref(prefs).set(encodeEntries(currentMeta))
    return clamped
  }

  fun clear(prefs: PreferenceStore, videoKey: String) {
    val clean = normalizeKey(videoKey) ?: return
    val current = LinkedHashMap(getAll(prefs))
    if (current.remove(clean) != null) {
      pref(prefs).set(encode(current))
    }
    val currentMeta = LinkedHashMap(decodeEntries(metaPref(prefs).get()))
    if (currentMeta.remove(clean) != null) {
      metaPref(prefs).set(encodeEntries(currentMeta))
    }
  }

  /**
   * Computes the target byte offset in [actualFileSize] for pre-caching a remembered video segment.
   * Prefers exact mpv `stream-pos` when recorded for the same file size, falling back to proportional
   * timestamp ratio (`seconds / duration * fileSize`).
   */
  internal fun estimateTargetByteOffset(
    entry: KangQuickMemoryEntry,
    actualFileSize: Long,
    actualDurationSeconds: Double = 0.0,
  ): Long? {
    if (actualFileSize <= 0L) return null
    if (entry.byteOffset in 0L until actualFileSize &&
      (entry.fileSize <= 0L || entry.fileSize == actualFileSize)
    ) {
      return entry.byteOffset
    }
    val duration = when {
      actualDurationSeconds.isFinite() && actualDurationSeconds > 0.0 -> actualDurationSeconds
      entry.durationSeconds.isFinite() && entry.durationSeconds > 0.0 -> entry.durationSeconds
      else -> return null
    }
    val ratio = (entry.seconds / duration).coerceIn(0.0, 0.995)
    return (ratio * actualFileSize.toDouble()).toLong().coerceIn(0L, actualFileSize - 1L)
  }

  internal fun normalizeKey(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

  internal fun canonicalKeyFromMpvPath(mpvPath: String?): String? {
    val trimmed = normalizeKey(mpvPath) ?: return null
    val smbUri = NetworkStreamingProxy.smbMediaReference(trimmed)?.toUri()?.toString()
    return smbUri ?: trimmed
  }

  internal fun decode(raw: String): Map<String, Double> {
    if (raw.isBlank() || raw == "{}") return emptyMap()
    return runCatching {
      json.decodeFromString(serializer, raw)
        .filter { (k, v) -> k.isNotBlank() && v.isFinite() && v >= 0.0 }
    }.getOrDefault(emptyMap())
  }

  internal fun encode(map: Map<String, Double>): String =
    runCatching { json.encodeToString(serializer, map) }.getOrDefault("{}")

  internal fun decodeEntries(raw: String): Map<String, KangQuickMemoryEntry> {
    if (raw.isBlank() || raw == "{}") return emptyMap()
    return runCatching {
      json.decodeFromString(metaSerializer, raw)
        .filter { (k, v) -> k.isNotBlank() && v.s.isFinite() && v.s >= 0.0 }
    }.getOrDefault(emptyMap())
  }

  internal fun encodeEntries(map: Map<String, KangQuickMemoryEntry>): String =
    runCatching { json.encodeToString(metaSerializer, map) }.getOrDefault("{}")
}

internal fun formatQuickMemoryTime(seconds: Double): String {
  val total = seconds.coerceAtLeast(0.0).roundToLong()
  val h = total / 3600L
  val m = (total % 3600L) / 60L
  val s = total % 60L
  return if (h > 0L) {
    "%d:%02d:%02d".format(h, m, s)
  } else {
    "%02d:%02d".format(m, s)
  }
}

/**
 * Animated per-video quick memory button placed beside the favorite heart in the main player
 * (works for local, SMB, Jellyfin, and all other video sources in both landscape and portrait).
 *
 * - Long-press: records (or updates) the current playback timestamp for this specific video.
 * - Tap when recorded: jumps straight back to the remembered timestamp with exact seek.
 * - Tap when empty: gentle nudge animation + concise hint.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerQuickMemoryButton(
  buttonSize: Dp = 38.dp,
  onSeekToExact: ((Double) -> Unit)? = null,
) {
  val prefs = koinInject<PreferenceStore>()
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val allMemories by remember(prefs) { KangVideoQuickMemoryStore.observeAll(prefs) }
    .collectAsState(initial = remember(prefs) { KangVideoQuickMemoryStore.getAll(prefs) })

  val videoKey by produceState<String?>(null) {
    while (true) {
      value = runCatching {
        KangVideoQuickMemoryStore.canonicalKeyFromMpvPath(MPVLib.getPropertyString("path"))
      }.getOrNull()
      delay(450)
    }
  }
  val activeKey = videoKey ?: return
  val savedSeconds = allMemories[activeKey]
  val isSet = savedSeconds != null

  // Fallback pre-cache once duration is known (handles legacy bookmarks without saved byteOffset,
  // and immediately warms the newly remembered segment after long-press save).
  LaunchedEffect(activeKey, savedSeconds) {
    if (savedSeconds == null) return@LaunchedEffect
    repeat(20) {
      val mpvPath = runCatching { MPVLib.getPropertyString("path") }.getOrNull()
      val duration = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
      if (!mpvPath.isNullOrBlank() && duration.isFinite() && duration > 0.0) {
        NetworkStreamingProxy.getInstance()?.prefetchRememberedSegmentForUrl(mpvPath, duration)
        return@LaunchedEffect
      }
      delay(250)
    }
  }

  var savePulseNonce by remember { mutableIntStateOf(0) }
  var jumpPulseNonce by remember { mutableIntStateOf(0) }
  var emptyShakeNonce by remember { mutableIntStateOf(0) }

  val iconScale = remember { Animatable(1f) }
  val iconRotation = remember { Animatable(0f) }
  val iconOffsetX = remember { Animatable(0f) }
  val ringProgress = remember { Animatable(0f) }

  LaunchedEffect(savePulseNonce) {
    if (savePulseNonce == 0) return@LaunchedEffect
    iconScale.snapTo(0.76f)
    ringProgress.snapTo(0f)
    iconScale.animateTo(
      targetValue = 1.24f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
    )
    iconScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    )
  }
  LaunchedEffect(savePulseNonce) {
    if (savePulseNonce == 0) return@LaunchedEffect
    ringProgress.snapTo(0f)
    ringProgress.animateTo(1f, animationSpec = tween(520, easing = FastOutSlowInEasing))
    ringProgress.snapTo(0f)
  }

  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconScale.snapTo(0.84f)
    iconRotation.snapTo(-22f)
    iconScale.animateTo(1.14f, animationSpec = spring(dampingRatio = 0.52f, stiffness = 460f))
    iconScale.animateTo(1f, animationSpec = spring(dampingRatio = 0.7f, stiffness = 360f))
  }
  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconRotation.animateTo(0f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
  }

  LaunchedEffect(emptyShakeNonce) {
    if (emptyShakeNonce == 0) return@LaunchedEffect
    iconOffsetX.snapTo(0f)
    for (target in listOf(-6f, 6f, -4f, 4f, 0f)) {
      iconOffsetX.animateTo(target, animationSpec = tween(42))
    }
  }

  val tintColor by animateColorAsState(
    targetValue = if (isSet) QUICK_MEMORY_ACTIVE_COLOR else Color.White,
    animationSpec = tween(240),
    label = "quickMemoryTint",
  )
  val pillBg by animateColorAsState(
    targetValue = if (isSet) QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = 0.22f) else Color.Transparent,
    animationSpec = tween(240),
    label = "quickMemoryBg",
  )
  val pillBorder by animateColorAsState(
    targetValue = if (isSet) QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = 0.56f) else Color.Transparent,
    animationSpec = tween(240),
    label = "quickMemoryBorder",
  )

  val rp = ringProgress.value
  val shape = CircleShape

  Box(
    modifier = Modifier
      .height(buttonSize)
      .defaultMinSize(minWidth = buttonSize)
      .animateContentSize(animationSpec = spring(dampingRatio = 0.76f, stiffness = 380f))
      .clip(shape)
      .background(pillBg)
      .border(if (isSet) 1.dp else 0.dp, pillBorder, shape)
      .combinedClickable(
        role = Role.Button,
        onClick = {
          if (savedSeconds != null) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            jumpPulseNonce++
            if (onSeekToExact != null) {
              onSeekToExact(savedSeconds)
            } else {
              runCatching { MPVLib.command("seek", savedSeconds.toString(), "absolute+exact") }
            }
            Toast.makeText(context, "已回到记忆点 ${formatQuickMemoryTime(savedSeconds)}", Toast.LENGTH_SHORT).show()
          } else {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            emptyShakeNonce++
            Toast.makeText(context, "长按可记忆当前时间点", Toast.LENGTH_SHORT).show()
          }
        },
        onLongClick = {
          val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
          if (nowSec != null && nowSec.isFinite() && nowSec >= 0.0) {
            val hadExisting = savedSeconds != null
            val durationSec = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
            val streamPos = runCatching { MPVLib.getPropertyLong("stream-pos") }.getOrNull() ?: -1L
            val fileSize = runCatching { MPVLib.getPropertyLong("file-size") }.getOrNull() ?: -1L
            KangVideoQuickMemoryStore.save(
              prefs = prefs,
              videoKey = activeKey,
              seconds = nowSec,
              durationSeconds = durationSec,
              byteOffset = streamPos,
              fileSize = fileSize,
            )
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            savePulseNonce++
            val label = formatQuickMemoryTime(nowSec)
            Toast.makeText(
              context,
              if (hadExisting) "已更新记忆点 $label" else "已记忆时间点 $label",
              Toast.LENGTH_SHORT,
            ).show()
          } else {
            Toast.makeText(context, "视频加载完成后可长按记忆时间点", Toast.LENGTH_SHORT).show()
          }
        },
      )
      .semantics {
        contentDescription = if (savedSeconds != null) {
          "快捷记忆 ${formatQuickMemoryTime(savedSeconds)}，点击跳转，长按更新"
        } else {
          "快捷记忆，长按记录当前时长"
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    if (rp > 0f && rp < 1f) {
      Canvas(Modifier.matchParentSize()) {
        val radius = (size.minDimension * 0.42f) + (size.minDimension * 0.55f * rp)
        drawCircle(
          color = QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = (1f - rp) * 0.65f),
          radius = radius,
          center = Offset(size.width / 2f, size.height / 2f),
          style = Stroke(width = 2.dp.toPx()),
        )
      }
    }

    Row(
      modifier = Modifier.padding(horizontal = if (isSet) 9.dp else 0.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = if (isSet) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
        contentDescription = null,
        tint = tintColor,
        modifier = Modifier
          .size(21.dp)
          .graphicsLayer {
            scaleX = iconScale.value
            scaleY = iconScale.value
            rotationZ = iconRotation.value
            translationX = iconOffsetX.value
          },
      )
      AnimatedVisibility(
        visible = savedSeconds != null,
        enter = fadeIn(tween(180)) + expandHorizontally(spring(dampingRatio = 0.78f, stiffness = 400f)),
        exit = fadeOut(tween(120)) + shrinkHorizontally(tween(140)),
      ) {
        Text(
          text = savedSeconds?.let(::formatQuickMemoryTime).orEmpty(),
          color = QUICK_MEMORY_ACTIVE_COLOR,
          style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
          ),
          maxLines = 1,
        )
      }
    }
  }
}

/**
 * Vertical Liquid Glass quick-memory button placed beside the favorite heart in Shorts players.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShortsQuickMemoryButton(
  videoKey: String,
  currentPositionSeconds: () -> Double,
  onJumpTo: (Double) -> Unit,
  modifier: Modifier = Modifier,
) {
  val prefs = koinInject<PreferenceStore>()
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val allMemories by remember(prefs) { KangVideoQuickMemoryStore.observeAll(prefs) }
    .collectAsState(initial = remember(prefs) { KangVideoQuickMemoryStore.getAll(prefs) })

  val cleanKey = remember(videoKey) { KangVideoQuickMemoryStore.normalizeKey(videoKey) }
  val savedSeconds = cleanKey?.let { allMemories[it] }
  val isSet = savedSeconds != null

  var savePulseNonce by remember { mutableIntStateOf(0) }
  var jumpPulseNonce by remember { mutableIntStateOf(0) }
  var emptyShakeNonce by remember { mutableIntStateOf(0) }

  val iconScale = remember { Animatable(1f) }
  val iconRotation = remember { Animatable(0f) }
  val iconOffsetX = remember { Animatable(0f) }
  val ringProgress = remember { Animatable(0f) }

  LaunchedEffect(savePulseNonce) {
    if (savePulseNonce == 0) return@LaunchedEffect
    iconScale.snapTo(0.74f)
    iconScale.animateTo(
      targetValue = 1.28f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium),
    )
    iconScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    )
  }
  LaunchedEffect(savePulseNonce) {
    if (savePulseNonce == 0) return@LaunchedEffect
    ringProgress.snapTo(0f)
    ringProgress.animateTo(1f, animationSpec = tween(520, easing = FastOutSlowInEasing))
    ringProgress.snapTo(0f)
  }

  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconScale.snapTo(0.84f)
    iconRotation.snapTo(-24f)
    iconScale.animateTo(1.16f, animationSpec = spring(dampingRatio = 0.52f, stiffness = 460f))
    iconScale.animateTo(1f, animationSpec = spring(dampingRatio = 0.7f, stiffness = 360f))
  }
  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconRotation.animateTo(0f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
  }

  LaunchedEffect(emptyShakeNonce) {
    if (emptyShakeNonce == 0) return@LaunchedEffect
    iconOffsetX.snapTo(0f)
    for (target in listOf(-6f, 6f, -4f, 4f, 0f)) {
      iconOffsetX.animateTo(target, animationSpec = tween(42))
    }
  }

  val iconTint by animateColorAsState(
    targetValue = if (isSet) QUICK_MEMORY_ACTIVE_COLOR else Color.White,
    animationSpec = tween(240),
    label = "shortsQuickMemoryTint",
  )
  val borderTint by animateColorAsState(
    targetValue = if (isSet) QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = 0.58f) else Color.Transparent,
    animationSpec = tween(240),
    label = "shortsQuickMemoryBorder",
  )
  val pillScale by animateFloatAsState(
    targetValue = if (isSet) 1.03f else 1f,
    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    label = "shortsQuickMemoryPillScale",
  )

  val shape = RoundedCornerShape(24.dp)
  val rp = ringProgress.value

  Box(
    modifier = modifier
      .graphicsLayer {
        scaleX = pillScale
        scaleY = pillScale
      }
      .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
      .kangGlass(shape, Color(0xFF14131D), darkSurface = true)
      .border(if (isSet) 1.1.dp else 0.dp, borderTint, shape)
      .clip(shape)
      .combinedClickable(
        role = Role.Button,
        onClick = {
          if (savedSeconds != null) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            jumpPulseNonce++
            onJumpTo(savedSeconds)
            Toast.makeText(context, "已回到记忆点 ${formatQuickMemoryTime(savedSeconds)}", Toast.LENGTH_SHORT).show()
          } else {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            emptyShakeNonce++
            Toast.makeText(context, "长按可记忆当前时间点", Toast.LENGTH_SHORT).show()
          }
        },
        onLongClick = {
          val key = cleanKey ?: return@combinedClickable
          val nowSec = currentPositionSeconds()
          if (nowSec.isFinite() && nowSec >= 0.0) {
            val hadExisting = savedSeconds != null
            val durationSec = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
            val streamPos = runCatching { MPVLib.getPropertyLong("stream-pos") }.getOrNull() ?: -1L
            val fileSize = runCatching { MPVLib.getPropertyLong("file-size") }.getOrNull() ?: -1L
            KangVideoQuickMemoryStore.save(
              prefs = prefs,
              videoKey = key,
              seconds = nowSec,
              durationSeconds = durationSec,
              byteOffset = streamPos,
              fileSize = fileSize,
            )
            val mpvPath = runCatching { MPVLib.getPropertyString("path") }.getOrNull()
            if (!mpvPath.isNullOrBlank() && durationSec.isFinite() && durationSec > 0.0) {
              NetworkStreamingProxy.getInstance()?.prefetchRememberedSegmentForUrl(mpvPath, durationSec)
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            savePulseNonce++
            val label = formatQuickMemoryTime(nowSec)
            Toast.makeText(
              context,
              if (hadExisting) "已更新记忆点 $label" else "已记忆时间点 $label",
              Toast.LENGTH_SHORT,
            ).show()
          }
        },
      )
      .padding(horizontal = 8.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    if (rp > 0f && rp < 1f) {
      Canvas(Modifier.matchParentSize()) {
        val radius = (size.minDimension * 0.4f) + (size.minDimension * 0.55f * rp)
        drawCircle(
          color = QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = (1f - rp) * 0.65f),
          radius = radius,
          center = Offset(size.width / 2f, size.height / 2f),
          style = Stroke(width = 2.dp.toPx()),
        )
      }
    }

    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Icon(
        imageVector = if (isSet) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
        contentDescription = if (savedSeconds != null) "回到记忆点" else "长按记忆时长",
        tint = iconTint,
        modifier = Modifier
          .size(22.dp)
          .graphicsLayer {
            scaleX = iconScale.value
            scaleY = iconScale.value
            rotationZ = iconRotation.value
            translationX = iconOffsetX.value
          },
      )
      if (savedSeconds != null) {
        Text(
          text = formatQuickMemoryTime(savedSeconds),
          color = QUICK_MEMORY_ACTIVE_COLOR,
          style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
          ),
          maxLines = 1,
          softWrap = false,
        )
      }
    }
  }
}
