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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOn
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.kangGlass
import kotlin.math.abs
import kotlin.math.roundToLong

internal val QUICK_MEMORY_ACTIVE_COLOR = Color(0xFFFFB300)
internal val AB_LOOP_A_COLOR = Color(0xFF38BDF8)
internal val AB_LOOP_ACTIVE_COLOR = Color(0xFFFFB300)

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
 * Shared live A-B loop state for the active mpv playback session (consumed by Seekbar & Shorts scrubber
 * so the looping segment renders as a luminous cyan/gold highlight band).
 */
@Serializable
data class KangAbLoopState(
  val videoKey: String? = null,
  val aSeconds: Double? = null,
  val bSeconds: Double? = null,
) {
  val hasAOnly: Boolean get() = aSeconds != null && bSeconds == null
  val isLooping: Boolean get() = aSeconds != null && bSeconds != null
}

object KangAbLoopController {
  private val _state = MutableStateFlow(KangAbLoopState())
  val state: StateFlow<KangAbLoopState> = _state.asStateFlow()

  internal fun normalizeRange(a: Double, b: Double): Pair<Double, Double> {
    val lo = minOf(a, b).coerceAtLeast(0.0)
    val hi = maxOf(a, b).coerceAtLeast(lo + 1.0)
    return lo to hi
  }

  internal fun computeQuickWindow(
    centerSeconds: Double,
    durationSeconds: Double,
    halfWindowSeconds: Double = 15.0,
  ): Pair<Double, Double> {
    val safeCenter = centerSeconds.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val safeDur = durationSeconds.takeIf { it.isFinite() && it > 0.0 }
    val start = (safeCenter - halfWindowSeconds).coerceAtLeast(0.0)
    val rawEnd = safeCenter + halfWindowSeconds
    val end = if (safeDur != null) rawEnd.coerceAtMost(safeDur) else rawEnd
    return if (end - start < 1.0 && safeDur != null) {
      val adjStart = (safeDur - 2.0).coerceAtLeast(0.0)
      adjStart to safeDur.coerceAtLeast(adjStart + 1.0)
    } else {
      start to end.coerceAtLeast(start + 1.0)
    }
  }

  fun resetForVideo(videoKey: String?) {
    if (_state.value.videoKey != videoKey) {
      clearMpvAbLoop()
      _state.value = KangAbLoopState(videoKey = videoKey)
    }
  }

  fun clear(videoKey: String? = _state.value.videoKey) {
    clearMpvAbLoop()
    _state.value = KangAbLoopState(videoKey = videoKey)
  }

  /**
   * 3-step tap state machine:
   * 1. Idle -> Set A at [nowSeconds].
   * 2. Has A -> Set B at [nowSeconds] (auto-swapping if B < A) and activate native mpv seamless A-B loop.
   * 3. Looping -> Clear A-B loop.
   */
  fun onTap(videoKey: String?, nowSeconds: Double): KangAbLoopState {
    if (!nowSeconds.isFinite() || nowSeconds < 0.0) return _state.value
    val cur = if (_state.value.videoKey == videoKey) _state.value else KangAbLoopState(videoKey = videoKey)
    val next = when {
      cur.isLooping -> {
        clearMpvAbLoop()
        KangAbLoopState(videoKey = videoKey)
      }
      cur.hasAOnly -> {
        val (lo, hi) = normalizeRange(cur.aSeconds!!, nowSeconds)
        applyMpvAbLoop(lo, hi)
        KangAbLoopState(videoKey = videoKey, aSeconds = lo, bSeconds = hi)
      }
      else -> {
        clearMpvAbLoop()
        expandMpvRamBufferForAbLoop()
        KangAbLoopState(videoKey = videoKey, aSeconds = nowSeconds.coerceAtLeast(0.0), bSeconds = null)
      }
    }
    _state.value = next
    return next
  }

  /**
   * Long-press shortcut: immediately locks a ±15s loop centered on [nowSeconds].
   */
  fun setQuickWindow(videoKey: String?, nowSeconds: Double, durationSeconds: Double): KangAbLoopState {
    val (lo, hi) = computeQuickWindow(nowSeconds, durationSeconds, halfWindowSeconds = 15.0)
    applyMpvAbLoop(lo, hi)
    val next = KangAbLoopState(videoKey = videoKey, aSeconds = lo, bSeconds = hi)
    _state.value = next
    return next
  }

  private fun expandMpvRamBufferForAbLoop() {
    runCatching {
      // Pin the entire A->B loop inside libmpv's pure-RAM demuxer cache (192 MiB back/forward)
      // so B->A loop wraps execute in 0ms from RAM with zero SMB HTTP re-buffering.
      MPVLib.setPropertyString("cache-on-disk", "no")
      MPVLib.setPropertyString("demuxer-donate-buffer", "yes")
      MPVLib.setPropertyString("demuxer-seekable-cache", "yes")
      MPVLib.setPropertyString("demuxer-max-bytes", SMB_AB_LOOP_MAX_BYTES.toString())
      MPVLib.setPropertyString("demuxer-max-back-bytes", SMB_AB_LOOP_BACK_BYTES.toString())
      MPVLib.setPropertyString("cache-pause-wait", "0.5")
    }
  }

