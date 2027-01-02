package xyz.mpv.rex.kang.sync

import android.net.Uri
import android.os.Build
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.kang.catalog.KangHiddenMediaStore
import xyz.mpv.rex.kang.catalog.kangHiddenFolders
import xyz.mpv.rex.kang.catalog.kangHiddenMedia
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.catalog.shortsRoots
import xyz.mpv.rex.kang.player.KangQuickMemoryEntry
import xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore
import xyz.mpv.rex.kang.recording.FlightRecord
import xyz.mpv.rex.kang.recording.FlightRecordVideo
import xyz.mpv.rex.kang.server.KangMangaProgressStore
import xyz.mpv.rex.kang.server.KangPinnedFolder
import xyz.mpv.rex.kang.server.KangPinnedFoldersStore
import xyz.mpv.rex.kang.server.MangaProgressEntry
import xyz.mpv.rex.kang.server.kangMangaProgressJson
import xyz.mpv.rex.kang.server.kangPinnedFoldersJson
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.repository.NetworkRepository
import java.io.ByteArrayOutputStream
import kotlin.math.abs

const val KANG_SYNC_FILE_NAME = "kang-sync.json"
internal const val KANG_SYNC_SCHEMA_VERSION = 2
private const val MAX_SYNC_FILE_BYTES = 6 * 1024 * 1024

private val syncJson = Json {
  ignoreUnknownKeys = true
  prettyPrint = true
  encodeDefaults = true
}

@Serializable
data class KangSyncTarget(
  val serverId: Long,
  val serverName: String,
  val folderPath: String,
) {
  fun syncFilePath(): String {
    val cleanFolder = normalizeRemotePath(folderPath)
    return if (cleanFolder.isEmpty()) KANG_SYNC_FILE_NAME else "$cleanFolder/$KANG_SYNC_FILE_NAME"
  }

  fun displayFilePath(): String {
    val cleanFolder = normalizeRemotePath(folderPath)
    return if (cleanFolder.isEmpty()) "/$KANG_SYNC_FILE_NAME" else "/$cleanFolder/$KANG_SYNC_FILE_NAME"
  }
}

@Serializable
data class KangSyncFileEntry(
  val shareKey: String,
  val shareName: String,
  val path: String,
  val fileName: String,
) {
  val identityKey: String get() = "${shareName.lowercase()}|${normalizeRemotePath(path)}"
}

@Serializable
data class KangSyncPinnedFolder(
  val shareKey: String,
  val shareName: String,
  val path: String,
  val displayName: String,
  val pinnedAtMs: Long = 0L,
) {
  val identityKey: String get() = "${shareName.lowercase()}|${normalizeRemotePath(path)}"
}

@Serializable
data class KangSyncMangaProgress(
  val shareKey: String,
  val shareName: String,
  val path: String,
  val pageIndex: Int,
  val totalPages: Int,
  val updatedAtMs: Long,
) {
  val identityKey: String get() = "${shareName.lowercase()}|${normalizeRemotePath(path)}"
}

@Serializable
data class KangSyncVideoHighlights(
  val shareKey: String,
  val shareName: String,
  val path: String,
  val timestampsSec: List<Double> = emptyList(),
  val durationSec: Double = 0.0,
) {
  val identityKey: String get() = "${shareName.lowercase()}|${normalizeRemotePath(path)}"
}

@Serializable
data class KangSyncFlightVideo(
  val shareKey: String = "",
  val shareName: String = "",
  val path: String = "",
  val rawUri: String = "",
  val name: String = "",
  val watchedMs: Long = 0L,
  val visitOrder: Int = 0,
  val lastPositionMs: Long? = null,
)

@Serializable
data class KangSyncFlightRecord(
  val id: String,
  val startedAt: Long,
  val finishedAt: Long,
  val elapsedMs: Long,
  val videos: List<KangSyncFlightVideo> = emptyList(),
)

/**
 * Typed serialized preference entry (`type`: "B" Boolean, "I" Int, "L" Long, "F" Float, "S" String, "SS" StringSet).
 */
@Serializable
data class KangSyncPrefValue(
  val type: String,
  val value: String = "",
  val setValues: List<String> = emptyList(),
)

/**
 * Portable app & player settings snapshot. Strictly excludes credentials, server IPs, biometric locks,
 * local filesystem paths, and thumbnail caches.
 */
@Serializable
data class KangSyncSettingsSnapshot(
  val updatedAtMs: Long = 0L,
  val preferences: Map<String, KangSyncPrefValue> = emptyMap(),
  val shortsRoots: List<KangSyncFileEntry> = emptyList(),
)

/**
 * Portable cross-device configuration snapshot stored as `kang-sync.json` in a user-selected SMB folder.
 * Strictly excludes SMB passwords, usernames, server IPs, biometric lock state, and cached thumbnails.
 */
@Serializable
data class KangSyncPayload(
  val schemaVersion: Int = KANG_SYNC_SCHEMA_VERSION,
  val updatedAtMs: Long = 0L,
  val deviceLabel: String = "",
  val favoriteFiles: List<KangSyncFileEntry> = emptyList(),
  val favoriteDirectories: List<KangSyncFileEntry> = emptyList(),
  val pinnedFolders: List<KangSyncPinnedFolder> = emptyList(),
  val mangaProgress: List<KangSyncMangaProgress> = emptyList(),
  val hiddenMedia: List<KangSyncFileEntry> = emptyList(),
  val hiddenFolders: List<KangSyncFileEntry> = emptyList(),
  val videoHighlights: List<KangSyncVideoHighlights> = emptyList(),
  val flightRecords: List<KangSyncFlightRecord> = emptyList(),
  val settingsSnapshot: KangSyncSettingsSnapshot? = null,
)

enum class KangSyncMode {
  MERGE,
  PUSH_OVERWRITE,
  PULL_OVERWRITE,
}

