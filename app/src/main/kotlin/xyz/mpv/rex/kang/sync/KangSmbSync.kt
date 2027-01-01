package xyz.mpv.rex.kang.sync

import android.net.Uri
import android.os.Build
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

const val KANG_SYNC_FILE_NAME = "kang-sync.json"
private const val KANG_SYNC_SCHEMA_VERSION = 1
private const val MAX_SYNC_FILE_BYTES = 4 * 1024 * 1024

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

/**
 * Portable cross-device configuration snapshot stored as `kang-sync.json` in a user-selected SMB folder.
 * Strictly excludes SMB passwords, usernames, and cached thumbnails.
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
            val payload = localPayload.copy(updatedAtMs = System.currentTimeMillis())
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