  private fun restoreDefaultMpvRamBuffer() {
    runCatching {
      MPVLib.setPropertyString("demuxer-max-bytes", SMB_DEFAULT_MAX_BYTES.toString())
      MPVLib.setPropertyString("demuxer-max-back-bytes", SMB_DEFAULT_BACK_BYTES.toString())
      MPVLib.setPropertyString("cache-pause-wait", "2")
    }
  }

  private fun applyMpvAbLoop(a: Double, b: Double) {
    expandMpvRamBufferForAbLoop()
    runCatching {
      MPVLib.setPropertyDouble("ab-loop-a", a)
      MPVLib.setPropertyDouble("ab-loop-b", b)
    }
  }

  private fun clearMpvAbLoop() {
    runCatching {
      MPVLib.setPropertyString("ab-loop-a", "no")
      MPVLib.setPropertyString("ab-loop-b", "no")
    }
    restoreDefaultMpvRamBuffer()
  }
}

/**
 * Per-video multi-highlight timestamp bookmark store (up to 12 highlights per video),
 * 100% backward-compatible with legacy single-bookmark preferences (`PREF_KEY` / `PREF_META_KEY`).
 *
 * Each video is keyed by its canonical URI (SMB `kang-smb://...` via [NetworkStreamingProxy.smbMediaReference]
 * or raw media path), shared seamlessly between the main player, Shorts, Seekbar ticks, SMB prefetch,
 * and cross-device NAS sync.
 */
object KangVideoQuickMemoryStore {
  private const val PREF_KEY = "kang_video_quick_memory_v1"
  private const val PREF_META_KEY = "kang_video_quick_memory_meta_v2"
  private const val PREF_HIGHLIGHTS_KEY = "kang_video_highlights_v3"
  private const val MAX_VIDEOS = 500
  const val MAX_HIGHLIGHTS_PER_VIDEO = 12
  private const val DEDUP_WINDOW_SECONDS = 2.0

  private val json = Json { ignoreUnknownKeys = true }
  private val serializer = MapSerializer(String.serializer(), Double.serializer())
  private val metaSerializer = MapSerializer(String.serializer(), KangQuickMemoryEntry.serializer())
  private val highlightsSerializer = MapSerializer(String.serializer(), ListSerializer(KangQuickMemoryEntry.serializer()))

  private fun pref(prefs: PreferenceStore): Preference<String> = prefs.getString(PREF_KEY, "{}")
  private fun metaPref(prefs: PreferenceStore): Preference<String> = prefs.getString(PREF_META_KEY, "{}")
  internal fun highlightsPref(prefs: PreferenceStore): Preference<String> = prefs.getString(PREF_HIGHLIGHTS_KEY, "{}")

  fun observeAll(prefs: PreferenceStore): Flow<Map<String, Double>> =
    observeAllHighlights(prefs).map { map ->
      map.mapNotNull { (k, list) -> list.firstOrNull()?.let { k to it.seconds } }.toMap()
    }

  fun observeAllHighlights(prefs: PreferenceStore): Flow<Map<String, List<KangQuickMemoryEntry>>> =
    combine(
      pref(prefs).changes(),
      metaPref(prefs).changes(),
      highlightsPref(prefs).changes(),
    ) { _, _, _ ->
      getAllHighlights(prefs)
    }

  fun observeHighlights(prefs: PreferenceStore, videoKey: String?): Flow<List<KangQuickMemoryEntry>> =
    observeAllHighlights(prefs).map { all ->
      val clean = normalizeKey(videoKey) ?: return@map emptyList()
      all[clean].orEmpty()
    }

  fun getAll(prefs: PreferenceStore): Map<String, Double> =
    getAllHighlights(prefs).mapNotNull { (k, list) -> list.firstOrNull()?.let { k to it.seconds } }.toMap()

  fun getAllEntries(prefs: PreferenceStore): Map<String, KangQuickMemoryEntry> =
    getAllHighlights(prefs).mapNotNull { (k, list) -> list.firstOrNull()?.let { k to it } }.toMap()