data class KangSyncSummary(
  val favoriteFiles: Int,
  val favoriteDirectories: Int,
  val pinnedFolders: Int,
  val mangaProgress: Int,
  val videoHighlights: Int = 0,
  val flightRecords: Int = 0,
  val syncedSettingsCount: Int = 0,
  val remoteCreated: Boolean = false,
  val syncedAtMs: Long = System.currentTimeMillis(),
)

sealed interface KangSyncUiState {
  data object Idle : KangSyncUiState
  data class Syncing(val mode: KangSyncMode) : KangSyncUiState
  data class Success(val mode: KangSyncMode, val summary: KangSyncSummary) : KangSyncUiState
  data class Failed(val message: String) : KangSyncUiState
}

fun PreferenceStore.kangSyncTargetJson(): Preference<String> = getString("kang_smb_sync_target_v1", "")
fun PreferenceStore.kangSyncAutoEnabled(): Preference<Boolean> = getBoolean("kang_smb_sync_auto_v1", true)
fun PreferenceStore.kangSyncLastAtMs(): Preference<Long> = getLong("kang_smb_sync_last_at_v1", 0L)
fun PreferenceStore.kangSyncSettingsEnabled(): Preference<Boolean> = getBoolean("kang_smb_sync_settings_v2", true)
fun PreferenceStore.kangSyncHighlightsEnabled(): Preference<Boolean> = getBoolean("kang_smb_sync_highlights_v2", true)
fun PreferenceStore.kangSyncFlightsEnabled(): Preference<Boolean> = getBoolean("kang_smb_sync_flights_v2", true)
fun PreferenceStore.kangSyncSettingsModifiedAtMs(): Preference<Long> = getLong("kang_smb_sync_settings_mod_at_v2", 0L)

/**
 * Strict allowlist + hard denylist governing which PreferenceStore keys may be exported/imported
 * in [KangSyncSettingsSnapshot]. Never permits credentials, biometric locks, local paths, or IPs.
 */
internal object KangSyncSettingsPolicy {
  private val DENIED_EXACT = setOf(
    "kang_biometric_lock",
    "kang_flight_active_draft_v1",
    "kang_flight_reminder_quota_v1",
    "kang_flight_clock_dock",
    "kang_shorts_favorite_videos",
    "kang_hidden_media_v1",
    "kang_hidden_folders_v1",
    "kang_manga_progress_v1",
    "kang_pinned_smb_folders_v1",
    "kang_video_quick_memory_v1",
    "kang_video_quick_memory_meta_v2",
    "kang_video_highlights_v3",
    "kang_update_last_check_ms",
    "kang_update_ignored_version",
    "onboarding_completed",
    "custom_profile_name",
    "custom_profile_image_path",
    "mpv.conf",
    "input.conf",
    "mpv_conf_storage_location_uri",
    "selected_lua_scripts",
    "enable_lua_scripts",
  )

  private val DENIED_SUBSTRINGS = listOf(
    "password",
    "passwd",
    "secret",
    "token",
    "api_key",
    "apikey",
    "cookie",
    "credential",
    "auth",
    "biometric",
    "kang_smb_sync_",
    "kang_shorts_roots_",
    "_uri",
    "_path",
    "_folder",
    "picker",
    "storage_location",
    "tutorial",
    "onboarding",
    "last_check",
    "ytdl_",
  )

  private val ALLOWED_EXACT = setOf(
    // Appearance & Apple Liquid Glass
    "dark_mode",
    "kang_glass_mode",
    "app_theme",
    "app_language",
    "material_you",
    "amoled_mode",
    "match_player_controls_to_theme",
    "use_system_font",
    "unlimited_name_lines",
    "hide_player_buttons_background",
    "show_next_previous_buttons",
    "enable_glass_player_controls",
    "enable_glass_seekbar_background",
    "enable_bounce_animation",
    "show_hidden_files",
    "show_unplayed_old_video_label",
    "unplayed_old_video_days",
    "show_network_thumbnails",
    "seekbar_style",
    "player_always_dark_mode",
    "thumbnail_strategy",
    "thumbnail_position_percent",
    "top_right_controls",
    "bottom_right_controls",
    "bottom_left_controls",
    "portrait_bottom_controls",
    "more_sheet_controls",
    // Kang privacy & safety (non-biometric) & filters & updater
    "kang_privacy_enabled",
    "kang_keep_history",
    "kang_volume_down_boss_key",
    "kang_filter_video_covers_v1",
    "kang_update_auto_check",
    "kang_update_mirror_id",
    "kang_update_custom_mirror",
    // Player & playback preferences
    "default_speed",
    "speed_presets",
    "speed_cycle_presets",
    "video_aspect",
    "default_aspect",
    "save_position",
    "auto_play",
    "loop_videos",
    "invert_duration",
    "speed_adjusted_remaining",
    "white_seekbar",
    "player_time_to_disappear",
    "player_gradient_opacity",
    "bottom_controls_below_seekbar",
    "playback_controls_position",
    "reduce_motion",
    "swap_volume_and_brightness",
    "show_system_status_bar",
    "show_system_navigation_bar",
    "show_double_tap_ovals",
    "show_circular_double_tap_seek",
    "show_seek_time",
    "show_speed_indicator_overlay",
    "remember_brightness",
    "keep_screen_on",
    "precise_seeking",
    "fast_seeking",
    // Gestures
    "brightness_gesture",
    "volume_gesture",
    "pinch_to_zoom",
    "pan_and_zoom",
    "multiple_speed_gesture",
    "enable_release_to_cancel",
    "prevent_seekbar_tap",
    "use_relative_seeking",
    "reverse_double_tap",
    "instant_controls_toggle",
    "show_dynamic_speed_overlay",
    // Audio & Decoder
    "audio_preferred_languages",
    "audio_delay_default",
    "audio_pitch_correction",
    "volume_boost",
    "audio_channels",
    "audio_normalize",
    "hardware_decoding",
    "gpu_next",
    "debanding",
    "video_sync",
    "interpolation",
    "try_hw_decoding",
    // Library / Browser display
    "media_layout_mode",
    "folder_grid_columns",
    "video_grid_columns",
    "sort_by",
    "sort_order",
    "enable_recently_played",
    // Safe subtitle visual styling (NO API keys or paths)
    "sub_preferred_languages",
    "sub_disable_by_default",
    "sub_font_size",
    "sub_scale",
    "sub_border_size",
    "sub_bold",
    "sub_italic",
    "sub_border_style",
    "sub_shadow_offset",
    "sub_justify",
    "sub_pos",
    "sub_override_ass",
    "sub_scale_by_window",
    "sub_force_ltr",
    "sub_encoding",
  )

