package xyz.mpv.rex.domain.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.util.Log
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.utils.media.MediaInfoOps
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.domain.thumbnail.isMostlySolidThumbnail
import xyz.mpv.rex.domain.thumbnail.scaleToThumbnailMax
import xyz.mpv.rex.utils.storage.FileTypeUtils
import `is`.xyz.mpv.FastThumbnails
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.Collections
import kotlin.math.max

class ThumbnailRepository(
  private val context: Context,
  customMemoryCache: LruCache<String, Bitmap>? = null,
  private val networkRepository: xyz.mpv.rex.repository.NetworkRepository? = null,
) {
  private val appearancePreferences by lazy { 
    org.koin.java.KoinJavaComponent.get<xyz.mpv.rex.preferences.AppearancePreferences>(
      xyz.mpv.rex.preferences.AppearancePreferences::class.java
    ) 
  }
  private val diskCacheDimension = 1024
  private val diskJpegQuality = 100
  private val memoryCache: LruCache<String, Bitmap>
  private val networkDiskDir: File = File(context.filesDir, "thumbnails/network")
  private val localDiskDir: File  = File(context.filesDir, "thumbnails/local")
  private class ProxyRequest(
    val deferred: Deferred<Bitmap?>,
    var refCount: Int = 1,
  )
  private class NetworkFailureRecord(
    val timestamp: Long = System.currentTimeMillis(),
    val failureCount: Int = 1,
  )
  private val failureTtlMs = 8_000L

  // Pure-RAM sibling cover image cache per SMB folder (60s TTL, max 120 folders, zero disk writes).
  private data class CachedSiblingImages(
    val cachedAtMs: Long,
    val byStemLower: Map<String, String>,
  )
  private val siblingImageCache = ConcurrentHashMap<String, CachedSiblingImages>()
  private val siblingImageTtlMs = 60_000L
  private val siblingImageMaxFolders = 120

  private val ongoingOperations = ConcurrentHashMap<String, Deferred<Bitmap?>>()
  private val ongoingProxyOperations = ConcurrentHashMap<String, ProxyRequest>()
  internal var proxyExtractorForTesting: (suspend (tempVideo: Video, dimension: Int) -> Bitmap?)? = null

  private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val maxconcurrentfolders = 3

  /** How many thumbnails a folder open pre-generates beyond what the visible cards request. */
  private val FOLDER_PREFETCH_LIMIT = 24

  private data class FolderState(
    val signature: String,
    @Volatile var nextIndex: Int = 0,
  )

  private val folderStates = ConcurrentHashMap<String, FolderState>()
  private val folderJobs = ConcurrentHashMap<String, Job>()
  
  // Track local videos that failed with FastThumbnails and should use MediaStore
  private val useMediaStoreForVideo = ConcurrentHashMap<String, Boolean>()

  // Track network URLs where all extraction strategies have failed – bounded TTL retry
  private val networkThumbnailFailed = ConcurrentHashMap<String, NetworkFailureRecord>()
  private val networkMemoryKeys = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

  private fun diskDirFor(video: Video): File =
    if (isNetworkUrl(video.path)) networkDiskDir else localDiskDir

  private val _thumbnailReadyKeys =
    MutableSharedFlow<String>(
      extraBufferCapacity = 256,
    )
  val thumbnailReadyKeys: SharedFlow<String> = _thumbnailReadyKeys.asSharedFlow()

  private val _networkThumbnailFailuresCleared =
    MutableSharedFlow<Long?>(
      extraBufferCapacity = 64,
    )
  val networkThumbnailFailuresCleared: SharedFlow<Long?> =
    _networkThumbnailFailuresCleared.asSharedFlow()

  init {
    val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    val cacheSizeKb = maxMemoryKb / 6
    memoryCache = customMemoryCache ?:
      object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(
          key: String,
          value: Bitmap,
        ): Int = value.byteCount / 1024
      }
      runCatching {
        // Kang keeps thumbnails in memory only. Remove cache left by an older REX install.
        File(context.filesDir, "thumbnails").deleteRecursively()
      }
  }

  suspend fun getThumbnail(
    video: Video,
    widthPx: Int,
    heightPx: Int,
    forceFirstFrame: Boolean = false,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      if (video.path.startsWith("${SmbMediaReference.SCHEME}://")) {
        val reference = SmbMediaReference.fromUri(video.uri) ?: return@withContext null
        getThumbnailViaProxyFromMemory(reference.connectionId, reference.path, widthPx)?.let {
          return@withContext it
        }
        val repository = networkRepository ?: return@withContext null
        val connection = repository.getConnectionById(reference.connectionId)
          ?.takeIf { it.protocol == NetworkProtocol.SMB } ?: return@withContext null
        if (MediaKinds.isImage(reference.path)) {
          if (!appearancePreferences.showNetworkThumbnails.get()) return@withContext null
          return@withContext try {
            loadSmbImageBitmap(repository, connection, reference.path, widthPx.coerceAtLeast(256)).also { bitmap ->
              val imageKey = networkProxyThumbnailKey(reference.connectionId, reference.path, widthPx)
              synchronized(memoryCache) {
                memoryCache.put(imageKey, bitmap)
                networkMemoryKeys.add(imageKey)
              }
            }
          } catch (cancellation: CancellationException) {
            throw cancellation
          } catch (_: Exception) {
            null
          }
        }
        return@withContext getThumbnailViaProxy(
          path = reference.path,
          name = reference.path.substringAfterLast('/'),
          size = video.size.takeIf { it > 0 } ?: -1L,
          connection = connection,
          dimension = widthPx,
        )
      }
      val key = thumbnailKey(video, widthPx, heightPx, forceFirstFrame)

      if (isNetworkUrl(video.path) && !appearancePreferences.showNetworkThumbnails.get()) {
        return@withContext null
      }

      memoryCache.get(key)?.let { return@withContext it }

      ongoingOperations[key]?.let {
        return@withContext it.await()
      }

      val deferred =
        async {
          try {
            loadFromDisk(video, forceFirstFrame = forceFirstFrame)?.let { thumbnail ->
              if (isNetworkUrl(video.path)) networkMemoryKeys.add(key)
              memoryCache.put(key, thumbnail)
              _thumbnailReadyKeys.tryEmit(key)
              return@async thumbnail
            }

            if (isNetworkUrl(video.path) && !appearancePreferences.showNetworkThumbnails.get()) {
              return@async null
            }

            val videoKey = videoBaseKey(video)
            val isAudio = video.isAudio || xyz.mpv.rex.utils.storage.FileTypeUtils.isAudioFile(java.io.File(video.path))

            val thumbnail = if (forceFirstFrame) {
              // Direct First-Frame (0.0s) extraction for Shorts Player
              generateWithFastThumbnails(video, diskCacheDimension, targetOffsetsOverride = listOf(0.0))
                ?: generateWithMediaMetadataRetriever(video, diskCacheDimension, targetOffsetsOverride = listOf(0L))
            } else if (isNetworkUrl(video.path)) {
              
              // ---- Network path ------------------------------------------------
              // Android's native MediaStore cannot handle network URLs properly,
              // MediaMetadataRetriever -> FastThumbnails
              // Once both fail record it to avoid re-trying on every scroll.
              if (isNetworkThumbnailFailed(videoKey)) {
                android.util.Log.d("ThumbnailRepository", "Skipping network thumbnail (previously failed): ${video.displayName}")
                null
              } else {
                // Priority 1: MediaMetadataRetriever (10s, 15s with solid check)
                val retrieverResult = generateWithMediaMetadataRetriever(video, diskCacheDimension)
                if (retrieverResult != null) {
                  retrieverResult
                } else {
                  // Fallback: FastThumbnails (10s only, no solid check)
                  android.util.Log.w("ThumbnailRepository", "Retriever failed for network stream ${video.displayName}, trying FastThumbnails")
                  val fastResult = generateWithFastThumbnails(video, diskCacheDimension)
                  if (fastResult == null) {
                    android.util.Log.w("ThumbnailRepository", "All strategies failed for network stream ${video.displayName}")
                    markNetworkThumbnailFailed(videoKey)
                  }
                  fastResult
                }
              }
            } else if (isAudio) {
              // ---- Local-audio path ---------------------------------------------
              // Priority 1: Embedded album art (ID3 APIC / MP4 covr / FLAC picture)
              // Priority 2: Sibling or folder image (song.jpg, cover.jpg, folder.jpg, album.jpg)
              // Priority 3: Android MediaStore audio thumbnail / MediaMetadataRetriever fallback
              val embedded = generateFromEmbeddedPicture(video, diskCacheDimension)
              val sibling = embedded ?: loadFromSiblingImage(video, diskCacheDimension)
              val mediaStore = sibling ?: generateWithMediaStore(video, diskCacheDimension)
              mediaStore ?: generateAudioThumbnail(video, diskCacheDimension)
            } else {

              // ---- Local-file path ---------------------------------------------
              // Priority 0: sibling image (cover art next to video file).
              // Priority 1: embedded/attached picture (cover art). Catches MP4 covr,
              // MP3 APIC, and Matroska attachments — most notably files produced by
              // `yt-dlp --embed-thumbnail --merge-output-format mkv`. Skip frame-seeking
              // entirely when the container already carries a thumbnail.
              val sibling = loadFromSiblingImage(video, diskCacheDimension)
              val embedded = sibling ?: generateFromEmbeddedPicture(video, diskCacheDimension)
              if (embedded != null) {
                embedded
              } else {
              // For local videos, we can be more aggressive about trying to find a good thumbnail:
              // Short videos: (<2 min) get priority for MediaStore
              // Longer videos: FastThumbnails -> MediaMetadataRetriever -> MediaStore
              val isShortVideo = video.duration in 1L..120_000L

              // If it's a short video, or we already know heavy extractors fail on this file, go straight to MediaStore
              if (useMediaStoreForVideo.containsKey(videoKey) || isShortVideo) {
                val storeResult = generateWithMediaStore(video, diskCacheDimension)
                
                if (storeResult != null) {
                  storeResult
                } else if (isShortVideo) {
                  // If MediaStore inexplicably fails on a short video, run through the standard heavy fallback
                  android.util.Log.w("ThumbnailRepository", "MediaStore failed for short video ${video.displayName}, falling back to FastThumbnails")
                  val fastResult = generateWithFastThumbnails(video, diskCacheDimension)
                  if (fastResult != null) {
                    fastResult
                  } else {
                    generateWithMediaMetadataRetriever(video, diskCacheDimension)
                  }
                } else {
                  null
                }
              } else {
                // For videos > 120s: Priority 1 - FastThumbnails (10s, 20s, 30s)
                val fastResult = generateWithFastThumbnails(video, diskCacheDimension)
                if (fastResult != null) {
                  fastResult
                } else {
                  // Fallback 1: MediaMetadataRetriever (10s, 15s)
                  android.util.Log.w("ThumbnailRepository", "FastThumbnails failed for local ${video.displayName}, trying Retriever")
                  val retrieverResult = generateWithMediaMetadataRetriever(video, diskCacheDimension)
                  if (retrieverResult != null) {
                    retrieverResult
                  } else {
                    // Fallback 2: MediaStore & ThumbnailUtils
                    android.util.Log.w("ThumbnailRepository", "Retriever failed for local ${video.displayName}, falling back to MediaStore")
                    useMediaStoreForVideo[videoKey] = true
                    generateWithMediaStore(video, diskCacheDimension)
                  }
                }
              }
              }
            }

            if (thumbnail == null) {
              return@async null
            }
            if (isNetworkUrl(video.path)) networkMemoryKeys.add(key)
            memoryCache.put(key, thumbnail)
            _thumbnailReadyKeys.tryEmit(key)
            writeToDisk(video, thumbnail, forceFirstFrame = forceFirstFrame)

            thumbnail
          } finally {
            ongoingOperations.remove(key)
          }
        }

      ongoingOperations[key] = deferred
      return@withContext deferred.await()
    }

  suspend fun getCachedThumbnail(
    video: Video,
    widthPx: Int,
    heightPx: Int,
    forceFirstFrame: Boolean = false,
  ): Bitmap? =
    withContext(Dispatchers.IO) {
      if (video.path.startsWith("${SmbMediaReference.SCHEME}://")) {
        return@withContext getThumbnailFromMemory(video, widthPx, heightPx, forceFirstFrame)
      }
      if (isNetworkUrl(video.path) && !appearancePreferences.showNetworkThumbnails.get()) {
        return@withContext null
      }
      
      val key = thumbnailKey(video, widthPx, heightPx, forceFirstFrame)
      synchronized(memoryCache) { memoryCache.get(key) }?.let { return@withContext it }
      loadFromDisk(video, forceFirstFrame = forceFirstFrame)?.let { thumbnail ->
        synchronized(memoryCache) {
          if (isNetworkUrl(video.path)) networkMemoryKeys.add(key)
          memoryCache.put(key, thumbnail)
        }
        return@withContext thumbnail
      }
      null
    }

  fun getThumbnailFromMemory(
    video: Video,
    widthPx: Int,
    heightPx: Int,
    forceFirstFrame: Boolean = false,
  ): Bitmap? {
    if (video.path.startsWith("${SmbMediaReference.SCHEME}://")) {
      val reference = SmbMediaReference.fromUri(video.uri) ?: return null
      return getThumbnailViaProxyFromMemory(reference.connectionId, reference.path, widthPx)
    }
    if (isNetworkUrl(video.path) && !appearancePreferences.showNetworkThumbnails.get()) {
      return null
    }
    
    val key = thumbnailKey(video, widthPx, heightPx, forceFirstFrame)
    return synchronized(memoryCache) { memoryCache.get(key) }
  }

  /**
   * Constructs the deterministic cache key for proxy-stream thumbnails.
   *
   * @param connectionId The ID of the network connection.
   * @param path The remote file path or URI string.
   * @param dimension The requested pixel dimension.
   * @return Cache key in format "$connectionId|$path|networkProxy|$dimension".
   */
  fun networkProxyThumbnailKey(connectionId: Long, path: String, dimension: Int): String =
    Companion.networkProxyThumbnailKey(connectionId, path, dimension)

  fun networkProxyThumbnailKey(path: String, dimension: Int): String =
    Companion.networkProxyThumbnailKey(0L, path, dimension)

  fun networkProxyThumbnailDiskKey(connectionId: Long, path: String): String =
    Companion.networkProxyThumbnailDiskKey(connectionId, path)

  fun networkProxyThumbnailDiskKey(path: String): String =
    Companion.networkProxyThumbnailDiskKey(0L, path)

  /**
   * Performs an immediate, synchronous memory-cache lookup for a proxy-stream thumbnail.
   *
   * Used in Compose UI cards within [androidx.compose.runtime.remember] to instantly bind
   * cached bitmaps on frame 0 without placeholder flickering during scrolling.
   */
  fun getThumbnailViaProxyFromMemory(
    connectionId: Long,
    path: String,
    dimension: Int,
  ): Bitmap? {
    if (!appearancePreferences.showNetworkThumbnails.get()) return null
    val key = networkProxyThumbnailKey(connectionId, path, dimension)
    return synchronized(memoryCache) { memoryCache.get(key) }
  }

  fun getThumbnailViaProxyFromMemory(
    path: String,
    dimension: Int,
  ): Bitmap? = getThumbnailViaProxyFromMemory(0L, path, dimension)

  /**
   * Checks if proxy thumbnail generation previously failed for this path on this connection.
   * Employs bounded TTL expiration allowing transient network failures to be retried.
   */
  fun isNetworkThumbnailFailed(connectionId: Long, path: String): Boolean {
    val key = "$connectionId|$path"
    val record = networkThumbnailFailed[key] ?: return false
    if (System.currentTimeMillis() - record.timestamp > failureTtlMs) {
      networkThumbnailFailed.remove(key)
      return false
    }
    return true
  }

  fun isNetworkThumbnailFailed(path: String): Boolean {
    val record = networkThumbnailFailed[path] ?: networkThumbnailFailed["0|$path"] ?: return false
    if (System.currentTimeMillis() - record.timestamp > failureTtlMs) {
      networkThumbnailFailed.remove(path)
      networkThumbnailFailed.remove("0|$path")
      return false
    }
    return true
  }

  /**
   * Marks a remote path as failed for proxy thumbnail extraction.
   */
  fun markNetworkThumbnailFailed(connectionId: Long, path: String) {
    val key = "$connectionId|$path"
    val existing = networkThumbnailFailed[key]
    val count = (existing?.failureCount ?: 0) + 1
    networkThumbnailFailed[key] = NetworkFailureRecord(System.currentTimeMillis(), count)
  }

  fun markNetworkThumbnailFailed(path: String) {
    val existing = networkThumbnailFailed[path]
    val count = (existing?.failureCount ?: 0) + 1
    networkThumbnailFailed[path] = NetworkFailureRecord(System.currentTimeMillis(), count)
  }

  /**
   * Clears failure records for a specific connection or all connections on manual refresh.
   */
  fun clearNetworkThumbnailFailures(connectionId: Long? = null) {
    if (connectionId == null) {
      networkThumbnailFailed.clear()
    } else {
      val prefix = "$connectionId|"
      networkThumbnailFailed.keys.removeIf { it.startsWith(prefix) }
    }
    _networkThumbnailFailuresCleared.tryEmit(connectionId)
  }

  /**
   * Clears memory cache, disk cache, and failure tracking for a specific connection ID.
   */
  fun clearConnectionThumbnailCache(connectionId: Long) {
    clearNetworkThumbnailFailures(connectionId)
    val prefix = "$connectionId|"
    synchronized(memoryCache) {
      val snapshot = memoryCache.snapshot().keys.toList()
      for (key in snapshot) {
        if (key.startsWith(prefix)) {
          memoryCache.remove(key)
          networkMemoryKeys.remove(key)
        }
      }
    }
    runCatching {
      val connDir = File(networkDiskDir, connectionId.toString())
      if (connDir.exists()) connDir.deleteRecursively()
    }
  }

  fun clearLocalThumbnailCache() {
    folderJobs.values.forEach { it.cancel() }
    folderJobs.clear()
    folderStates.clear()
    useMediaStoreForVideo.clear()

    synchronized(memoryCache) {
      val snapshot = memoryCache.snapshot().keys.toList()
      for (key in snapshot) {
        if (key !in networkMemoryKeys) {
          memoryCache.remove(key)
        }
      }
    }

    runCatching {
      localDiskDir.listFiles()?.forEach { it.delete() }
    }
  }

  fun clearThumbnailCache() {
    folderJobs.values.forEach { it.cancel() }
    folderJobs.clear()
    folderStates.clear()
    ongoingOperations.clear()
    ongoingProxyOperations.clear()
    useMediaStoreForVideo.clear()
    networkThumbnailFailed.clear()
    networkMemoryKeys.clear()

    synchronized(memoryCache) {
      memoryCache.evictAll()
    }

    runCatching {
      if (networkDiskDir.exists()) networkDiskDir.listFiles()?.forEach { it.deleteRecursively() }
      if (localDiskDir.exists()) localDiskDir.listFiles()?.forEach { it.delete() }
    }
  }

  fun startFolderThumbnailGeneration(
    folderId: String,
    videos: List<Video>,
    widthPx: Int,
    heightPx: Int,
  ) {
    val filteredVideos = if (appearancePreferences.showNetworkThumbnails.get()) {
      videos
    } else {
      videos.filterNot { v -> isNetworkUrl(v.path) }
    }
    
    if (filteredVideos.isEmpty()) return
    
    folderJobs.entries.removeAll { !it.value.isActive }
    
    if (folderJobs.size >= maxconcurrentfolders && !folderJobs.containsKey(folderId)) {
      folderJobs.entries.firstOrNull()?.let { (oldestId, job) ->
        job.cancel()
        folderJobs.remove(oldestId)
        folderStates.remove(oldestId)
      }
    }
    
    val signature = folderSignature(filteredVideos, widthPx, heightPx)
    val state =
      folderStates.compute(folderId) { _, existing ->
        if (existing == null || existing.signature != signature) {
          FolderState(signature = signature, nextIndex = 0)
        } else {
          existing
        }
      }!!

    folderJobs.remove(folderId)?.cancel()
    folderJobs[folderId] =
      repositoryScope.launch {
        // Only pre-generate what is about to scroll into view. VideoCard already requests a
        // thumbnail for every visible item on its own, so walking the whole folder here just
        // duplicated that work: opening a 124-video folder used to fire hundreds of disk reads
        // and froze the list for ~40s. The remaining items are covered as they are composed.
        var i = state.nextIndex
        var generated = 0
        while (i < filteredVideos.size && generated < FOLDER_PREFETCH_LIMIT) {
          val video = filteredVideos[i]
          getThumbnail(video, widthPx, heightPx)
          i++
          generated++
          state.nextIndex = i
        }
      }
  }

  fun thumbnailKey(
    video: Video,
    width: Int,
    height: Int,
    forceFirstFrame: Boolean = false,
  ): String {
    val base = videoBaseKey(video)
    val suffix = if (forceFirstFrame) "|forceFirstFrame" else ""
    return "$base|$width|$height$suffix"
  }

  private fun videoBaseKey(video: Video): String {
    if (isNetworkUrl(video.path)) {
      val base = video.path.ifBlank { video.uri.toString() }
      return "$base|network"
    }
    
    val identity = video.path.ifBlank { video.uri.toString() }
    return "$identity|${video.size}|${video.dateModified}|${video.duration}"
  }

  private fun keyToFileName(key: String): String {
    val md = MessageDigest.getInstance("MD5")
    val digest = md.digest(key.toByteArray())
    val hex = digest.joinToString("") { b -> "%02x".format(b) }
    return "$hex.jpg"
  }

  private fun diskKey(video: Video, forceFirstFrame: Boolean = false): String {
    val baseKey = videoBaseKey(video)
    if (forceFirstFrame) {
      return "$baseKey|disk|d$diskCacheDimension|forceFirstFrame"
    }
    return if (isNetworkUrl(video.path)) {
      "$baseKey|disk|d$diskCacheDimension|pos10s"
    } else {
      val isAudio = video.isAudio || xyz.mpv.rex.utils.storage.FileTypeUtils.isAudioFile(java.io.File(video.path))
      if (isAudio) {
        "$baseKey|disk|d$diskCacheDimension|audioArt"
      } else {
        val strategy = appearancePreferences.thumbnailStrategy.get()
        if (strategy == xyz.mpv.rex.preferences.ThumbnailStrategy.FirstFrame) {
          "$baseKey|disk|d$diskCacheDimension|firstFrame"
        } else {
          val percent = appearancePreferences.thumbnailPositionPercent.get()
          "$baseKey|disk|d$diskCacheDimension|pos${percent}pct"
        }
      }
    }
  }

  private fun loadFromDisk(
    video: Video,
    targetDimension: Int = diskCacheDimension,
    forceFirstFrame: Boolean = false,
  ): Bitmap? {
    return null
  }

  private fun writeToDisk(
    video: Video,
    bitmap: Bitmap,
    forceFirstFrame: Boolean = false,
  ) {
    // Intentionally memory-only for Kang privacy. Do not persist frames or image previews.
  }
  
  private fun decodeFileSafely(filePath: String, targetDimension: Int): Bitmap? {
    return runCatching {
      val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(filePath, this)
        inSampleSize = calculateThumbnailSampleSize(outWidth, outHeight, targetDimension)
        inJustDecodeBounds = false
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }
      BitmapFactory.decodeFile(filePath, options)
    }.onFailure { e ->
      android.util.Log.e("ThumbnailRepository", "Safe decode FAILED for $filePath", e)
    }.getOrNull()
  }

  private suspend fun rotateIfNeeded(
    video: Video,
    bitmap: Bitmap
  ): Bitmap {
    val rotation = MediaInfoOps.getRotation(context, video.uri, video.displayName)
    if (rotation == 0) return bitmap
    val matrix = android.graphics.Matrix()
    matrix.postRotate(rotation.toFloat())
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
  }

  /**
   * Software Decoder. Highly CPU-intensive fallback for unsupported codecs.
   * - Network: Single attempt (10s), no solid-frame evasion (saves bandwidth).
   * - Local: Multi-pass (10s, 20s, 30s) with solid-frame evasion.
   */
  private suspend fun generateWithFastThumbnails(
    video: Video,
    dimension: Int,
    targetOffsetsOverride: List<Double>? = null,
    rejectSolidFrames: Boolean = false,
  ): Bitmap? {
    if (video.isAudio) return null
    
    // Additional extension-based safety check
    val extension = video.path.substringAfterLast(".", "").lowercase()
    val audioExtensions = setOf("mp3", "wav", "flac", "ogg", "m4a", "aac", "wma", "opus", "m4p", "amr")
    if (extension in audioExtensions || video.mimeType.startsWith("audio/", ignoreCase = true)) return null
    
    val isNetwork = isNetworkUrl(video.path)
    val durationSec = video.duration / 1000.0

    return try {
      if (targetOffsetsOverride != null) {
        for (offset in targetOffsetsOverride) {
          val targetPosition = if (durationSec > 0) minOf(offset, max(0.0, durationSec - 0.1)) else offset
          val bmp = FastThumbnails.generateAsync(
              video.path.ifBlank { video.uri.toString() },
              targetPosition,
              dimension,
              useHwDec = false
          ) ?: continue
          if (rejectSolidFrames && isMostlySolidThumbnail(bmp)) {
            bmp.recycle()
            continue
          }
          return rotateIfNeeded(video, bmp)
        }
        null
      } else if (isNetwork) {
        // Network: Try 10s mark only, with 0s fallback for short clips / unknown duration.
        val targetPosition = if (durationSec > 0) minOf(10.0, max(0.0, durationSec - 1.0)) else 10.0
        val rawBmp = FastThumbnails.generateAsync(
            video.path.ifBlank { video.uri.toString() },
            targetPosition,
            dimension,
            useHwDec = false
        ) ?: if (targetPosition > 0.0) {
            FastThumbnails.generateAsync(
                video.path.ifBlank { video.uri.toString() },
                0.0,
                dimension,
                useHwDec = false
            )
        } else {
            null
        }
        val bmp = rawBmp ?: return null
        return rotateIfNeeded(video, bmp)
      } else {
        // Local: Check 10s, 20s, 30s. Skip solid frames.
        val attemptOffsets = listOf(10.0, 20.0, 30.0)
        var lastSolidBitmap: Bitmap? = null

        for (offset in attemptOffsets) {
          val targetPosition = if (durationSec > 0) minOf(offset, max(0.0, durationSec - 1.0)) else offset

          val bmp = FastThumbnails.generateAsync(
              video.path.ifBlank { video.uri.toString() },
              targetPosition,
              dimension,
              useHwDec = false
          ) ?: continue

          if (isMostlySolidThumbnail(bmp)) {
            lastSolidBitmap?.recycle()
            lastSolidBitmap = bmp
            continue
          }
          
          lastSolidBitmap?.recycle()
          return rotateIfNeeded(video, bmp)
        }
        
        if (lastSolidBitmap != null) {
          return rotateIfNeeded(video, lastSolidBitmap)
        }

        return null
      }
    } catch (e: Throwable) {
      return null
    }
  }

  /**
   * Checks for a sibling image file in the same directory with the same base name.
   * Typically produced by downloaders like yt-dlp that save separate cover images.
   */
  private suspend fun loadFromSiblingImage(
    video: Video,
    dimension: Int,
  ): Bitmap? = withContext(Dispatchers.IO) {
    if (isNetworkUrl(video.path)) return@withContext null

    val videoFile = File(video.path)
    val parentDir = videoFile.parentFile ?: return@withContext null
    if (!parentDir.exists() || !parentDir.isDirectory) return@withContext null

    val baseName = videoFile.nameWithoutExtension
    val extensions = listOf("jpg", "jpeg", "png", "webp")

    if (baseName.isNotBlank()) {
      for (ext in extensions) {
        val siblingFile = File(parentDir, "$baseName.$ext")
        if (siblingFile.exists() && siblingFile.isFile) {
          android.util.Log.d("ThumbnailRepository", "Found sibling thumbnail: ${siblingFile.absolutePath} for ${video.displayName}")
          val bmp = decodeFileSafely(siblingFile.absolutePath, dimension)
          if (bmp != null) {
            return@withContext rotateIfNeeded(video, bmp)
          }
        }
      }
    }

    val isAudio = video.isAudio || xyz.mpv.rex.utils.storage.FileTypeUtils.isAudioFile(videoFile)
    if (isAudio) {
      val commonNames = listOf("cover", "folder", "album", "art", "front")
      for (name in commonNames) {
        for (ext in extensions) {
          val coverFile = File(parentDir, "$name.$ext")
          if (coverFile.exists() && coverFile.isFile) {
            android.util.Log.d("ThumbnailRepository", "Found folder album cover thumbnail: ${coverFile.absolutePath} for ${video.displayName}")
            val bmp = decodeFileSafely(coverFile.absolutePath, dimension)
            if (bmp != null) {
              return@withContext rotateIfNeeded(video, bmp)
            }
          }
        }
      }
    }
    null
  }

  /**
   * Two-pass embedded-picture extractor for local video and audio files.
   *
   *   1. `MediaMetadataRetriever.getEmbeddedPicture()` — fast, handles MP4 `covr`
   *      atoms and MP3 ID3 APIC frames reliably.
   *   2. `FastThumbnails.getEmbeddedPicture()` (libmpv/FFmpeg) — fallback that
   *      catches Matroska attachments (yt-dlp's `--embed-thumbnail` MKVs) which
   *      Android's stock retriever frequently misses.
   *
   * Returns null when neither surface finds a picture.
   */
  private suspend fun generateFromEmbeddedPicture(
    video: Video,
    dimension: Int,
  ): Bitmap? = withContext(Dispatchers.IO) {
    if (isNetworkUrl(video.path)) return@withContext null
    android.util.Log.d("ThumbnailRepository", "generateFromEmbeddedPicture: started for path=${video.path}")

    val mmrBitmap = runCatching {
      val retriever = android.media.MediaMetadataRetriever()
      try {
        if (video.path.startsWith("content://") || video.path.startsWith("file://")) {
          retriever.setDataSource(context, video.uri)
        } else {
          retriever.setDataSource(video.path)
        }
        val bytes = retriever.embeddedPicture ?: return@runCatching null
        val options = BitmapFactory.Options().apply {
          inJustDecodeBounds = true
          BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
          inSampleSize = calculateThumbnailSampleSize(outWidth, outHeight, dimension)
          inJustDecodeBounds = false
          inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
      } finally {
        runCatching { retriever.release() }
      }
    }.onFailure {
      android.util.Log.d("ThumbnailRepository", "MediaMetadataRetriever failed for ${video.displayName}: ${it.message}")
    }.getOrNull()
    
    if (mmrBitmap != null) {
      android.util.Log.d("ThumbnailRepository", "Embedded picture via MediaMetadataRetriever for ${video.displayName}")
      return@withContext mmrBitmap
    }

    android.util.Log.d("ThumbnailRepository", "Calling FastThumbnails.getEmbeddedPictureAsync for ${video.displayName}")
    val ffmpegBitmap = runCatching {
      FastThumbnails.getEmbeddedPictureAsync(video.path, dimension)
    }.onFailure {
      android.util.Log.e("ThumbnailRepository", "FFmpeg attachment extraction failed for ${video.displayName}", it)
    }.getOrNull()
    
    if (ffmpegBitmap != null) {
      android.util.Log.d("ThumbnailRepository", "Embedded picture via FFmpeg attachment for ${video.displayName}")
      return@withContext ffmpegBitmap
    }

    android.util.Log.d("ThumbnailRepository", "No embedded/attached picture found for ${video.displayName}")
    null
  }

  private suspend fun generateAudioThumbnail(
    video: Video,
    dimension: Int,
  ): Bitmap? = withContext(Dispatchers.IO) {
    if (isNetworkUrl(video.path)) return@withContext null

    runCatching {
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        val contentUri = if (video.path.startsWith("content://")) {
          video.uri
        } else {
          android.content.ContentUris.withAppendedId(
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            video.id
          )
        }
        context.contentResolver.loadThumbnail(
          contentUri,
          android.util.Size(dimension, dimension),
          null
        )
      } else {
        val retriever = android.media.MediaMetadataRetriever()
        try {
          if (video.path.startsWith("content://") || video.path.startsWith("file://")) {
            retriever.setDataSource(context, video.uri)
          } else {
            retriever.setDataSource(video.path)
          }
          val art = retriever.embeddedPicture
          if (art != null) {
            BitmapFactory.decodeByteArray(art, 0, art.size)
          } else {
            null
          }
        } finally {
          runCatching { retriever.release() }
        }
      }
    }.getOrNull()
  }

  private suspend fun generateWithMediaStore(
    video: Video,
    dimension: Int,
  ): Bitmap? {
    // MediaStore only works for local files, not network URLs
    if (isNetworkUrl(video.path)) {
      android.util.Log.w("ThumbnailRepository", "Cannot use MediaStore for network URL: ${video.path}")
      return null
    }
    
    return withContext(Dispatchers.IO) {
      // Try MediaStore first
      val mediaStoreThumbnail = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
          // Use modern API for Android Q+
          // Build proper MediaStore content URI
          val baseUri = if (video.isAudio) {
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
          } else {
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
          }
          val contentUri = android.content.ContentUris.withAppendedId(baseUri, video.id)
          android.util.Log.d("ThumbnailRepository", "Generating MediaStore thumbnail for ${video.displayName} using loadThumbnail")
          val thumbnail = context.contentResolver.loadThumbnail(
            contentUri,
            android.util.Size(dimension, dimension),
            null
          )
          android.util.Log.d("ThumbnailRepository", "MediaStore thumbnail generated successfully for ${video.displayName}")
          if (video.isAudio) thumbnail else rotateIfNeeded(video, thumbnail)
        } else {
          // Use legacy API for older versions
          if (video.isAudio) {
            // Audio thumbnails not easily available via legacy MediaStore, use MediaMetadataRetriever
            null
          } else {
            android.util.Log.d("ThumbnailRepository", "Generating MediaStore thumbnail for ${video.displayName} using getThumbnail")
            @Suppress("DEPRECATION")
            val thumbnail = android.provider.MediaStore.Video.Thumbnails.getThumbnail(
              context.contentResolver,
              video.id,
              android.provider.MediaStore.Video.Thumbnails.MINI_KIND,
              null
            )
            if (thumbnail != null) {
              // Scale to desired dimension
              val scaled = Bitmap.createScaledBitmap(
                thumbnail,
                dimension,
                (dimension * thumbnail.height) / thumbnail.width,
                true
              )
              if (scaled != thumbnail) {
                thumbnail.recycle()
              }
              android.util.Log.d("ThumbnailRepository", "MediaStore thumbnail generated successfully for ${video.displayName}")
              rotateIfNeeded(video, scaled)
            } else {
              android.util.Log.w("ThumbnailRepository", "MediaStore returned null thumbnail for ${video.displayName}")
              null
            }
          }
        }
      }.onFailure { e ->
        android.util.Log.w("ThumbnailRepository", "MediaStore thumbnail failed for ${video.displayName}: ${e.message}")
      }.getOrNull()
      
      // If MediaStore failed, try ThumbnailUtils as last resort (only for video)
      if (mediaStoreThumbnail != null || video.isAudio) {
        return@withContext mediaStoreThumbnail
      }
      
      // Fallback to ThumbnailUtils (extracts directly from file)
      runCatching {
        android.util.Log.d("ThumbnailRepository", "Generating thumbnail using ThumbnailUtils for ${video.displayName}")
        val file = java.io.File(video.path)
        if (!file.exists()) {
          android.util.Log.e("ThumbnailRepository", "File does not exist: ${video.path}")
          return@runCatching null
        }
        
        val thumbnail = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
          android.media.ThumbnailUtils.createVideoThumbnail(
            file,
            android.util.Size(dimension, dimension),
            null
          )
        } else {
          @Suppress("DEPRECATION")
          android.media.ThumbnailUtils.createVideoThumbnail(
            video.path,
            android.provider.MediaStore.Video.Thumbnails.MINI_KIND
          )?.let { thumb ->
            // Scale to desired dimension
            Bitmap.createScaledBitmap(
              thumb,
              dimension,
              (dimension * thumb.height) / thumb.width,
              true
            ).also {
              if (it != thumb) thumb.recycle()
            }
          }
        }
        
        if (thumbnail != null) {
          android.util.Log.d("ThumbnailRepository", "ThumbnailUtils thumbnail generated successfully for ${video.displayName}")
          rotateIfNeeded(video, thumbnail)
        } else {
          android.util.Log.e("ThumbnailRepository", "ThumbnailUtils returned null for ${video.displayName}")
          null
        }
      }.onFailure { e ->
        android.util.Log.e("ThumbnailRepository", "ThumbnailUtils thumbnail generation failed for ${video.displayName}", e)
      }.getOrNull()
    }
  }

  /**
   * Hardware Decoder. Battery-efficient primary extractor for network 
   * streams, and low-cost fallback for local files.
   * - Evaluates 10s and 15s offsets with solid-frame evasion.
   */
  private suspend fun generateWithMediaMetadataRetriever(
    video: Video,
    dimension: Int,
    targetOffsetsOverride: List<Long>? = null,
    rejectSolidFrames: Boolean = false,
  ): Bitmap? = withContext(Dispatchers.IO) {
    val url = video.path.ifBlank { video.uri.toString() }
    val retriever = android.media.MediaMetadataRetriever()
    var lastSolidBitmap: Bitmap? = null

    try {
      if (url.startsWith("content://") || url.startsWith("file://")) {
        retriever.setDataSource(context, video.uri)
      } else {
        retriever.setDataSource(url, emptyMap<String, String>())
      }
      // Fast path: use embedded container cover art (MP4 covr / MKV attachment) if present without seeking.
      runCatching { retriever.embeddedPicture }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { embeddedBytes ->
        val decoded = decodeEmbeddedPicture(embeddedBytes, dimension)
        if (decoded != null) {
          return@withContext decoded
        }
      }
      val streamDurationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0L }
      val durationMs = streamDurationMs ?: video.duration.takeIf { it > 0L }
      
      val attemptOffsetsUs = targetOffsetsOverride ?: listOf(10_000_000L, 15_000_000L, 0L)

      for (offsetUs in attemptOffsetsUs) {
        val positionUs: Long = if (durationMs != null && durationMs > 0L) {
          minOf(offsetUs, (durationMs - 100L).coerceAtLeast(0L) * 1000L)
        } else {
          offsetUs
        }

        val frame: Bitmap? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
          runCatching { retriever.getScaledFrameAtTime(positionUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, dimension, dimension) }.getOrNull()
            ?: retriever.getFrameAtTime(positionUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.scaleToThumbnailMax(dimension)
        } else {
          retriever.getFrameAtTime(positionUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.scaleToThumbnailMax(dimension)
        }

        if (frame == null) continue 

        if (isMostlySolidThumbnail(frame)) {
          if (rejectSolidFrames) {
            frame.recycle()
            continue
          }
          lastSolidBitmap?.recycle()
          lastSolidBitmap = frame
          continue
        }

        lastSolidBitmap?.recycle()
        return@withContext rotateIfNeeded(video, frame)
      }

      if (lastSolidBitmap != null) {
        return@withContext rotateIfNeeded(video, lastSolidBitmap)
      }

      return@withContext null
    } catch (e: Throwable) {
      lastSolidBitmap?.recycle()
      return@withContext null
    } finally {
      runCatching { retriever.release() }
    }
  }

  private fun preferredPositionSeconds(video: Video): Double {
    val isNetworkUrl = isNetworkUrl(video.path)

    if (isNetworkUrl) {
      val durationSec = video.duration / 1000.0

      if (durationSec > 0.0) {
        return minOf(10.0, max(0.0, durationSec - 0.1))
      }
      return 10.0
    }

    val durationSec = video.duration / 1000.0

    if (durationSec <= 0.0 || durationSec < 20.0) return 0.0

    val strategy = appearancePreferences.thumbnailStrategy.get()
    return if (strategy == xyz.mpv.rex.preferences.ThumbnailStrategy.FirstFrame) {
      // Hardcoded 10s logic for local videos
      minOf(10.0, max(0.0, durationSec - 0.1))
    } else {
      // Frame at position based on preference
      val percent = appearancePreferences.thumbnailPositionPercent.get() / 100.0
      val candidate = durationSec * percent
      candidate.coerceIn(0.0, max(0.0, durationSec - 0.1))
    }
  }
  
  private fun isNetworkUrl(path: String): Boolean {
    return path.startsWith("http://", ignoreCase = true) ||
      path.startsWith("https://", ignoreCase = true) ||
      path.startsWith("rtmp://", ignoreCase = true) ||
      path.startsWith("rtsp://", ignoreCase = true) ||
      path.startsWith("ftp://", ignoreCase = true) ||
      path.startsWith("sftp://", ignoreCase = true)
  }

  private fun folderSignature(
    videos: List<Video>,
    widthPx: Int,
    heightPx: Int,
  ): String {
    val md = MessageDigest.getInstance("MD5")
    md.update("$widthPx|$heightPx|".toByteArray())
    for (v in videos) {
      md.update(v.path.toByteArray())
      md.update("|".toByteArray())
      md.update(v.size.toString().toByteArray())
      md.update("|".toByteArray())
      md.update(v.dateModified.toString().toByteArray())
      md.update(";".toByteArray())
    }
    return md.digest().joinToString("") { b -> "%02x".format(b) }
  }
  
  
  private fun decodeEmbeddedPicture(bytes: ByteArray, targetDimension: Int): Bitmap? {
    return runCatching {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      val opts = BitmapFactory.Options().apply {
        inSampleSize = calculateThumbnailSampleSize(bounds.outWidth, bounds.outHeight, targetDimension)
        inJustDecodeBounds = false
        inPreferredConfig = Bitmap.Config.RGB_565
      }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.scaleToThumbnailMax(targetDimension)
    }.getOrNull()
  }

  private suspend fun resolveSiblingCoverImagePath(
    connection: NetworkConnection,
    videoPath: String,
  ): String? {
    val repo = networkRepository ?: return null
    val norm = videoPath.replace('\\', '/').trim('/')
    val fileName = norm.substringAfterLast('/')
    val stemLower = fileName.substringBeforeLast('.', fileName).trim().lowercase()
    if (stemLower.isEmpty()) return null
    val parentDir = norm.substringBeforeLast('/', "")
    val cacheKey = "${connection.id}|$parentDir"
    val now = System.currentTimeMillis()
    val cached = siblingImageCache[cacheKey]
    val byStem = if (cached != null && (now - cached.cachedAtMs) <= siblingImageTtlMs) {
      cached.byStemLower
    } else {
      val listed = runCatching { repo.listFiles(connection, parentDir.ifBlank { "/" }).getOrNull() }.getOrNull()
        ?: return null
      val map = LinkedHashMap<String, String>()
      for (entry in listed) {
        if (entry.isDirectory) continue
        val ext = entry.name.substringAfterLast('.', "").lowercase()
        if (ext in setOf("jpg", "jpeg", "png", "webp")) {
          val entryStem = entry.name.substringBeforeLast('.', entry.name).trim().lowercase()
          if (entryStem.isNotEmpty() && entryStem !in map) {
            map[entryStem] = entry.path
          }
        }
      }
      if (siblingImageCache.size >= siblingImageMaxFolders) {
        val oldestKey = siblingImageCache.entries.minByOrNull { it.value.cachedAtMs }?.key
        if (oldestKey != null) siblingImageCache.remove(oldestKey)
      }
      siblingImageCache[cacheKey] = CachedSiblingImages(now, map)
      map
    }
    return byStem[stemLower]
  }

  /**
   * Resolves network video thumbnails in pure RAM (zero disk writes) with slow-network optimizations:
   * 1. Pure-RAM L1 lookup.
   * 2. Same-name sibling cover image in the same SMB folder (60s RAM directory cache) — ~150KB JPEG.
   * 3. Adaptive single-worker serial queue on slow links + 128KB lightweight proxy probe +
   *    embedded art / first keyframe (0s, 2s) without discarding dark frames.
   */
  suspend fun getThumbnailViaProxy(
    path: String,
    name: String,
    size: Long,
    connection: NetworkConnection,
    dimension: Int = diskCacheDimension,
    pageToken: Long = xyz.mpv.rex.kang.catalog.KangThumbnailPriority.currentActiveToken(),
    tier: xyz.mpv.rex.kang.catalog.ThumbnailTier = xyz.mpv.rex.kang.catalog.ThumbnailTier.VISIBLE,
  ): Bitmap? = withContext(Dispatchers.IO) {
    if (!appearancePreferences.showNetworkThumbnails.get()) return@withContext null

    val videoKey = networkProxyThumbnailKey(connection.id, path, dimension)

    synchronized(memoryCache) { memoryCache.get(videoKey) }?.let { return@withContext it }

    if (isNetworkThumbnailFailed(connection.id, path)) return@withContext null

    val deferred: Deferred<Bitmap?>
    synchronized(ongoingProxyOperations) {
      val existing = ongoingProxyOperations[videoKey]
      if (existing != null && !existing.deferred.isCancelled) {
        existing.refCount++
        deferred = existing.deferred
      } else {
        val newDeferred = repositoryScope.async {
          val activeProxyStreamRef = java.util.concurrent.atomic.AtomicReference<Pair<NetworkStreamingProxy, String>?>(null)
          try {
            xyz.mpv.rex.kang.catalog.KangThumbnailPriority.withForegroundLoad(
              pageToken = pageToken,
              tier = tier,
              onPreempt = {
                activeProxyStreamRef.getAndSet(null)?.let { (p, sid) ->
                  runCatching { p.unregisterStream(sid) }
                }
              },
            ) {
              xyz.mpv.rex.kang.catalog.KangThumbnailPriority.proxyThumbnailPool.withPermit(pageToken, tier) {
                coroutineContext.ensureActive()
                synchronized(memoryCache) { memoryCache.get(videoKey) }?.let { return@withPermit it }
                if (isNetworkThumbnailFailed(connection.id, path)) return@withPermit null

                coroutineContext.ensureActive()
                val ext = File(name).extension
                val mimeType = FileTypeUtils.getMimeTypeFromExtension(ext).takeIf { it != "*/*" } ?: "video/mp4"

                val targetDimension = dimension.coerceIn(256, 384)
                var bitmap: Bitmap? = null
                var transientConnectionFailure = false
                val probeStartMs = android.os.SystemClock.elapsedRealtime()
                val testExtractor = proxyExtractorForTesting
                if (testExtractor != null) {
                  val tempVideo = Video(
                    id = path.hashCode().toLong(),
                    title = name,
                    displayName = name,
                    path = path,
                    uri = android.net.Uri.parse("http://127.0.0.1/$path"),
                    duration = 0,
                    durationFormatted = "",
                    size = size,
                    sizeFormatted = "",
                    dateModified = 0,
                    dateAdded = 0,
                    mimeType = mimeType,
                    bucketId = "",
                    bucketDisplayName = "",
                    width = 0,
                    height = 0,
                    fps = 0f,
                    resolution = "",
                  )
                  bitmap = testExtractor(tempVideo, targetDimension)
                } else {
                  val resolvedConnection = networkRepository?.getConnectionById(connection.id) ?: connection
                  if (resolvedConnection.id > 0L) {
                    val connected = networkRepository?.ensureConnected(resolvedConnection, silent = true)
                    if (connected != null && connected.isFailure) {
                      transientConnectionFailure = true
                      return@withPermit null
                    }
                  }

                  // Fast path for slow links: reuse matching sibling cover image (.jpg/.png/.webp) if present.
                  val siblingCoverPath = resolveSiblingCoverImagePath(resolvedConnection, path)
                  if (siblingCoverPath != null && networkRepository != null) {
                    bitmap = runCatching {
                      loadSmbImageBitmap(
                        networkRepository,
                        resolvedConnection,
                        siblingCoverPath,
                        targetDimension,
                        pageToken = pageToken,
                      )
                    }.getOrNull()
                  }

                  if (bitmap == null) {
                    val proxy = NetworkStreamingProxy.getInstance()
                    if (proxy == null) {
                      Log.w("ThumbnailRepository", "Local proxy unavailable, skipping thumbnail for $path")
                      return@withPermit null
                    }
                    val streamId = "thumb_${connection.id}_${path.hashCode()}_${System.nanoTime()}"

                    val localUrl = proxy.registerStream(
                      streamId = streamId,
                      connection = resolvedConnection,
                      filePath = path,
                      fileSize = size,
                      mimeType = mimeType,
                    )
                    activeProxyStreamRef.set(proxy to streamId)

                    try {
                      coroutineContext.ensureActive()
                      val tempVideo = Video(
                        id = path.hashCode().toLong(),
                        title = name,
                        displayName = name,
                        path = localUrl,
                        uri = android.net.Uri.parse(localUrl),
                        duration = 0,
                        durationFormatted = "",
                        size = size,
                        sizeFormatted = "",
                        dateModified = 0,
                        dateAdded = 0,
                        mimeType = mimeType,
                        bucketId = "",
                        bucketDisplayName = "",
                        width = 0,
                        height = 0,
                        fps = 0f,
                        resolution = "",
                      )

                      // Slow-network optimized: grab first keyframe (0s) or 2s with dark-frame fallback intact!
                      bitmap = generateWithMediaMetadataRetriever(
                        tempVideo,
                        targetDimension,
                        targetOffsetsOverride = listOf(0L, 2_000_000L),
                        rejectSolidFrames = false,
                      )
                      if (bitmap == null) {
                        coroutineContext.ensureActive()
                        bitmap = generateWithFastThumbnails(
                          tempVideo,
                          targetDimension,
                          targetOffsetsOverride = listOf(0.0, 2.0),
                          rejectSolidFrames = false,
                        )
                      }
                    } finally {
                      activeProxyStreamRef.set(null)
                      proxy.unregisterStream(streamId)
                    }
                  }
                }

                val elapsedMs = (android.os.SystemClock.elapsedRealtime() - probeStartMs).coerceAtLeast(1L)
                if (!transientConnectionFailure) {
                  xyz.mpv.rex.kang.catalog.KangThumbnailPriority.recordProxyProbe(elapsedMs, bitmap != null)
                }

                if (bitmap != null) {
                  synchronized(memoryCache) {
                    memoryCache.put(videoKey, bitmap)
                    networkMemoryKeys.add(videoKey)
                  }
                } else if (!transientConnectionFailure && xyz.mpv.rex.kang.catalog.KangThumbnailPriority.isPageActive(pageToken)) {
                  markNetworkThumbnailFailed(connection.id, path)
                }

                bitmap
              }
            }
          } finally {
            synchronized(ongoingProxyOperations) {
              val current = ongoingProxyOperations[videoKey]
              if (current != null && current.deferred == coroutineContext[Job]) {
                ongoingProxyOperations.remove(videoKey)
              }
            }
          }
        }
        ongoingProxyOperations[videoKey] = ProxyRequest(newDeferred, 1)
        deferred = newDeferred
      }
    }

    return@withContext try {
      deferred.await()
    } catch (e: CancellationException) {
      synchronized(ongoingProxyOperations) {
        val state = ongoingProxyOperations[videoKey]
        if (state != null && state.deferred == deferred) {
          state.refCount--
          if (state.refCount <= 0) {
            ongoingProxyOperations.remove(videoKey)
            state.deferred.cancel()
          }
        }
      }
      throw e
    } catch (e: Exception) {
      null
    }
  }

  companion object {
    /**
     * Constructs the deterministic cache key for proxy-stream thumbnails.
     */
    fun networkProxyThumbnailKey(connectionId: Long, path: String, dimension: Int): String =
      "$connectionId|$path|networkProxy|$dimension"

    fun networkProxyThumbnailKey(path: String, dimension: Int): String =
      networkProxyThumbnailKey(0L, path, dimension)

    fun networkProxyThumbnailDiskKey(connectionId: Long, path: String): String =
      "$connectionId|$path|networkProxy"

    fun networkProxyThumbnailDiskKey(path: String): String =
      networkProxyThumbnailDiskKey(0L, path)
  }
}