  fun getAllHighlights(prefs: PreferenceStore): Map<String, List<KangQuickMemoryEntry>> {
    val v3 = decodeHighlights(highlightsPref(prefs).get())
    val legacy = decode(pref(prefs).get())
    val meta = decodeEntries(metaPref(prefs).get())

    val merged = LinkedHashMap<String, List<KangQuickMemoryEntry>>()
    // First pull any legacy-only videos so upgrading users keep 100% of old bookmarks
    for ((k, sec) in legacy) {
      if (k !in v3) {
        val m = meta[k]
        val entry = if (m != null && abs(m.s - sec) < 0.05) m else KangQuickMemoryEntry(s = sec)
        merged[k] = listOf(entry)
      }
    }
    for ((k, m) in meta) {
      if (k !in v3 && k !in merged) {
        merged[k] = listOf(m)
      }
    }
    for ((k, list) in v3) {
      if (list.isNotEmpty()) {
        merged[k] = sanitizeHighlightList(list)
      }
    }
    return merged
  }

  fun getHighlights(prefs: PreferenceStore, videoKey: String?): List<KangQuickMemoryEntry> {
    val clean = normalizeKey(videoKey) ?: return emptyList()
    return getAllHighlights(prefs)[clean].orEmpty()
  }

  fun get(prefs: PreferenceStore, videoKey: String): Double? =
    getHighlights(prefs, videoKey).firstOrNull()?.seconds

  fun getEntry(prefs: PreferenceStore, videoKey: String): KangQuickMemoryEntry? =
    getHighlights(prefs, videoKey).firstOrNull()

  fun getEntryForSmb(prefs: PreferenceStore, connectionId: Long, filePath: String): KangQuickMemoryEntry? {
    if (connectionId <= 0L || filePath.isBlank()) return null
    val uri = SmbMediaReference(connectionId, filePath).toUri().toString()
    return getEntry(prefs, uri)
  }