  private val ALLOWED_PREFIXES = listOf(
    "show_seekbar_",
    "double_tap_",
    "horizontal_swipe_",
    "long_press_",
    "use_single_tap_",
    "show_file_",
    "show_video_",
    "sub_color_",
    "sub_default_",
    "secondary_sub_",
    "playlist_",
    "repeat_mode",
    "shuffle_",
  )

  fun isPortableSettingKey(key: String): Boolean {
    if (key.isBlank()) return false
    val lower = key.lowercase()
    if (key in DENIED_EXACT || lower in DENIED_EXACT) return false
    if (DENIED_SUBSTRINGS.any { lower.contains(it) }) return false
    if (key in ALLOWED_EXACT) return true
    return ALLOWED_PREFIXES.any { lower.startsWith(it) }
  }

  fun capturePortablePreferences(prefs: PreferenceStore): Map<String, KangSyncPrefValue> {
    val result = linkedMapOf<String, KangSyncPrefValue>()
    val all = prefs.getAll()
    for ((key, rawVal) in all.entries.sortedBy { it.key }) {
      if (!isPortableSettingKey(key) || rawVal == null) continue
      val encoded = when (rawVal) {
        is Boolean -> KangSyncPrefValue("B", rawVal.toString())
        is Int -> KangSyncPrefValue("I", rawVal.toString())
        is Long -> KangSyncPrefValue("L", rawVal.toString())
        is Float -> if (rawVal.isFinite()) KangSyncPrefValue("F", rawVal.toString()) else null
        is String -> KangSyncPrefValue("S", rawVal)
        is Set<*> -> KangSyncPrefValue("SS", setValues = rawVal.filterIsInstance<String>().sorted())
        else -> null
      }
      if (encoded != null) {
        result[key] = encoded
      }
    }
    return result
  }

  fun applyPortablePreferences(prefs: PreferenceStore, map: Map<String, KangSyncPrefValue>): Int {
    var applied = 0
    for ((key, entry) in map) {
      if (!isPortableSettingKey(key)) continue
      when (entry.type) {
        "B" -> entry.value.toBooleanStrictOrNull()?.let { v ->
          val p = prefs.getBoolean(key, !v)
          if (p.get() != v) p.set(v)
          applied++
        }
        "I" -> entry.value.toIntOrNull()?.let { v ->
          val p = prefs.getInt(key, v - 1)
          if (p.get() != v) p.set(v)
          applied++
        }
        "L" -> entry.value.toLongOrNull()?.let { v ->
          val p = prefs.getLong(key, v - 1L)
          if (p.get() != v) p.set(v)
          applied++
        }
        "F" -> entry.value.toFloatOrNull()?.takeIf { it.isFinite() }?.let { v ->
          val p = prefs.getFloat(key, v - 1f)
          if (p.get() != v) p.set(v)
          applied++
        }
        "S" -> {
          val p = prefs.getString(key, "")
          if (p.get() != entry.value) p.set(entry.value)
          applied++
        }
        "SS" -> {
          val set = entry.setValues.toSet()
          val p = prefs.getStringSet(key, emptySet())
          if (p.get() != set) p.set(set)
          applied++
        }
      }
    }
    return applied
  }
}

object KangSyncTargetStore {
  fun decode(raw: String): KangSyncTarget? {
    if (raw.isBlank()) return null
    return runCatching { syncJson.decodeFromString(KangSyncTarget.serializer(), raw) }.getOrNull()
  }

  fun encode(target: KangSyncTarget?): String =
    if (target == null) "" else syncJson.encodeToString(KangSyncTarget.serializer(), target)

  fun get(prefs: PreferenceStore): KangSyncTarget? = decode(prefs.kangSyncTargetJson().get())

  fun set(prefs: PreferenceStore, target: KangSyncTarget?) {
    prefs.kangSyncTargetJson().set(encode(target))
  }
}

internal object KangSyncCodec {
  fun shareKeyOf(connection: NetworkConnection): String =
    "${connection.host.trim().lowercase()}:${connection.port}/${connection.smbShareName.lowercase()}"

  fun encode(payload: KangSyncPayload): String =
    syncJson.encodeToString(KangSyncPayload.serializer(), payload)

  fun decode(raw: String): KangSyncPayload =
    syncJson.decodeFromString(KangSyncPayload.serializer(), raw)

  /**
   * Resolves a synced entry to a local SMB connection on this device:
   * 1) exact host:port/share match,
   * 2) matching shareName (preferring the sync target's server when multiple match),
   * 3) single configured SMB server fallback.
   */
  fun resolveConnection(
    shareKey: String,
    shareName: String,
    smbConnections: List<NetworkConnection>,
    preferredServerId: Long? = null,
  ): NetworkConnection? {
    if (smbConnections.isEmpty()) return null
    val exact = smbConnections.firstOrNull { shareKeyOf(it).equals(shareKey, ignoreCase = true) }
    if (exact != null) return exact

    if (shareName.isNotBlank()) {
      val byShare = smbConnections.filter { it.smbShareName.equals(shareName, ignoreCase = true) }
      if (byShare.size == 1) return byShare.first()
      if (byShare.size > 1 && preferredServerId != null) {
        byShare.firstOrNull { it.id == preferredServerId }?.let { return it }
      }
    }

    return if (smbConnections.size == 1) smbConnections.first() else null
  }

  fun mergePayloads(
    local: KangSyncPayload,
    remote: KangSyncPayload,
    nowMs: Long = System.currentTimeMillis(),
    deviceLabel: String = local.deviceLabel,
  ): KangSyncPayload {
    val mergedFiles = linkedMapOf<String, KangSyncFileEntry>()
    remote.favoriteFiles.forEach { mergedFiles[it.identityKey] = it }
    local.favoriteFiles.forEach { mergedFiles[it.identityKey] = it }

    val mergedDirs = linkedMapOf<String, KangSyncFileEntry>()
    remote.favoriteDirectories.forEach { mergedDirs[it.identityKey] = it }
    local.favoriteDirectories.forEach { mergedDirs[it.identityKey] = it }

    val mergedPins = linkedMapOf<String, KangSyncPinnedFolder>()
    remote.pinnedFolders.forEach { mergedPins[it.identityKey] = it }
    local.pinnedFolders.forEach { entry ->
      val prev = mergedPins[entry.identityKey]
      if (prev == null || entry.pinnedAtMs >= prev.pinnedAtMs) {
        mergedPins[entry.identityKey] = entry
      }
    }

    val mergedManga = linkedMapOf<String, KangSyncMangaProgress>()
    remote.mangaProgress.forEach { mergedManga[it.identityKey] = it }
    local.mangaProgress.forEach { entry ->
      val prev = mergedManga[entry.identityKey]
      if (prev == null || entry.updatedAtMs >= prev.updatedAtMs) {
        mergedManga[entry.identityKey] = entry
      }
    }

    val mergedHiddenMedia = linkedMapOf<String, KangSyncFileEntry>()
    remote.hiddenMedia.forEach { mergedHiddenMedia[it.identityKey] = it }
    local.hiddenMedia.forEach { mergedHiddenMedia[it.identityKey] = it }

    val mergedHiddenFolders = linkedMapOf<String, KangSyncFileEntry>()
    remote.hiddenFolders.forEach { mergedHiddenFolders[it.identityKey] = it }
    local.hiddenFolders.forEach { mergedHiddenFolders[it.identityKey] = it }

    // Video highlights: union per video with 2s deduplication, capped at MAX_HIGHLIGHTS_PER_VIDEO
    val mergedHighlights = linkedMapOf<String, KangSyncVideoHighlights>()
    remote.videoHighlights.forEach { mergedHighlights[it.identityKey] = it }
    local.videoHighlights.forEach { localItem ->
      val prev = mergedHighlights[localItem.identityKey]
      if (prev == null) {
        mergedHighlights[localItem.identityKey] = localItem.copy(
          timestampsSec = deduplicateHighlightSeconds(localItem.timestampsSec),
        )
      } else {
        mergedHighlights[localItem.identityKey] = localItem.copy(
          timestampsSec = deduplicateHighlightSeconds(prev.timestampsSec + localItem.timestampsSec),
          durationSec = maxOf(prev.durationSec, localItem.durationSec),
        )
      }
    }

    // Flight records: deduplicate by record id, preserving whichever has richer video entries
    val mergedFlights = linkedMapOf<String, KangSyncFlightRecord>()
    remote.flightRecords.forEach { mergedFlights[it.id] = it }
    local.flightRecords.forEach { localRec ->
      val prev = mergedFlights[localRec.id]
      if (prev == null || localRec.videos.size >= prev.videos.size) {
        mergedFlights[localRec.id] = localRec
      }
    }

    // Safe settings snapshot: merge portable shortsRoots union + newest preference values (LWW)
    val mergedSettings = mergeSettingsSnapshots(local.settingsSnapshot, remote.settingsSnapshot, nowMs)

    return KangSyncPayload(
      schemaVersion = KANG_SYNC_SCHEMA_VERSION,
      updatedAtMs = nowMs,
      deviceLabel = deviceLabel,
      favoriteFiles = mergedFiles.values.sortedBy { it.path.lowercase() },
      favoriteDirectories = mergedDirs.values.sortedBy { it.path.lowercase() },
      pinnedFolders = mergedPins.values.sortedByDescending { it.pinnedAtMs },
      mangaProgress = mergedManga.values.sortedByDescending { it.updatedAtMs },
      hiddenMedia = mergedHiddenMedia.values.sortedBy { it.path.lowercase() },
      hiddenFolders = mergedHiddenFolders.values.sortedBy { it.path.lowercase() },
      videoHighlights = mergedHighlights.values.sortedBy { it.path.lowercase() },
      flightRecords = mergedFlights.values.sortedByDescending { it.finishedAt },
      settingsSnapshot = mergedSettings,
    )
  }

  internal fun deduplicateHighlightSeconds(raw: List<Double>): List<Double> {
    val clean = raw.filter { it.isFinite() && it >= 0.0 }.sorted()
    val out = ArrayList<Double>(clean.size)
    for (sec in clean) {
      if (out.none { abs(it - sec) < 2.0 }) {
        out.add(sec)
        if (out.size >= KangVideoQuickMemoryStore.MAX_HIGHLIGHTS_PER_VIDEO) break
      }
    }
    return out
  }

  private fun mergeSettingsSnapshots(
    local: KangSyncSettingsSnapshot?,
    remote: KangSyncSettingsSnapshot?,
    nowMs: Long,
  ): KangSyncSettingsSnapshot? {
    if (local == null) return remote
    if (remote == null) return local
    val mergedRoots = linkedMapOf<String, KangSyncFileEntry>()
    remote.shortsRoots.forEach { mergedRoots[it.identityKey] = it }
    local.shortsRoots.forEach { mergedRoots[it.identityKey] = it }
    // Prefer the newer snapshot's preference values while filling in any missing keys from the older one
    val mergedPrefs = linkedMapOf<String, KangSyncPrefValue>()
    if (remote.updatedAtMs > local.updatedAtMs) {
      mergedPrefs.putAll(local.preferences)
      mergedPrefs.putAll(remote.preferences)
    } else {
      mergedPrefs.putAll(remote.preferences)
      mergedPrefs.putAll(local.preferences)
    }
    return KangSyncSettingsSnapshot(
      updatedAtMs = maxOf(local.updatedAtMs, remote.updatedAtMs, nowMs),
      preferences = mergedPrefs.filterKeys { KangSyncSettingsPolicy.isPortableSettingKey(it) },
      shortsRoots = mergedRoots.values.sortedBy { it.path.lowercase() },
    )
  }
}