  /**
   * Legacy single-save entry point: updates/replaces if only 1 highlight exists or adds via [addHighlight].
   * Kept 100% compatible with callers & existing tests.
   */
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
    val entry = KangQuickMemoryEntry(
      s = clamped,
      d = if (durationSeconds.isFinite() && durationSeconds > 0.0) durationSeconds else 0.0,
      b = if (byteOffset >= 0L) byteOffset else -1L,
      f = if (fileSize > 0L) fileSize else -1L,
    )
    setVideoHighlights(prefs, clean, listOf(entry))
    return clamped
  }

  /**
   * Adds a new highlight bookmark to [videoKey] (or updates an existing highlight within 2s).
   * Returns (updatedSortedList, insertedOrUpdatedIndex, wasUpdatedExisting).
   */
  fun addHighlight(
    prefs: PreferenceStore,
    videoKey: String,
    seconds: Double,
    durationSeconds: Double = 0.0,
    byteOffset: Long = -1L,
    fileSize: Long = -1L,
  ): Triple<List<KangQuickMemoryEntry>, Int, Boolean>? {
    val clean = normalizeKey(videoKey) ?: return null
    if (!seconds.isFinite()) return null
    val clamped = seconds.coerceAtLeast(0.0)
    val newEntry = KangQuickMemoryEntry(
      s = clamped,
      d = if (durationSeconds.isFinite() && durationSeconds > 0.0) durationSeconds else 0.0,
      b = if (byteOffset >= 0L) byteOffset else -1L,
      f = if (fileSize > 0L) fileSize else -1L,
    )
    val existing = getHighlights(prefs, clean).toMutableList()
    val nearbyIdx = existing.indexOfFirst { abs(it.seconds - clamped) <= DEDUP_WINDOW_SECONDS }
    val updatedExisting = nearbyIdx >= 0
    if (updatedExisting) {
      existing[nearbyIdx] = newEntry
    } else {
      if (existing.size >= MAX_HIGHLIGHTS_PER_VIDEO) {
        // Drop the oldest/furthest duplicate slot? Keep capacity bounded cleanly by replacing the last or refusing:
        // Replace the closest existing point if full so the user's new mark is always honored.
        val closestIdx = existing.indices.minByOrNull { abs(existing[it].seconds - clamped) } ?: 0
        existing[closestIdx] = newEntry
      } else {
        existing.add(newEntry)
      }
    }
    val sorted = sanitizeHighlightList(existing)
    setVideoHighlights(prefs, clean, sorted)
    val finalIdx = sorted.indexOfFirst { abs(it.seconds - clamped) < 0.05 }.coerceAtLeast(0)
    return Triple(sorted, finalIdx, updatedExisting)
  }

  fun removeHighlight(prefs: PreferenceStore, videoKey: String, index: Int): List<KangQuickMemoryEntry> {
    val clean = normalizeKey(videoKey) ?: return emptyList()
    val existing = getHighlights(prefs, clean).toMutableList()
    if (index !in existing.indices) return existing
    existing.removeAt(index)
    setVideoHighlights(prefs, clean, existing)
    return existing
  }

  fun mergeVideoHighlights(
    prefs: PreferenceStore,
    videoKey: String,
    incoming: List<KangQuickMemoryEntry>,
  ) {
    val clean = normalizeKey(videoKey) ?: return
    val combined = sanitizeHighlightList(getHighlights(prefs, clean) + incoming)
    setVideoHighlights(prefs, clean, combined)
  }

  fun setVideoHighlights(
    prefs: PreferenceStore,
    videoKey: String,
    highlights: List<KangQuickMemoryEntry>,
  ) {
    val clean = normalizeKey(videoKey) ?: return
    val sanitized = sanitizeHighlightList(highlights)

    val allV3 = LinkedHashMap(getAllHighlights(prefs))
    val legacy = LinkedHashMap(decode(pref(prefs).get()))
    val meta = LinkedHashMap(decodeEntries(metaPref(prefs).get()))

    if (sanitized.isEmpty()) {
      allV3.remove(clean)
      legacy.remove(clean)
      meta.remove(clean)
    } else {
      allV3.remove(clean)
      allV3[clean] = sanitized
      while (allV3.size > MAX_VIDEOS) {
        val oldest = allV3.keys.firstOrNull() ?: break
        allV3.remove(oldest)
      }
      val primary = sanitized.first()
      legacy.remove(clean)
      legacy[clean] = primary.seconds
      while (legacy.size > MAX_VIDEOS) {
        val oldest = legacy.keys.firstOrNull() ?: break
        legacy.remove(oldest)
      }
      meta.remove(clean)
      meta[clean] = primary
      while (meta.size > MAX_VIDEOS) {
        val oldest = meta.keys.firstOrNull() ?: break
        meta.remove(oldest)
      }
    }

    pref(prefs).set(encode(legacy))
    metaPref(prefs).set(encodeEntries(meta))
    highlightsPref(prefs).set(encodeHighlights(allV3))
  }

  fun clear(prefs: PreferenceStore, videoKey: String) {
    setVideoHighlights(prefs, videoKey, emptyList())
  }

  /**
   * Cycles cleanly to the next highlight strictly ahead of [currentSeconds] (+1.2s tolerance),
   * wrapping back to index 0 when past the last highlight.
   */
  internal fun pickNextHighlight(
    highlights: List<KangQuickMemoryEntry>,
    currentSeconds: Double,
  ): Pair<Int, KangQuickMemoryEntry>? {
    if (highlights.isEmpty()) return null
    val safeNow = if (currentSeconds.isFinite()) currentSeconds else -10.0
    val nextIdx = highlights.indexOfFirst { it.seconds > safeNow + 1.2 }
    val targetIdx = if (nextIdx >= 0) nextIdx else 0
    return targetIdx to highlights[targetIdx]
  }

  internal fun sanitizeHighlightList(raw: List<KangQuickMemoryEntry>): List<KangQuickMemoryEntry> {
    val valid = raw
      .filter { it.s.isFinite() && it.s >= 0.0 }
      .sortedBy { it.s }
    val deduped = ArrayList<KangQuickMemoryEntry>(valid.size.coerceAtMost(MAX_HIGHLIGHTS_PER_VIDEO))
    for (item in valid) {
      val last = deduped.lastOrNull()
      if (last != null && abs(last.s - item.s) <= DEDUP_WINDOW_SECONDS) {
        // Keep the richer entry (preferring one with byteOffset / duration metadata)
        if (last.b < 0L && item.b >= 0L) {
          deduped[deduped.lastIndex] = item
        }
      } else if (deduped.size < MAX_HIGHLIGHTS_PER_VIDEO) {
        deduped.add(item)
      }
    }
    return deduped
  }

  /**
   * Computes the target byte offset in [actualFileSize] for pre-caching a remembered video segment.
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

  internal fun decodeHighlights(raw: String): Map<String, List<KangQuickMemoryEntry>> {
    if (raw.isBlank() || raw == "{}") return emptyMap()
    return runCatching {
      json.decodeFromString(highlightsSerializer, raw)
        .mapValues { (_, list) -> sanitizeHighlightList(list) }
        .filter { (k, list) -> k.isNotBlank() && list.isNotEmpty() }
    }.getOrDefault(emptyMap())
  }

  internal fun encodeHighlights(map: Map<String, List<KangQuickMemoryEntry>>): String =
    runCatching { json.encodeToString(highlightsSerializer, map) }.getOrDefault("{}")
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
 * Multi-highlight bookmark button for the main video player (placed in the thumb-reachable bottom bar):
 * - Single tap: cycles smoothly to the next saved highlight for this video.
 * - Long press: adds a new highlight at the current timestamp (up to 12 per video, shown as glowing
 *   golden markers on the seekbar).
 * - Double tap: opens a compact Liquid Glass highlight popup to jump directly to or remove any mark.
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
  val allHighlights by remember(prefs) { KangVideoQuickMemoryStore.observeAllHighlights(prefs) }
    .collectAsState(initial = remember(prefs) { KangVideoQuickMemoryStore.getAllHighlights(prefs) })

  val videoKey by produceState<String?>(null) {
    while (true) {
      value = runCatching {
        KangVideoQuickMemoryStore.canonicalKeyFromMpvPath(MPVLib.getPropertyString("path"))
      }.getOrNull()
      delay(450)
    }
  }
  val activeKey = videoKey ?: return
  val highlights = allHighlights[activeKey].orEmpty()
  val isSet = highlights.isNotEmpty()
  var showManagerPopup by remember(activeKey) { mutableStateOf(false) }

  // Reset A-B loop cleanly whenever the active video changes.
  LaunchedEffect(activeKey) {
    KangAbLoopController.resetForVideo(activeKey)
  }

  LaunchedEffect(activeKey, highlights.firstOrNull()?.seconds) {
    if (highlights.isEmpty()) return@LaunchedEffect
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
    iconScale.animateTo(1.24f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium))
    iconScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
  }
  LaunchedEffect(savePulseNonce) {
    if (savePulseNonce == 0) return@LaunchedEffect
    ringProgress.snapTo(0f)
    ringProgress.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    ringProgress.snapTo(0f)
  }
  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconScale.snapTo(0.84f)
    iconRotation.snapTo(-22f)
    iconScale.animateTo(1.14f, spring(dampingRatio = 0.52f, stiffness = 460f))
    iconScale.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 360f))
  }
  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconRotation.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
  }
  LaunchedEffect(emptyShakeNonce) {
    if (emptyShakeNonce == 0) return@LaunchedEffect
    iconOffsetX.snapTo(0f)
    for (target in listOf(-6f, 6f, -4f, 4f, 0f)) {
      iconOffsetX.animateTo(target, tween(42))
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

  val seekExact: (Double) -> Unit = { targetSec ->
    if (onSeekToExact != null) {
      onSeekToExact(targetSec)
    } else {
      runCatching { MPVLib.command("seek", targetSec.toString(), "absolute+exact") }
    }
  }

  val rp = ringProgress.value
  val shape = CircleShape

  Box(contentAlignment = Alignment.Center) {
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
            if (highlights.isNotEmpty()) {
              val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: -10.0
              val picked = KangVideoQuickMemoryStore.pickNextHighlight(highlights, nowSec)
              if (picked != null) {
                val (idx, entry) = picked
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                jumpPulseNonce++
                seekExact(entry.seconds)
                val suffix = if (highlights.size > 1) " ${idx + 1}/${highlights.size}" else ""
                Toast.makeText(context, "高光$suffix · ${formatQuickMemoryTime(entry.seconds)}", Toast.LENGTH_SHORT).show()
              }
            } else {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              emptyShakeNonce++
              Toast.makeText(context, "长按添加高光书签（双击管理）", Toast.LENGTH_SHORT).show()
            }
          },
          onDoubleClick = {
            if (highlights.isNotEmpty()) {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              showManagerPopup = true
            }
          },
          onLongClick = {
            val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
            if (nowSec != null && nowSec.isFinite() && nowSec >= 0.0) {
              val durationSec = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
              val streamPos = runCatching { MPVLib.getPropertyLong("stream-pos") }.getOrNull() ?: -1L
              val fileSize = runCatching { MPVLib.getPropertyLong("file-size") }.getOrNull() ?: -1L
              val res = KangVideoQuickMemoryStore.addHighlight(
                prefs = prefs,
                videoKey = activeKey,
                seconds = nowSec,
                durationSeconds = durationSec,
                byteOffset = streamPos,
                fileSize = fileSize,
              )
              if (res != null) {
                val (list, idx, updated) = res
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                savePulseNonce++
                val label = formatQuickMemoryTime(nowSec)
                Toast.makeText(
                  context,
                  if (updated) "已更新高光 #${idx + 1} · $label" else "已添加高光 #${idx + 1}（共 ${list.size} 个）· $label",
                  Toast.LENGTH_SHORT,
                ).show()
              }
            } else {
              Toast.makeText(context, "视频加载完成后可长按打高光点", Toast.LENGTH_SHORT).show()
            }
          },
        )
        .semantics {
          contentDescription = if (highlights.isNotEmpty()) {
            "多高光书签 共${highlights.size}个，轻点轮切，长按新增，双击管理"
          } else {
            "高光书签，长按添加高光时间点"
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
            .size(20.dp)
            .graphicsLayer {
              scaleX = iconScale.value
              scaleY = iconScale.value
              rotationZ = iconRotation.value
              translationX = iconOffsetX.value
            },
        )
        AnimatedVisibility(
          visible = isSet,
          enter = fadeIn(tween(180)) + expandHorizontally(spring(dampingRatio = 0.78f, stiffness = 400f)),
          exit = fadeOut(tween(120)) + shrinkHorizontally(tween(140)),
        ) {
          val badgeLabel = if (highlights.size > 1) {
            "${highlights.size}点"
          } else {
            highlights.firstOrNull()?.let { formatQuickMemoryTime(it.seconds) }.orEmpty()
          }
          Text(
            text = badgeLabel,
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

    if (showManagerPopup && highlights.isNotEmpty()) {
      HighlightManagerPopup(
        highlights = highlights,
        onJump = { entry ->
          showManagerPopup = false
          jumpPulseNonce++
          seekExact(entry.seconds)
        },
        onRemove = { idx ->
          val remaining = KangVideoQuickMemoryStore.removeHighlight(prefs, activeKey, idx)
          if (remaining.isEmpty()) showManagerPopup = false
        },
        onDismiss = { showManagerPopup = false },
      )
    }
  }
}

/**
 * Compact Apple iOS 26 dark Liquid Glass highlight manager popup (opened on double-tap of bookmark button).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HighlightManagerPopup(
  highlights: List<KangQuickMemoryEntry>,
  onJump: (KangQuickMemoryEntry) -> Unit,
  onRemove: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  Popup(
    alignment = Alignment.TopCenter,
    onDismissRequest = onDismiss,
    properties = PopupProperties(focusable = true),
  ) {
    Box(
      modifier = Modifier
        .padding(bottom = 8.dp)
        .widthIn(min = 180.dp, max = 320.dp)
        .kangGlass(
          shape = RoundedCornerShape(22.dp),
          base = Color(0xFF141824),
          emphasized = true,
          darkSurface = true,
          tier = KangGlassTier.Chrome,
        )
        .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "高光书签 (${highlights.size})",
          color = Color.White.copy(alpha = 0.88f),
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          highlights.forEachIndexed { idx, item ->
            Row(
              modifier = Modifier
                .clip(CircleShape)
                .background(QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = 0.18f))
                .border(0.8.dp, QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = 0.45f), CircleShape)
                .clickable { onJump(item) }
                .padding(start = 9.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = formatQuickMemoryTime(item.seconds),
                color = QUICK_MEMORY_ACTIVE_COLOR,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
              )
              Box(
                modifier = Modifier
                  .size(18.dp)
                  .clip(CircleShape)
                  .clickable { onRemove(idx) },
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Default.Close,
                  contentDescription = "删除高光点",
                  tint = Color.White.copy(alpha = 0.78f),
                  modifier = Modifier.size(12.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

/**
 * Seamless A-B interval loop button for the main video player:
 * - 1st tap: marks A point (cyan `A mm:ss`).
 * - 2nd tap: marks B point and starts native libmpv seamless A-B loop (gold `A⇄B`).
 * - 3rd tap: clears loop.
 * - Long press: instant ±15s quick loop centered on current position!
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerAbLoopButton(
  buttonSize: Dp = 38.dp,
) {
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val loopState by KangAbLoopController.state.collectAsState()
  val videoKey by produceState<String?>(null) {
    while (true) {
      value = runCatching {
        KangVideoQuickMemoryStore.canonicalKeyFromMpvPath(MPVLib.getPropertyString("path"))
      }.getOrNull()
      delay(450)
    }
  }
  val activeKey = videoKey ?: return
  val activeLoop = if (loopState.videoKey == activeKey) loopState else KangAbLoopState(videoKey = activeKey)

  val tintColor by animateColorAsState(
    targetValue = when {
      activeLoop.isLooping -> AB_LOOP_ACTIVE_COLOR
      activeLoop.hasAOnly -> AB_LOOP_A_COLOR
      else -> Color.White
    },
    animationSpec = tween(200),
    label = "abLoopTint",
  )
  val bgColor by animateColorAsState(
    targetValue = when {
      activeLoop.isLooping -> AB_LOOP_ACTIVE_COLOR.copy(alpha = 0.22f)
      activeLoop.hasAOnly -> AB_LOOP_A_COLOR.copy(alpha = 0.20f)
      else -> Color.Transparent
    },
    animationSpec = tween(200),
    label = "abLoopBg",
  )
  val borderColor by animateColorAsState(
    targetValue = when {
      activeLoop.isLooping -> AB_LOOP_ACTIVE_COLOR.copy(alpha = 0.56f)
      activeLoop.hasAOnly -> AB_LOOP_A_COLOR.copy(alpha = 0.52f)
      else -> Color.Transparent
    },
    animationSpec = tween(200),
    label = "abLoopBorder",
  )

  val label = when {
    activeLoop.isLooping -> "A⇄B"
    activeLoop.hasAOnly -> "A ${formatQuickMemoryTime(activeLoop.aSeconds ?: 0.0)}"
    else -> "A-B"
  }

  Box(
    modifier = Modifier
      .height(buttonSize)
      .defaultMinSize(minWidth = buttonSize)
      .animateContentSize(animationSpec = spring(dampingRatio = 0.76f, stiffness = 380f))
      .clip(CircleShape)
      .background(bgColor)
      .border(if (activeLoop.isLooping || activeLoop.hasAOnly) 1.dp else 0.dp, borderColor, CircleShape)
      .combinedClickable(
        role = Role.Button,
        onClick = {
          val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: return@combinedClickable
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          val next = KangAbLoopController.onTap(activeKey, nowSec)
          val msg = when {
            next.isLooping -> "已开启 A-B 循环（${formatQuickMemoryTime(next.aSeconds!!)} ⇄ ${formatQuickMemoryTime(next.bSeconds!!)}）"
            next.hasAOnly -> "已设 A 点 ${formatQuickMemoryTime(next.aSeconds!!)}，再点一次设 B 点"
            else -> "已取消 A-B 循环"
          }
          Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        },
        onLongClick = {
          val nowSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: return@combinedClickable
          val durSec = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          val next = KangAbLoopController.setQuickWindow(activeKey, nowSec, durSec)
          Toast.makeText(
            context,
            "已快捷循环 ±15s（${formatQuickMemoryTime(next.aSeconds!!)} ⇄ ${formatQuickMemoryTime(next.bSeconds!!)}）",
            Toast.LENGTH_SHORT,
          ).show()
        },
      )
      .padding(horizontal = 9.dp)
      .semantics { contentDescription = "A-B 区间循环，长按快捷循环前后 15 秒" },
    contentAlignment = Alignment.Center,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = if (activeLoop.isLooping) Icons.Default.RepeatOn else Icons.Default.Repeat,
        contentDescription = null,
        tint = tintColor,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = label,
        color = tintColor,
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

/**
 * Vertical Liquid Glass multi-highlight button placed beside the favorite heart in Shorts players.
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
  val allHighlights by remember(prefs) { KangVideoQuickMemoryStore.observeAllHighlights(prefs) }
    .collectAsState(initial = remember(prefs) { KangVideoQuickMemoryStore.getAllHighlights(prefs) })

  val cleanKey = remember(videoKey) { KangVideoQuickMemoryStore.normalizeKey(videoKey) }
  val highlights = cleanKey?.let { allHighlights[it] }.orEmpty()
  val isSet = highlights.isNotEmpty()
  var showManagerPopup by remember(cleanKey) { mutableStateOf(false) }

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
    iconScale.animateTo(1.28f, spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium))
    iconScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
  }
  LaunchedEffect(savePulseNonce) {
    if (savePulseNonce == 0) return@LaunchedEffect
    ringProgress.snapTo(0f)
    ringProgress.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    ringProgress.snapTo(0f)
  }
  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconScale.snapTo(0.84f)
    iconRotation.snapTo(-24f)
    iconScale.animateTo(1.16f, spring(dampingRatio = 0.52f, stiffness = 460f))
    iconScale.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 360f))
  }
  LaunchedEffect(jumpPulseNonce) {
    if (jumpPulseNonce == 0) return@LaunchedEffect
    iconRotation.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
  }
  LaunchedEffect(emptyShakeNonce) {
    if (emptyShakeNonce == 0) return@LaunchedEffect
    iconOffsetX.snapTo(0f)
    for (target in listOf(-6f, 6f, -4f, 4f, 0f)) {
      iconOffsetX.animateTo(target, tween(42))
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

  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Box(
      modifier = Modifier
        .graphicsLayer {
          scaleX = pillScale
          scaleY = pillScale
        }
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .kangGlass(shape, Color(0xFF14131D), darkSurface = true, emphasized = true, tier = KangGlassTier.Chrome)
        .border(if (isSet) 1.1.dp else 0.dp, borderTint, shape)
        .clip(shape)
        .combinedClickable(
          role = Role.Button,
          onClick = {
            if (highlights.isNotEmpty()) {
              val picked = KangVideoQuickMemoryStore.pickNextHighlight(highlights, currentPositionSeconds())
              if (picked != null) {
                val (idx, entry) = picked
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                jumpPulseNonce++
                onJumpTo(entry.seconds)
                val suffix = if (highlights.size > 1) " ${idx + 1}/${highlights.size}" else ""
                Toast.makeText(context, "高光$suffix · ${formatQuickMemoryTime(entry.seconds)}", Toast.LENGTH_SHORT).show()
              }
            } else {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              emptyShakeNonce++
              Toast.makeText(context, "长按添加高光书签（双击管理）", Toast.LENGTH_SHORT).show()
            }
          },
          onDoubleClick = {
            if (highlights.isNotEmpty()) {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              showManagerPopup = true
            }
          },
          onLongClick = {
            val key = cleanKey ?: return@combinedClickable
            val nowSec = currentPositionSeconds()
            if (nowSec.isFinite() && nowSec >= 0.0) {
              val durationSec = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0
              val streamPos = runCatching { MPVLib.getPropertyLong("stream-pos") }.getOrNull() ?: -1L
              val fileSize = runCatching { MPVLib.getPropertyLong("file-size") }.getOrNull() ?: -1L
              val res = KangVideoQuickMemoryStore.addHighlight(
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
              if (res != null) {
                val (list, idx, updated) = res
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                savePulseNonce++
                val label = formatQuickMemoryTime(nowSec)
                Toast.makeText(
                  context,
                  if (updated) "已更新高光 #${idx + 1} · $label" else "已添加高光 #${idx + 1}（共 ${list.size} 个）· $label",
                  Toast.LENGTH_SHORT,
                ).show()
              }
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
          contentDescription = if (isSet) "轮切高光书签" else "长按添加高光",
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
        if (isSet) {
          val label = if (highlights.size > 1) "${highlights.size}点" else formatQuickMemoryTime(highlights.first().seconds)
          Text(
            text = label,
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

    if (showManagerPopup && cleanKey != null && highlights.isNotEmpty()) {
      HighlightManagerPopup(
        highlights = highlights,
        onJump = { entry ->
          showManagerPopup = false
          jumpPulseNonce++
          onJumpTo(entry.seconds)
        },
        onRemove = { idx ->
          val remaining = KangVideoQuickMemoryStore.removeHighlight(prefs, cleanKey, idx)
          if (remaining.isEmpty()) showManagerPopup = false
        },
        onDismiss = { showManagerPopup = false },
      )
    }
  }
}

/**
 * Vertical Liquid Glass A-B loop button for Shorts videos (placed directly below ShortsQuickMemoryButton).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShortsAbLoopButton(
  videoKey: String,
  currentPositionSeconds: () -> Double,
  durationSeconds: () -> Double,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val cleanKey = remember(videoKey) { KangVideoQuickMemoryStore.normalizeKey(videoKey) }
  val loopState by KangAbLoopController.state.collectAsState()
  val activeLoop = if (loopState.videoKey == cleanKey) loopState else KangAbLoopState(videoKey = cleanKey)

  LaunchedEffect(cleanKey) {
    KangAbLoopController.resetForVideo(cleanKey)
  }

  val iconTint by animateColorAsState(
    targetValue = when {
      activeLoop.isLooping -> AB_LOOP_ACTIVE_COLOR
      activeLoop.hasAOnly -> AB_LOOP_A_COLOR
      else -> Color.White
    },
    animationSpec = tween(200),
    label = "shortsAbTint",
  )
  val borderTint by animateColorAsState(
    targetValue = when {
      activeLoop.isLooping -> AB_LOOP_ACTIVE_COLOR.copy(alpha = 0.58f)
      activeLoop.hasAOnly -> AB_LOOP_A_COLOR.copy(alpha = 0.54f)
      else -> Color.Transparent
    },
    animationSpec = tween(200),
    label = "shortsAbBorder",
  )
  val shape = RoundedCornerShape(24.dp)

  Box(
    modifier = modifier
      .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
      .kangGlass(shape, Color(0xFF14131D), darkSurface = true, emphasized = true, tier = KangGlassTier.Chrome)
      .border(if (activeLoop.isLooping || activeLoop.hasAOnly) 1.1.dp else 0.dp, borderTint, shape)
      .clip(shape)
      .combinedClickable(
        role = Role.Button,
        onClick = {
          val key = cleanKey ?: return@combinedClickable
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          val next = KangAbLoopController.onTap(key, currentPositionSeconds())
          val msg = when {
            next.isLooping -> "A-B 循环已开启（${formatQuickMemoryTime(next.aSeconds!!)} ⇄ ${formatQuickMemoryTime(next.bSeconds!!)}）"
            next.hasAOnly -> "已设 A 点 ${formatQuickMemoryTime(next.aSeconds!!)}"
            else -> "已取消 A-B 循环"
          }
          Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        },
        onLongClick = {
          val key = cleanKey ?: return@combinedClickable
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          val next = KangAbLoopController.setQuickWindow(key, currentPositionSeconds(), durationSeconds())
          Toast.makeText(
            context,
            "已快捷循环 ±15s（${formatQuickMemoryTime(next.aSeconds!!)} ⇄ ${formatQuickMemoryTime(next.bSeconds!!)}）",
            Toast.LENGTH_SHORT,
          ).show()
        },
      )
      .padding(horizontal = 8.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Icon(
        imageVector = if (activeLoop.isLooping) Icons.Default.RepeatOn else Icons.Default.Repeat,
        contentDescription = "A-B 区间循环",
        tint = iconTint,
        modifier = Modifier.size(20.dp),
      )
      Text(
        text = when {
          activeLoop.isLooping -> "A⇄B"
          activeLoop.hasAOnly -> "A"
          else -> "A-B"
        },
        color = iconTint,
        style = MaterialTheme.typography.labelSmall.copy(
          fontSize = 10.sp,
          lineHeight = 11.sp,
          fontWeight = FontWeight.Bold,
        ),
        maxLines = 1,
      )
    }
  }
}