object KangSmbSyncEngine {
  private val syncMutex = Mutex()
  private val _state = MutableStateFlow<KangSyncUiState>(KangSyncUiState.Idle)
  val state: StateFlow<KangSyncUiState> = _state.asStateFlow()

  @Volatile
  internal var isApplyingRemote: Boolean = false
    private set

  @Volatile
  internal var hasCompletedInitialPull: Boolean = false
    private set

  fun resetInitialPull() {
    hasCompletedInitialPull = false
  }

  suspend fun sync(
    mode: KangSyncMode,
    prefs: PreferenceStore,
    database: MpvExDatabase,
    repository: NetworkRepository,
    silent: Boolean = false,
  ): Result<KangSyncSummary> = syncMutex.withLock {
    val target = KangSyncTargetStore.get(prefs)
      ?: return@withLock Result.failure(IllegalStateException("尚未选择 SMB 同步目录"))

    if (!silent) {
      _state.value = KangSyncUiState.Syncing(mode)
    }

    return@withLock withContext(Dispatchers.IO) {
      try {
        val allConnections = repository.getAllConnections().first()
        val smbConnections = allConnections.filter { it.protocol == NetworkProtocol.SMB }
        val syncServer = smbConnections.firstOrNull { it.id == target.serverId }
          ?: error("同步目录所属的 SMB 服务器已不存在，请重新选择目录")

        val filePath = target.syncFilePath()
        val localPayload = buildLocalPayload(prefs, database, smbConnections)

        val summary = when (mode) {
          KangSyncMode.MERGE -> {
            val remote = readRemotePayloadIfPresent(repository, syncServer, filePath)
            val finalPayload = if (remote != null) {
              KangSyncCodec.mergePayloads(localPayload, remote)
            } else {
              localPayload.copy(updatedAtMs = System.currentTimeMillis())
            }
            if (remote != null) {
              applyPayloadToLocal(
                payload = finalPayload,
                overwrite = false,
                prefs = prefs,
                database = database,
                smbConnections = smbConnections,
                preferredServerId = syncServer.id,
              )
            }
            writeRemotePayload(repository, syncServer, filePath, finalPayload)
            hasCompletedInitialPull = true
            summaryOf(finalPayload, remoteCreated = remote == null)
          }

          KangSyncMode.PUSH_OVERWRITE -> {
            val now = System.currentTimeMillis()
            val payload = localPayload.copy(
              updatedAtMs = now,
              settingsSnapshot = localPayload.settingsSnapshot?.copy(updatedAtMs = now),
            )
            prefs.kangSyncSettingsModifiedAtMs().set(now)
            writeRemotePayload(repository, syncServer, filePath, payload)
            hasCompletedInitialPull = true
            summaryOf(payload, remoteCreated = false)
          }

          KangSyncMode.PULL_OVERWRITE -> {
            val remote = readRemotePayloadIfPresent(repository, syncServer, filePath)
              ?: error("选定目录中尚未找到 $KANG_SYNC_FILE_NAME，可先点击「合并同步」创建")
            applyPayloadToLocal(
              payload = remote,
              overwrite = true,
              prefs = prefs,
              database = database,
              smbConnections = smbConnections,
              preferredServerId = syncServer.id,
            )
            hasCompletedInitialPull = true
            summaryOf(remote, remoteCreated = false)
          }
        }

        prefs.kangSyncLastAtMs().set(summary.syncedAtMs)
        _state.value = KangSyncUiState.Success(mode, summary)
        Result.success(summary)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (e: Exception) {
        val msg = formatSyncError(e)
        if (!silent) {
          _state.value = KangSyncUiState.Failed(msg)
        }
        Result.failure(IllegalStateException(msg, e))
      }
    }
  }

  private fun summaryOf(payload: KangSyncPayload, remoteCreated: Boolean): KangSyncSummary =
    KangSyncSummary(
      favoriteFiles = payload.favoriteFiles.size,
      favoriteDirectories = payload.favoriteDirectories.size,
      pinnedFolders = payload.pinnedFolders.size,
      mangaProgress = payload.mangaProgress.size,
      videoHighlights = payload.videoHighlights.sumOf { it.timestampsSec.size },
      flightRecords = payload.flightRecords.size,
      syncedSettingsCount = payload.settingsSnapshot?.preferences?.size ?: 0,
      remoteCreated = remoteCreated,
      syncedAtMs = System.currentTimeMillis(),
    )

  private suspend fun buildLocalPayload(
    prefs: PreferenceStore,
    database: MpvExDatabase,
    smbConnections: List<NetworkConnection>,
  ): KangSyncPayload {
    val connById = smbConnections.associateBy { it.id }
    val favFiles = prefs.shortsFavorites().get().mapNotNull { rawUri ->
      val ref = SmbMediaReference.fromUri(Uri.parse(rawUri)) ?: return@mapNotNull null
      val conn = connById[ref.connectionId] ?: return@mapNotNull null
      val norm = normalizeRemotePath(ref.path)
      KangSyncFileEntry(
        shareKey = KangSyncCodec.shareKeyOf(conn),
        shareName = conn.smbShareName,
        path = norm,
        fileName = norm.substringAfterLast('/'),
      )
    }.distinctBy { it.identityKey }.sortedBy { it.path.lowercase() }

    val favDirs = buildList {
      for (conn in smbConnections) {
        val dirs = database.catalogDao().byServer(conn.id).filter { it.favorite }
        for (dir in dirs) {
          val norm = normalizeRemotePath(dir.path)
          add(
            KangSyncFileEntry(
              shareKey = KangSyncCodec.shareKeyOf(conn),
              shareName = conn.smbShareName,
              path = norm,
              fileName = dir.displayName.ifBlank { norm.substringAfterLast('/') },
            ),
          )
        }
      }
    }.distinctBy { it.identityKey }.sortedBy { it.path.lowercase() }

    val pinned = KangPinnedFoldersStore.decode(prefs.kangPinnedFoldersJson().get()).mapNotNull { pin ->
      val conn = connById[pin.serverId] ?: return@mapNotNull null
      val norm = normalizeRemotePath(pin.path)
      KangSyncPinnedFolder(
        shareKey = KangSyncCodec.shareKeyOf(conn),
        shareName = conn.smbShareName,
        path = norm,
        displayName = pin.displayName,
        pinnedAtMs = pin.pinnedAtMs,
      )
    }.distinctBy { it.identityKey }

    val mangaMap = KangMangaProgressStore.decode(prefs.kangMangaProgressJson().get())
    val mangaList = mangaMap.entries.mapNotNull { (key, entry) ->
      val serverId = key.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
      val rawPath = key.substringAfter(':', "")
      val conn = connById[serverId] ?: return@mapNotNull null
      KangSyncMangaProgress(
        shareKey = KangSyncCodec.shareKeyOf(conn),
        shareName = conn.smbShareName,
        path = normalizeRemotePath(rawPath),
        pageIndex = entry.pageIndex,
        totalPages = entry.totalPages,
        updatedAtMs = entry.updatedAtMs,
      )
    }.distinctBy { it.identityKey }

    val device = listOfNotNull(Build.MANUFACTURER, Build.MODEL)
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()
      .joinToString(" ")

    val hiddenMediaList = prefs.kangHiddenMedia().get().mapNotNull { rawUri ->
      val ref = SmbMediaReference.fromUri(Uri.parse(rawUri)) ?: return@mapNotNull null
      val conn = connById[ref.connectionId] ?: return@mapNotNull null
      val norm = normalizeRemotePath(ref.path)
      KangSyncFileEntry(
        shareKey = KangSyncCodec.shareKeyOf(conn),
        shareName = conn.smbShareName,
        path = norm,
        fileName = norm.substringAfterLast('/'),
      )
    }.distinctBy { it.identityKey }.sortedBy { it.path.lowercase() }

    val hiddenFolderList = prefs.kangHiddenFolders().get().mapNotNull { rawKey ->
      val (serverId, folderPath) = KangHiddenMediaStore.parseFolderKey(rawKey) ?: return@mapNotNull null
      val conn = connById[serverId] ?: return@mapNotNull null
      val norm = normalizeRemotePath(folderPath)
      KangSyncFileEntry(
        shareKey = KangSyncCodec.shareKeyOf(conn),
        shareName = conn.smbShareName,
        path = norm,
        fileName = norm.substringAfterLast('/').ifBlank { conn.name },
      )
    }.distinctBy { it.identityKey }.sortedBy { it.path.lowercase() }

    val syncHighlights = prefs.kangSyncHighlightsEnabled().get()
    val syncFlights = prefs.kangSyncFlightsEnabled().get()
    val syncSettings = prefs.kangSyncSettingsEnabled().get()

    val videoHighlightList = if (syncHighlights) {
      KangVideoQuickMemoryStore.getAllHighlights(prefs).entries.mapNotNull { (rawKey, entries) ->
        val ref = SmbMediaReference.fromUri(Uri.parse(rawKey)) ?: return@mapNotNull null
        val conn = connById[ref.connectionId] ?: return@mapNotNull null
        val norm = normalizeRemotePath(ref.path)
        val seconds = KangSyncCodec.deduplicateHighlightSeconds(entries.map { it.seconds })
        if (seconds.isEmpty()) return@mapNotNull null
        KangSyncVideoHighlights(
          shareKey = KangSyncCodec.shareKeyOf(conn),
          shareName = conn.smbShareName,
          path = norm,
          timestampsSec = seconds,
          durationSec = entries.maxOfOrNull { it.durationSeconds } ?: 0.0,
        )
      }.distinctBy { it.identityKey }.sortedBy { it.path.lowercase() }
    } else {
      emptyList()
    }

    val flightRecordList = if (syncFlights) {
      database.flightRecordDao().getAllDetails().map { details ->
        val syncedVideos = details.videos.sortedBy { it.visitOrder }.map { vid ->
          val ref = SmbMediaReference.fromUri(Uri.parse(vid.mediaUri))
          val conn = ref?.connectionId?.let { connById[it] }
          if (ref != null && conn != null) {
            KangSyncFlightVideo(
              shareKey = KangSyncCodec.shareKeyOf(conn),
              shareName = conn.smbShareName,
              path = normalizeRemotePath(ref.path),
              rawUri = "",
              name = vid.name,
              watchedMs = vid.watchedMs,
              visitOrder = vid.visitOrder,
              lastPositionMs = vid.lastPositionMs,
            )
          } else {
            KangSyncFlightVideo(
              rawUri = vid.mediaUri,
              name = vid.name,
              watchedMs = vid.watchedMs,
              visitOrder = vid.visitOrder,
              lastPositionMs = vid.lastPositionMs,
            )
          }
        }
        KangSyncFlightRecord(
          id = details.record.id,
          startedAt = details.record.startedAt,
          finishedAt = details.record.finishedAt,
          elapsedMs = details.record.elapsedMs,
          videos = syncedVideos,
        )
      }
    } else {
      emptyList()
    }

    val settingsSnapshot = if (syncSettings) {
      val portableRoots = buildList {
        for (conn in smbConnections) {
          val roots = prefs.shortsRoots(conn.id).get()
          for (rootPath in roots) {
            val norm = normalizeRemotePath(rootPath)
            add(
              KangSyncFileEntry(
                shareKey = KangSyncCodec.shareKeyOf(conn),
                shareName = conn.smbShareName,
                path = norm,
                fileName = norm.substringAfterLast('/').ifBlank { conn.name },
              ),
            )
          }
        }
      }.distinctBy { it.identityKey }.sortedBy { it.path.lowercase() }
      KangSyncSettingsSnapshot(
        updatedAtMs = prefs.kangSyncSettingsModifiedAtMs().get(),
        preferences = KangSyncSettingsPolicy.capturePortablePreferences(prefs),
        shortsRoots = portableRoots,
      )
    } else {
      null
    }

    return KangSyncPayload(
      schemaVersion = KANG_SYNC_SCHEMA_VERSION,
      updatedAtMs = System.currentTimeMillis(),
      deviceLabel = device,
      favoriteFiles = favFiles,
      favoriteDirectories = favDirs,
      pinnedFolders = pinned,
      mangaProgress = mangaList,
      hiddenMedia = hiddenMediaList,
      hiddenFolders = hiddenFolderList,
      videoHighlights = videoHighlightList,
      flightRecords = flightRecordList,
      settingsSnapshot = settingsSnapshot,
    )
  }

  private suspend fun applyPayloadToLocal(
    payload: KangSyncPayload,
    overwrite: Boolean,
    prefs: PreferenceStore,
    database: MpvExDatabase,
    smbConnections: List<NetworkConnection>,
    preferredServerId: Long,
  ) {
    isApplyingRemote = true
    try {
      // 1. Favorite files (shortsFavorites)
      val mappedFavUris = linkedSetOf<String>()
      if (!overwrite) {
        mappedFavUris.addAll(prefs.shortsFavorites().get())
      }
      for (entry in payload.favoriteFiles) {
        val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
          ?: continue
        val uri = SmbMediaReference(conn.id, normalizeRemotePath(entry.path)).toUri().toString()
        mappedFavUris.add(uri)
      }
      val favPref = prefs.shortsFavorites()
      if (favPref.get() != mappedFavUris) {
        favPref.set(mappedFavUris)
      }

      // 2. Favorite catalog directories
      val desiredFavDirKeys = payload.favoriteDirectories.mapNotNull { entry ->
        val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
          ?: return@mapNotNull null
        conn.id to normalizeRemotePath(entry.path)
      }.toSet()
      for (conn in smbConnections) {
        val existingDirs = database.catalogDao().byServer(conn.id)
        for (dir in existingDirs) {
          val key = conn.id to normalizeRemotePath(dir.path)
          val shouldBeFav = key in desiredFavDirKeys
          if (shouldBeFav && !dir.favorite) {
            database.catalogDao().setFavorite(dir.id, true)
          } else if (overwrite && !shouldBeFav && dir.favorite) {
            database.catalogDao().setFavorite(dir.id, false)
          }
        }
      }

      // 3. Pinned SMB folders
      val pinMap = linkedMapOf<String, KangPinnedFolder>()
      if (!overwrite) {
        KangPinnedFoldersStore.decode(prefs.kangPinnedFoldersJson().get()).forEach { pinMap[it.key] = it }
      }
      for (entry in payload.pinnedFolders) {
        val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
          ?: continue
        val norm = normalizeRemotePath(entry.path)
        val localPin = KangPinnedFolder(
          serverId = conn.id,
          serverName = conn.name,
          path = norm,
          displayName = entry.displayName.ifBlank { norm.substringAfterLast('/').ifBlank { conn.name } },
          pinnedAtMs = entry.pinnedAtMs,
        )
        val existing = pinMap[localPin.key]
        if (existing == null || localPin.pinnedAtMs >= existing.pinnedAtMs) {
          pinMap[localPin.key] = localPin
        }
      }
      val encodedPins = KangPinnedFoldersStore.encode(pinMap.values.sortedByDescending { it.pinnedAtMs })
      if (prefs.kangPinnedFoldersJson().get() != encodedPins) {
        prefs.kangPinnedFoldersJson().set(encodedPins)
      }

      // 4. Manga reading progress
      val mangaMap = linkedMapOf<String, MangaProgressEntry>()
      if (!overwrite) {
        mangaMap.putAll(KangMangaProgressStore.decode(prefs.kangMangaProgressJson().get()))
      }
      for (entry in payload.mangaProgress) {
        val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
          ?: continue
        val key = KangMangaProgressStore.folderKey(conn.id, entry.path)
        val mapped = MangaProgressEntry(
          pageIndex = entry.pageIndex,
          totalPages = entry.totalPages,
          updatedAtMs = entry.updatedAtMs,
        )
        val existing = mangaMap[key]
        if (existing == null || mapped.updatedAtMs >= existing.updatedAtMs) {
          mangaMap[key] = mapped
        }
      }
      val encodedManga = KangMangaProgressStore.encode(mangaMap)
      if (prefs.kangMangaProgressJson().get() != encodedManga) {
        prefs.kangMangaProgressJson().set(encodedManga)
      }

      // 5. Hidden media ("不再出现")
      val mappedHiddenMedia = linkedSetOf<String>()
      if (!overwrite) {
        mappedHiddenMedia.addAll(prefs.kangHiddenMedia().get())
      }
      for (entry in payload.hiddenMedia) {
        val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
          ?: continue
        mappedHiddenMedia.add(KangHiddenMediaStore.canonicalMediaUri(conn.id, entry.path))
      }
      val hiddenMediaPref = prefs.kangHiddenMedia()
      if (hiddenMediaPref.get() != mappedHiddenMedia) {
        hiddenMediaPref.set(mappedHiddenMedia)
      }

      // 6. Hidden folders
      val mappedHiddenFolders = linkedSetOf<String>()
      if (!overwrite) {
        mappedHiddenFolders.addAll(prefs.kangHiddenFolders().get())
      }
      for (entry in payload.hiddenFolders) {
        val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
          ?: continue
        mappedHiddenFolders.add(KangHiddenMediaStore.folderKey(conn.id, entry.path))
      }
      val hiddenFoldersPref = prefs.kangHiddenFolders()
      if (hiddenFoldersPref.get() != mappedHiddenFolders) {
        hiddenFoldersPref.set(mappedHiddenFolders)
      }

      // 7. Multi-highlight video bookmarks
      if (prefs.kangSyncHighlightsEnabled().get()) {
        for (entry in payload.videoHighlights) {
          val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
            ?: continue
          val uri = SmbMediaReference(conn.id, normalizeRemotePath(entry.path)).toUri().toString()
          val incoming = entry.timestampsSec.map { sec ->
            KangQuickMemoryEntry(s = sec, d = entry.durationSec)
          }
          if (overwrite) {
            KangVideoQuickMemoryStore.setVideoHighlights(prefs, uri, incoming)
          } else {
            KangVideoQuickMemoryStore.mergeVideoHighlights(prefs, uri, incoming)
          }
        }
      }

      // 8. Flight records & watched media (deduped by record.id via IGNORE)
      if (prefs.kangSyncFlightsEnabled().get() && payload.flightRecords.isNotEmpty()) {
        database.withTransaction {
          val dao = database.flightRecordDao()
          if (overwrite) {
            dao.clear()
          }
          for (rec in payload.flightRecords) {
            dao.insertRecord(FlightRecord(rec.id, rec.startedAt, rec.finishedAt, rec.elapsedMs))
            val mappedVideos = rec.videos.mapNotNull { vid ->
              val resolvedUri = if (vid.shareName.isNotBlank() || vid.shareKey.isNotBlank()) {
                val conn = KangSyncCodec.resolveConnection(vid.shareKey, vid.shareName, smbConnections, preferredServerId)
                  ?: return@mapNotNull null
                SmbMediaReference(conn.id, normalizeRemotePath(vid.path)).toUri().toString()
              } else {
                vid.rawUri.takeIf { it.isNotBlank() } ?: return@mapNotNull null
              }
              FlightRecordVideo(
                recordId = rec.id,
                mediaUri = resolvedUri,
                name = vid.name,
                watchedMs = vid.watchedMs,
                visitOrder = vid.visitOrder,
                lastPositionMs = vid.lastPositionMs,
              )
            }
            if (mappedVideos.isNotEmpty()) {
              dao.insertVideos(mappedVideos)
            }
          }
        }
      }

      // 9. Portable safe settings & portable Shorts directories
      val snap = payload.settingsSnapshot
      if (prefs.kangSyncSettingsEnabled().get() && snap != null) {
        KangSyncSettingsPolicy.applyPortablePreferences(prefs, snap.preferences)
        if (snap.updatedAtMs > 0L) {
          prefs.kangSyncSettingsModifiedAtMs().set(snap.updatedAtMs)
        }
        if (snap.shortsRoots.isNotEmpty() || overwrite) {
          val rootsByConn = linkedMapOf<Long, MutableSet<String>>()
          if (!overwrite) {
            for (conn in smbConnections) {
              rootsByConn[conn.id] = prefs.shortsRoots(conn.id).get().toMutableSet()
            }
          } else {
            for (conn in smbConnections) {
              rootsByConn[conn.id] = linkedSetOf()
            }
          }
          for (entry in snap.shortsRoots) {
            val conn = KangSyncCodec.resolveConnection(entry.shareKey, entry.shareName, smbConnections, preferredServerId)
              ?: continue
            val norm = normalizeRemotePath(entry.path).ifBlank { "/" }
            rootsByConn.getOrPut(conn.id) { linkedSetOf() }.add(norm)
          }
          for ((connId, desired) in rootsByConn) {
            val rootPref = prefs.shortsRoots(connId)
            if (rootPref.get() != desired) {
              rootPref.set(desired)
            }
          }
        }
      }
    } finally {
      isApplyingRemote = false
    }
  }

  private suspend fun readRemotePayloadIfPresent(
    repository: NetworkRepository,
    server: NetworkConnection,
    filePath: String,
  ): KangSyncPayload? {
    val openResult = repository.openFile(server, filePath)
    if (openResult.isFailure) {
      val err = openResult.exceptionOrNull()
      if (isFileNotFoundError(err)) return null
      throw err ?: IllegalStateException("无法读取 $KANG_SYNC_FILE_NAME")
    }
    val bytes = openResult.getOrThrow().use { input ->
      val out = ByteArrayOutputStream(8 * 1024)
      val buf = ByteArray(16 * 1024)
      var total = 0
      while (true) {
        val read = input.read(buf)
        if (read <= 0) break
        total += read
        if (total > MAX_SYNC_FILE_BYTES) error("同步文件过大，无法解析")
        out.write(buf, 0, read)
      }
      out.toByteArray()
    }
    val rawText = bytes.toString(Charsets.UTF_8).trim()
    if (rawText.isEmpty()) return null
    return KangSyncCodec.decode(rawText)
  }

  private suspend fun writeRemotePayload(
    repository: NetworkRepository,
    server: NetworkConnection,
    filePath: String,
    payload: KangSyncPayload,
  ) {
    val bytes = (KangSyncCodec.encode(payload) + "\n").toByteArray(Charsets.UTF_8)
    repository.writeFile(server, filePath, bytes).getOrThrow()
  }

  private fun isFileNotFoundError(error: Throwable?): Boolean {
    val chain = generateSequence(error) { it.cause }.toList()
    val msg = chain.mapNotNull { it.message }.joinToString(" ").lowercase()
    return msg.contains("status_object_name_not_found") ||
      msg.contains("status_object_path_not_found") ||
      msg.contains("no such file")
  }

  private fun formatSyncError(error: Throwable): String {
    val chain = generateSequence(error) { it.cause }.toList()
    val msg = chain.mapNotNull { it.message }.joinToString(" ")
    val lower = msg.lowercase()
    return when {
      lower.contains("status_access_denied") -> "目录没有写入权限，请确认 SMB 账号对该文件夹有读写权限"
      lower.contains("status_media_write_protected") -> "该 SMB 共享为只读，无法写入同步文件"
      lower.contains("timeout") -> "连接 SMB 服务器超时，请确认设备在同一局域网"
      lower.contains("refused") || lower.contains("unreachable") -> "无法连接到 SMB 服务器，请检查网络或 NAS 状态"
      error.message?.isNotBlank() == true -> error.message!!
      else -> "同步失败，请检查网络与目录权限"
    }
  }
}
