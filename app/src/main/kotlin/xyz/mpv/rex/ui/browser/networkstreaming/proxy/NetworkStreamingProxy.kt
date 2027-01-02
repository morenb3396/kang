package xyz.mpv.rex.ui.browser.networkstreaming.proxy

import android.util.Log
import java.net.URI
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.utils.storage.FileTypeUtils
import xyz.mpv.rex.ui.browser.networkstreaming.clients.NetworkClient
import xyz.mpv.rex.ui.browser.networkstreaming.clients.NetworkClientFactory
import xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbClient
import xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbNegotiatingClient
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local HTTP proxy server that enables seeking for network streaming protocols
 * that don't support it natively
 */
class NetworkStreamingProxy private constructor() : NanoHTTPD("127.0.0.1", 0) {

  companion object {
    private const val TAG = "NetworkStreamingProxy"
    private const val MAX_PREFETCHED_VIDEOS = 2
    private const val PREFETCH_LEAD_BYTES = 1024L * 1024L
    private const val PREFETCH_WINDOW_BYTES = 6L * 1024L * 1024L
    private const val PREFETCH_CHUNK_BYTES = 1024 * 1024

    @Volatile
    private var instance: NetworkStreamingProxy? = null

    /**
     * Returns the running proxy, or null when it could not be started.
     *
     * Starting the proxy binds a `127.0.0.1` socket, which Android gates behind the
     * `INTERNET` permission. Users can revoke that permission (e.g. GrapheneOS
     * "Network" toggle) and still expect local playback to work, so a failed bind must
     * never propagate: callers fall back to playing the original URI directly.
     */
    fun getInstance(): NetworkStreamingProxy? {
      instance?.let { return it }
      return synchronized(this) {
        instance ?: runCatching { NetworkStreamingProxy().also { it.start() } }
          .onFailure { Log.w(TAG, "Local proxy unavailable, network streams fall back to direct playback", it) }
          .getOrNull()
          ?.also { instance = it }
      }
    }

    /**
     * True when [url] points at this proxy, i.e. it is a local `127.0.0.1`/`localhost`
     * URL produced by [registerStream]. Used to avoid starting the proxy for local files.
     */
    fun isProxyUrl(url: String?): Boolean {
      if (url.isNullOrBlank()) return false
      val uri = runCatching { URI(url) }.getOrNull() ?: return false
      return uri.host == "127.0.0.1" || uri.host == "localhost"
    }

    /**
     * Extracts the stream ID from a local proxy URL (e.g. http://127.0.0.1:port/streamId).
     * Pure URL parsing: never starts the proxy.
     */
    fun extractStreamIdFromUrl(url: String?): String? {
      if (!isProxyUrl(url)) return null
      val uri = runCatching { URI(url) }.getOrNull() ?: return null
      return uri.path?.trim('/')?.substringBefore('/')?.takeIf { it.isNotEmpty() }
    }

    fun isRegisteredStream(url: String, protocol: NetworkProtocol? = null): Boolean {
      val proxy = instance ?: return false
      val uri = runCatching { URI(url) }.getOrNull() ?: return false
      val streamId = uri.rawPath?.removePrefix("/") ?: return false
      val stream = proxy.activeStreams[streamId] ?: return false
      return uri.scheme == "http" && uri.rawAuthority == "127.0.0.1:${proxy.listeningPort}" &&
        uri.rawQuery == null && uri.rawFragment == null &&
        (protocol == null || stream.connection.protocol == protocol)
    }

    fun smbMediaReference(url: String?): xyz.mpv.rex.domain.network.SmbMediaReference? {
      if (url == null || !isRegisteredStream(url, NetworkProtocol.SMB)) return null
      val stream = instance?.activeStreams?.get(extractStreamIdFromUrl(url) ?: return null) ?: return null
      val id = stream.connection.id.takeIf { it > 0 } ?: return null
      return xyz.mpv.rex.domain.network.SmbMediaReference(id, stream.filePath)
    }

    fun stopInstance() {
      synchronized(this) {
        instance?.let { proxy ->
          runCatching {
            proxy.stop()
            proxy.cleanup()
          }.onFailure { Log.w(TAG, "Failed to stop local proxy cleanly", it) }
          instance = null
        }
      }
    }
  }

  private val proxyScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

  // Store active connections and their clients
  private val activeStreams = ConcurrentHashMap<String, StreamInfo>()

  // Shared warm SMB clients for thumbnail probes so each cover skips TCP + NTLM handshake (6-8 RTTs)
  private val sharedThumbClients = ConcurrentHashMap<String, NetworkClient>()

  // Bounded RAM cache for pre-cached remembered video segments (e.g. quick-memory bookmark windows)
  private val prefetchLock = Any()
  private val prefetchedSegments = LinkedHashMap<String, PrefetchedSegment>(4, 0.75f, true)
  private val inFlightPrefetches = ConcurrentHashMap<String, kotlinx.coroutines.Job>()

  internal data class PrefetchedSegment(
    val startOffset: Long,
    val bytes: ByteArray,
  ) {
    val endExclusive: Long get() = startOffset + bytes.size.toLong()
    fun contains(offset: Long): Boolean = offset in startOffset until endExclusive
  }

  private fun segmentCacheKey(connectionId: Long, filePath: String): String =
    "$connectionId|${filePath.trim('/')}"

  private fun findPrefetchedSegment(streamInfo: StreamInfo, offset: Long): PrefetchedSegment? {
    if (streamInfo.connection.id <= 0L) return null
    val key = segmentCacheKey(streamInfo.connection.id, streamInfo.filePath)
    return synchronized(prefetchLock) {
      prefetchedSegments[key]?.takeIf { it.contains(offset) }
    }
  }

  private fun putPrefetchedSegment(key: String, segment: PrefetchedSegment) {
    synchronized(prefetchLock) {
      prefetchedSegments[key] = segment
      while (prefetchedSegments.size > MAX_PREFETCHED_VIDEOS) {
        val eldest = prefetchedSegments.keys.firstOrNull() ?: break
        prefetchedSegments.remove(eldest)
      }
    }
  }

  /**
   * Pre-caches the SMB byte window around a video's saved quick-memory timestamp when the
   * duration becomes known (handles legacy bookmarks saved without an exact byte offset,
   * and refreshes the cache after a user updates a bookmark).
   */
  fun prefetchRememberedSegmentForUrl(proxyUrl: String?, durationSeconds: Double) {
    if (proxyUrl.isNullOrBlank() || !durationSeconds.isFinite() || durationSeconds <= 0.0) return
    val streamId = extractStreamIdFromUrl(proxyUrl) ?: return
    val streamInfo = activeStreams[streamId] ?: return
    if (streamInfo.connection.protocol != NetworkProtocol.SMB || streamInfo.connection.id <= 0L) return
    val prefs = runCatching {
      org.koin.java.KoinJavaComponent.get<xyz.mpv.rex.preferences.preference.PreferenceStore>(
        xyz.mpv.rex.preferences.preference.PreferenceStore::class.java,
      )
    }.getOrNull() ?: return
    val entry = xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore.getEntryForSmb(
      prefs,
      streamInfo.connection.id,
      streamInfo.filePath,
    ) ?: return
    scheduleMemorySegmentPrefetch(
      connection = streamInfo.connection,
      filePath = streamInfo.filePath,
      knownFileSize = streamInfo.fileSize,
      entry = entry,
      durationSeconds = durationSeconds,
      onResolvedFileSize = { resolved -> if (streamInfo.fileSize <= 0L) streamInfo.fileSize = resolved },
    )
  }

  /**
   * Proactively pre-caches the remembered segment of an upcoming SMB video before it is even
   * opened (for example, the next video in Shorts).
   */
  fun prefetchRememberedSegmentForSmb(
    connection: NetworkConnection,
    filePath: String,
    fileSize: Long = -1L,
  ) {
    if (connection.protocol != NetworkProtocol.SMB || connection.id <= 0L || filePath.isBlank()) return
    val prefs = runCatching {
      org.koin.java.KoinJavaComponent.get<xyz.mpv.rex.preferences.preference.PreferenceStore>(
        xyz.mpv.rex.preferences.preference.PreferenceStore::class.java,
      )
    }.getOrNull() ?: return
    val entry = xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore.getEntryForSmb(
      prefs,
      connection.id,
      filePath,
    ) ?: return
    scheduleMemorySegmentPrefetch(
      connection = connection,
      filePath = filePath,
      knownFileSize = fileSize,
      entry = entry,
      durationSeconds = 0.0,
    )
  }

  private fun scheduleMemorySegmentPrefetch(
    connection: NetworkConnection,
    filePath: String,
    knownFileSize: Long,
    entry: xyz.mpv.rex.kang.player.KangQuickMemoryEntry,
    durationSeconds: Double,
    onResolvedFileSize: ((Long) -> Unit)? = null,
  ) {
    if (connection.protocol != NetworkProtocol.SMB || connection.id <= 0L) return
    val cacheKey = segmentCacheKey(connection.id, filePath)
    if (inFlightPrefetches[cacheKey]?.isActive == true) return
    val job = proxyScope.launch {
      var dedicatedClient: NetworkClient? = null
      try {
        val relativePath = resolveSmbRelativePath(filePath) ?: return@launch
        val client = NetworkClientFactory.createClient(connection)
        dedicatedClient = client
        val active = if (client is SmbNegotiatingClient) {
          client.activeClient()
        } else {
          if (!client.isConnected()) client.connect().getOrThrow()
          client
        }
        val smbClient = active as? SmbClient ?: return@launch

        val effectiveSize = if (knownFileSize > 0L) {
          knownFileSize
        } else {
          (smbClient.getFileSize(relativePath).getOrNull() ?: -1L).also { size ->
            if (size > 0L) onResolvedFileSize?.invoke(size)
          }
        }
        if (effectiveSize <= 0L) return@launch
        val targetOffset = xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore.estimateTargetByteOffset(
          entry = entry,
          actualFileSize = effectiveSize,
          actualDurationSeconds = durationSeconds,
        ) ?: return@launch

        val windowStart = (targetOffset - PREFETCH_LEAD_BYTES).coerceAtLeast(0L)
        val windowLen = minOf(PREFETCH_WINDOW_BYTES, effectiveSize - windowStart).toInt()
        if (windowLen <= 0) return@launch

        val alreadyCached = synchronized(prefetchLock) {
          val existing = prefetchedSegments[cacheKey]
          existing != null &&
            existing.startOffset <= windowStart &&
            existing.endExclusive >= windowStart + windowLen
        }
        if (alreadyCached) return@launch

        val bytes = smbClient.readRange(relativePath, windowStart, windowLen)
        if (bytes.isNotEmpty()) {
          putPrefetchedSegment(cacheKey, PrefetchedSegment(windowStart, bytes))
          Log.d(TAG, "Pre-cached remembered segment for $filePath: offset=$windowStart len=${bytes.size}")
        }
      } catch (e: Exception) {
        Log.d(TAG, "Remembered segment prefetch skipped for $filePath: ${e.message}")
      } finally {
        runCatching { dedicatedClient?.disconnect() }
        inFlightPrefetches.remove(cacheKey)
      }
    }
    inFlightPrefetches[cacheKey] = job
  }

  private fun resolveSmbRelativePath(filePath: String): String? = when {
    filePath.startsWith("smb://", ignoreCase = true) -> {
      val pathAfterProtocol = filePath.substring(6)
      val firstSlash = pathAfterProtocol.indexOf('/')
      if (firstSlash == -1) null
      else {
        val pathAfterHost = pathAfterProtocol.substring(firstSlash + 1)
        val secondSlash = pathAfterHost.indexOf('/')
        if (secondSlash == -1) "" else pathAfterHost.substring(secondSlash + 1)
      }
    }
    else -> filePath.trim('/')
  }

  data class StreamInfo(
    val connection: NetworkConnection,
    val filePath: String,
    val client: NetworkClient,
    var fileSize: Long = -1L,
    var mimeType: String = "video/mp4",
    val isThumbnailProbe: Boolean = false,
    val isSharedClient: Boolean = false,
  )

  private fun sharedThumbKey(connection: NetworkConnection): String =
    "${connection.id}|${connection.host.trim().lowercase()}:${connection.port}|${connection.username}|${connection.smbShareName.lowercase()}"

  /**
   * Register a stream for proxying
   * @return The local URL to use for playback
   */
  fun registerStream(
    streamId: String,
    connection: NetworkConnection,
    filePath: String,
    fileSize: Long = -1L,
    mimeType: String = FileTypeUtils.getMimeTypeFromExtension(java.io.File(filePath).extension).takeIf { it != "*/*" } ?: "video/mp4",
  ): String {
    val isThumb = streamId.startsWith("thumb_")
    val useShared = isThumb && connection.protocol == NetworkProtocol.SMB
    val client = if (useShared) {
      sharedThumbClients.computeIfAbsent(sharedThumbKey(connection)) {
        NetworkClientFactory.createClient(connection)
      }
    } else {
      NetworkClientFactory.createClient(connection)
    }

    val streamInfo = StreamInfo(
      connection = connection,
      filePath = filePath,
      client = client,
      fileSize = fileSize,
      mimeType = mimeType,
      isThumbnailProbe = isThumb,
      isSharedClient = useShared,
    )

    activeStreams[streamId] = streamInfo

    // Prioritize pre-caching any remembered quick-memory segment BEFORE playback seeks to it.
    if (!streamId.startsWith("thumb_") && connection.protocol == NetworkProtocol.SMB && connection.id > 0L) {
      val prefs = runCatching {
        org.koin.java.KoinJavaComponent.get<xyz.mpv.rex.preferences.preference.PreferenceStore>(
          xyz.mpv.rex.preferences.preference.PreferenceStore::class.java,
        )
      }.getOrNull()
      val entry = prefs?.let {
        xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore.getEntryForSmb(it, connection.id, filePath)
      }
      if (entry != null) {
        scheduleMemorySegmentPrefetch(
          connection = connection,
          filePath = filePath,
          knownFileSize = fileSize,
          entry = entry,
          durationSeconds = 0.0,
          onResolvedFileSize = { resolved -> if (streamInfo.fileSize <= 0L) streamInfo.fileSize = resolved },
        )
      }
    }

    return "http://127.0.0.1:$listeningPort/$streamId"
  }

  /**
   * Unregister a stream
   */
  fun unregisterStream(streamId: String) {
    activeStreams.remove(streamId)?.let { streamInfo ->
      if (!streamInfo.isSharedClient) {
        proxyScope.launch {
          try {
            streamInfo.client.disconnect()
          } catch (_: Exception) {}
        }
      }
    }
  }

  /**
   * Extracts the stream ID from a local proxy URL (e.g. http://127.0.0.1:port/streamId)
   */
  fun extractStreamId(url: String?): String? = extractStreamIdFromUrl(url)

  /**
   * Cleanup all streams
   */
  private fun cleanup() {
    val streamIds = activeStreams.keys.toList()
    streamIds.forEach { unregisterStream(it) }
    val pooled = sharedThumbClients.values.toList()
    sharedThumbClients.clear()
    pooled.forEach { c -> runCatching { proxyScope.launch { runCatching { c.disconnect() } } } }
    inFlightPrefetches.values.forEach { it.cancel() }
    inFlightPrefetches.clear()
    synchronized(prefetchLock) { prefetchedSegments.clear() }
  }

  override fun serve(session: IHTTPSession): Response {
    val uri = session.uri

    // Extract stream ID from URI (format: /streamId)
    val streamId = uri.removePrefix("/").split("/").firstOrNull()
    if (streamId.isNullOrEmpty()) {
      return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Stream not found")
    }

    val streamInfo = activeStreams[streamId]
    if (streamInfo == null) {
      return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Stream not found")
    }

    // Handle range requests for seeking
    val rangeHeader = session.headers["range"]

    return try {
      if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
        handleRangeRequest(session, streamInfo, rangeHeader)
      } else {
        handleFullRequest(session, streamInfo)
      }
    } catch (e: Exception) {
      Log.e(TAG, "Error serving request for stream $streamId: ${streamInfo.filePath}", e)
      Log.e(
        TAG,
        "Connection: ${streamInfo.connection.protocol} ${streamInfo.connection.host}:${streamInfo.connection.port}${streamInfo.connection.path}",
      )
      newFixedLengthResponse(
        Response.Status.INTERNAL_ERROR,
        MIME_PLAINTEXT,
        "Error: ${e.message}",
      )
    }
  }

  private fun handleRangeRequest(
    session: IHTTPSession,
    streamInfo: StreamInfo,
    rangeHeader: String,
  ): Response {
    // Parse range header: bytes=start-end
    val rangeValue = rangeHeader.removePrefix("bytes=")
    val parts = rangeValue.split("-")
    val start = parts[0].toLongOrNull() ?: 0L
    val end = if (parts.size > 1 && parts[1].isNotEmpty()) {
      parts[1].toLongOrNull()
    } else {
      null
    }

    // Get file size if not known
    if (streamInfo.fileSize <= 0L) {
      streamInfo.fileSize = getFileSize(streamInfo)
    }

    val fileSize = streamInfo.fileSize
    if (fileSize <= 0L || start >= fileSize) {
      return newFixedLengthResponse(
        Response.Status.INTERNAL_ERROR,
        MIME_PLAINTEXT,
        "Unable to resolve stream size",
      )
    }
    val rangeEnd = (end ?: (fileSize - 1)).coerceAtMost(fileSize - 1)
    val contentLength = (rangeEnd - start + 1).coerceAtLeast(1L)

    // Get stream with offset
    val inputStream = getStreamWithOffset(streamInfo, start, contentLength)

    if (inputStream == null) {
      return newFixedLengthResponse(
        Response.Status.INTERNAL_ERROR,
        MIME_PLAINTEXT,
        "Failed to open stream",
      )
    }

    // Create response with partial content
    val response = newFixedLengthResponse(
      Response.Status.PARTIAL_CONTENT,
      streamInfo.mimeType,
      inputStream,
      contentLength,
    )

    response.addHeader("Accept-Ranges", "bytes")
    response.addHeader("Content-Range", "bytes $start-$rangeEnd/$fileSize")
    response.addHeader("Content-Length", contentLength.toString())

    return response
  }

  private fun handleFullRequest(
    session: IHTTPSession,
    streamInfo: StreamInfo,
  ): Response {
    // Get file size if not known
    if (streamInfo.fileSize < 0) {
      streamInfo.fileSize = getFileSize(streamInfo)
    }

    val inputStream = getStream(streamInfo)

    if (inputStream == null) {
      return newFixedLengthResponse(
        Response.Status.INTERNAL_ERROR,
        MIME_PLAINTEXT,
        "Failed to open stream",
      )
    }

    val response = newFixedLengthResponse(
      Response.Status.OK,
      streamInfo.mimeType,
      inputStream,
      streamInfo.fileSize,
    )

    response.addHeader("Accept-Ranges", "bytes")
    if (streamInfo.fileSize > 0) {
      response.addHeader("Content-Length", streamInfo.fileSize.toString())
    }

    return response
  }

  private fun getFileSize(streamInfo: StreamInfo): Long {
    return runBlocking {
      try {
        val activeClient = if (streamInfo.client is SmbNegotiatingClient) {
          streamInfo.client.activeClient()
        } else {
          streamInfo.client
        }
        val resolved = if (activeClient === streamInfo.client) streamInfo else streamInfo.copy(client = activeClient)
        when (resolved.client) {
          is xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbClient -> {
            getFileSizeSMB(resolved)
          }

          is xyz.mpv.rex.ui.browser.networkstreaming.clients.FtpClient -> {
            getFileSizeFTP(streamInfo)
          }

          is xyz.mpv.rex.ui.browser.networkstreaming.clients.WebDavClient -> {
            val webDavClient =
              streamInfo.client as xyz.mpv.rex.ui.browser.networkstreaming.clients.WebDavClient
            if (!webDavClient.isConnected()) {
              webDavClient.connect().getOrThrow()
            }
            val sizeResult = webDavClient.getFileSize(streamInfo.filePath)
            sizeResult.getOrNull() ?: -1L
          }

          else -> {
            if (!streamInfo.client.isConnected()) {
              streamInfo.client.connect().getOrThrow()
            }
            streamInfo.client.getFileSize(streamInfo.filePath).getOrNull() ?: -1L
          }
        }
      } catch (e: Exception) {
        -1L
      }
    }
  }

  /**
   * Get the file size using SMB, reusing the shared [SmbClient] session so slow links
   * do not waste 6-8 RTTs on a fresh TCP + NTLM handshake.
   */
  private suspend fun getFileSizeSMB(streamInfo: StreamInfo): Long {
    val relativePath = when {
      streamInfo.filePath.startsWith("smb://", ignoreCase = true) -> {
        val pathAfterProtocol = streamInfo.filePath.substring(6)
        val firstSlash = pathAfterProtocol.indexOf('/')
        if (firstSlash == -1) return -1L
        val pathAfterHost = pathAfterProtocol.substring(firstSlash + 1)
        val secondSlash = pathAfterHost.indexOf('/')
        if (secondSlash == -1) "" else pathAfterHost.substring(secondSlash + 1)
      }
      else -> streamInfo.filePath.trim('/')
    }
    val smbPath = relativePath.replace('/', '\\')

    val sharedClient = streamInfo.client as? SmbClient
    if (sharedClient != null) {
      return runCatching {
        sharedClient.withSharedSession { session, shareName ->
          val diskShare = session.connectShare(shareName) as DiskShare
          try {
            val file = diskShare.openFile(
              smbPath,
              EnumSet.of(AccessMask.GENERIC_READ),
              null,
              EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
              SMB2CreateDisposition.FILE_OPEN,
              null,
            )
            try {
              file.fileInformation.standardInformation.endOfFile
            } finally {
              runCatching { file.close() }
            }
          } finally {
            runCatching { diskShare.close() }
          }
        }
      }.onFailure { e ->
        Log.e(TAG, "SMB shared getFileSize error: ${e.message}", e)
      }.getOrDefault(-1L)
    }

    var smbClient: SMBClient? = null
    var connection: Connection? = null
    var session: Session? = null
    var diskShare: DiskShare? = null
    var file: com.hierynomus.smbj.share.File? = null

    try {
      val shareName = streamInfo.connection.smbShareName
      if (shareName.isEmpty() || shareName.contains('/')) return -1L
      val smbConfig = SmbConfig.builder()
        .withTimeout(30000, TimeUnit.MILLISECONDS)
        .withSoTimeout(35000, TimeUnit.MILLISECONDS)
        .build()
      smbClient = SMBClient(smbConfig)
      val authContext = if (streamInfo.connection.isAnonymous) {
        AuthenticationContext.anonymous()
      } else {
        AuthenticationContext(
          streamInfo.connection.username,
          streamInfo.connection.password.toCharArray(),
          null,
        )
      }
      connection = smbClient.connect(streamInfo.connection.host, streamInfo.connection.port)
      session = connection.authenticate(authContext)
      diskShare = session.connectShare(shareName) as DiskShare
      file = diskShare.openFile(
        smbPath,
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
        SMB2CreateDisposition.FILE_OPEN,
        null,
      )
      return file.fileInformation.standardInformation.endOfFile
    } catch (e: Exception) {
      Log.e(TAG, "SMB getFileSize error: ${e.message}", e)
      return -1L
    } finally {
      runCatching { file?.close() }
      runCatching { diskShare?.close() }
      runCatching { session?.close() }
      runCatching { connection?.close() }
      runCatching { smbClient?.close() }
    }
  }

  /**
   * Get file size using FTP listFiles command
   */
  private suspend fun getFileSizeFTP(streamInfo: StreamInfo): Long {
    val ftpClient = org.apache.commons.net.ftp.FTPClient()

    // Set UTF-8 encoding for proper handling of non-English characters
    ftpClient.controlEncoding = "UTF-8"
    ftpClient.setConnectTimeout(10000)

    try {
      // Connect
      ftpClient.connect(streamInfo.connection.host, streamInfo.connection.port)

      if (!org.apache.commons.net.ftp.FTPReply.isPositiveCompletion(ftpClient.replyCode)) {
        ftpClient.disconnect()
        return -1L
      }

      // Login
      val loginSuccess = if (streamInfo.connection.isAnonymous) {
        ftpClient.login("anonymous", "")
      } else {
        ftpClient.login(streamInfo.connection.username, streamInfo.connection.password)
      }

      if (!loginSuccess) {
        ftpClient.disconnect()
        return -1L
      }

      // Set binary mode
      ftpClient.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)

      // Try to enable UTF-8 mode on the server (RFC 2640)
      try {
        ftpClient.sendCommand("OPTS UTF8 ON")
      } catch (_: Exception) {
        // Server may not support UTF-8 mode, continue anyway
      }

      // Change to base directory if needed
      if (streamInfo.connection.path != "/" && streamInfo.connection.path.isNotEmpty()) {
        ftpClient.changeWorkingDirectory(streamInfo.connection.path)
      }

      // Determine the file path to use
      val pathsToTry = mutableListOf<String>()
      pathsToTry.add(streamInfo.filePath)
      if (streamInfo.filePath.startsWith("/")) {
        pathsToTry.add(streamInfo.filePath.substring(1))
      }
      if (streamInfo.connection.path != "/" && streamInfo.connection.path.isNotEmpty() &&
        streamInfo.filePath.startsWith(streamInfo.connection.path)
      ) {
        val relativePath = streamInfo.filePath.substring(streamInfo.connection.path.length).trimStart('/')
        if (relativePath.isNotEmpty()) {
          pathsToTry.add(relativePath)
        }
      }

      // Try to get file size using listFiles
      for (path in pathsToTry) {
        try {
          val files = ftpClient.listFiles(path)
          if (files.isNotEmpty() && !files[0].isDirectory) {
            val size = files[0].size
            ftpClient.disconnect()
            return size
          }
        } catch (e: Exception) {
          // Try next path
        }
      }

      ftpClient.disconnect()
      return -1L

    } catch (e: Exception) {
      try {
        ftpClient.disconnect()
      } catch (_: Exception) {
      }
      return -1L
    }
  }

  private fun getStream(streamInfo: StreamInfo): InputStream? {
    return runBlocking {
      try {
        // Connect if needed
        if (!streamInfo.client.isConnected()) {
          streamInfo.client.connect().getOrThrow()
        }

        // Get file stream
        val result = streamInfo.client.getFileStream(streamInfo.filePath)
        result.getOrNull()
      } catch (e: Exception) {
        Log.e(TAG, "Error getting stream", e)
        null
      }
    }
  }

  private fun getStreamWithOffset(
    streamInfo: StreamInfo,
    offset: Long,
    contentLength: Long,
  ): InputStream? {
    val cached = findPrefetchedSegment(streamInfo, offset)
    if (cached != null) {
      return CachedPrefixInputStream(
        segment = cached,
        requestOffset = offset,
        requestLength = contentLength,
        tailSupplier = { tailOffset, tailLength ->
          openLiveStreamWithOffset(streamInfo, tailOffset, tailLength)
        },
      )
    }
    return openLiveStreamWithOffset(streamInfo, offset, contentLength)
  }

  private fun openLiveStreamWithOffset(
    streamInfo: StreamInfo,
    offset: Long,
    contentLength: Long,
  ): InputStream? {
    return runBlocking {
      try {
        val negotiatedStream = if (streamInfo.client is SmbNegotiatingClient) {
          streamInfo.copy(client = streamInfo.client.activeClient())
        } else {
          streamInfo
        }
        when (negotiatedStream.client) {
          is xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbClient -> {
            getStreamWithOffsetSMB(negotiatedStream, offset, contentLength)
          }

          is xyz.mpv.rex.ui.browser.networkstreaming.clients.FtpClient -> {
            getStreamWithOffsetFTP(negotiatedStream, offset)
          }

          is xyz.mpv.rex.ui.browser.networkstreaming.clients.WebDavClient -> {
            getStreamWithOffsetWebDAV(negotiatedStream, offset)
          }

          else -> {
            getStreamWithOffsetGeneric(negotiatedStream, offset)
          }
        }
      } catch (e: Exception) {
        null
      }
    }
  }

  /**
   * Get FTP stream with offset using REST command (efficient seeking)
   */
  private suspend fun getStreamWithOffsetFTP(streamInfo: StreamInfo, offset: Long): InputStream? {
    // Create a new FTP client for this specific range request
    val ftpClient = org.apache.commons.net.ftp.FTPClient()

    // Set UTF-8 encoding for proper handling of non-English characters
    ftpClient.controlEncoding = "UTF-8"
    ftpClient.setConnectTimeout(10000)
    ftpClient.setDataTimeout(30000)
    ftpClient.controlKeepAliveTimeout = 300

    try {
      // Connect
      ftpClient.connect(streamInfo.connection.host, streamInfo.connection.port)

      if (!org.apache.commons.net.ftp.FTPReply.isPositiveCompletion(ftpClient.replyCode)) {
        ftpClient.disconnect()
        return null
      }

      // Login
      val loginSuccess = if (streamInfo.connection.isAnonymous) {
        ftpClient.login("anonymous", "")
      } else {
        ftpClient.login(streamInfo.connection.username, streamInfo.connection.password)
      }

      if (!loginSuccess) {
        ftpClient.disconnect()
        return null
      }

      // Set binary mode and passive mode
      ftpClient.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)
      ftpClient.enterLocalPassiveMode()

      // Try to enable UTF-8 mode on the server (RFC 2640)
      try {
        ftpClient.sendCommand("OPTS UTF8 ON")
      } catch (_: Exception) {
        // Server may not support UTF-8 mode, continue anyway
      }

      ftpClient.setBufferSize(1024 * 64)

      // Change to base directory if needed
      if (streamInfo.connection.path != "/" && streamInfo.connection.path.isNotEmpty()) {
        ftpClient.changeWorkingDirectory(streamInfo.connection.path)
      }

      // Set restart position (offset) - this is the key for efficient seeking!
      if (offset > 0) {
        ftpClient.setRestartOffset(offset)
      }

      // Determine the file path to use
      val pathsToTry = mutableListOf<String>()
      pathsToTry.add(streamInfo.filePath)
      if (streamInfo.filePath.startsWith("/")) {
        pathsToTry.add(streamInfo.filePath.substring(1))
      }
      if (streamInfo.connection.path != "/" && streamInfo.connection.path.isNotEmpty() &&
        streamInfo.filePath.startsWith(streamInfo.connection.path)
      ) {
        val relativePath = streamInfo.filePath.substring(streamInfo.connection.path.length).trimStart('/')
        if (relativePath.isNotEmpty()) {
          pathsToTry.add(relativePath)
        }
      }

      // Try to retrieve file stream
      var rawStream: java.io.InputStream? = null
      for (path in pathsToTry) {
        rawStream = ftpClient.retrieveFileStream(path)
        if (rawStream != null) {
          break
        }
      }

      if (rawStream == null) {
        ftpClient.disconnect()
        return null
      }

      // Wrap stream to handle cleanup
      val wrappedStream = object : java.io.InputStream() {
        override fun read(): Int = rawStream.read()
        override fun read(b: ByteArray): Int = rawStream.read(b)
        override fun read(b: ByteArray, off: Int, len: Int): Int = rawStream.read(b, off, len)
        override fun available(): Int = rawStream.available()

        override fun close() {
          try {
            rawStream.close()
          } catch (e: Exception) {
            // Ignore
          }
          try {
            if (ftpClient.isConnected) {
              ftpClient.completePendingCommand()
              ftpClient.logout()
              ftpClient.disconnect()
            }
          } catch (e: Exception) {
            // Ignore
          }
        }
      }

      // Buffer the socket stream so NanoHTTPD's 16 KiB response reads are
      // served from memory instead of one syscall per chunk.
      return BufferedInputStream(wrappedStream, 1024 * 1024)

    } catch (e: Exception) {
      try {
        ftpClient.disconnect()
      } catch (_: Exception) {
      }
      return null
    }
  }

  /**
   * Get WebDAV stream with offset using HTTP Range header (efficient seeking)
   */
  private suspend fun getStreamWithOffsetWebDAV(streamInfo: StreamInfo, offset: Long): InputStream? {
    try {
      val protocol = if (streamInfo.connection.useHttps) "https" else "http"
      val cleanBasePath = streamInfo.connection.path.trimEnd('/')
      val cleanFilePath = if (streamInfo.filePath.startsWith("/")) streamInfo.filePath else "/${streamInfo.filePath}"
      val url = "$protocol://${streamInfo.connection.host}:${streamInfo.connection.port}$cleanBasePath$cleanFilePath"

      Log.d(TAG, "WebDAV stream request - Protocol: $protocol, URL: $url")

      // Use OkHttp directly to add Range header support
      val okHttpClient = okhttp3.OkHttpClient.Builder()
        .addInterceptor { chain ->
          val request = chain.request().newBuilder()
            .addHeader("Range", "bytes=$offset-")
            .build()
          chain.proceed(request)
        }
        .build()

      // Build the request
      val requestBuilder = okhttp3.Request.Builder()
        .url(url)
        .get()

      // Add auth if needed
      if (!streamInfo.connection.isAnonymous) {
        val credentials = okhttp3.Credentials.basic(streamInfo.connection.username, streamInfo.connection.password)
        requestBuilder.addHeader("Authorization", credentials)
      }

      val request = requestBuilder.build()
      val response = okHttpClient.newCall(request).execute()

      if (!response.isSuccessful && response.code != 206) {
        response.close()
        return null
      }

      val rawStream = response.body?.byteStream()
      if (rawStream == null) {
        response.close()
        return null
      }

      // Wrap stream to handle cleanup
      val wrappedStream = object : java.io.InputStream() {
        override fun read(): Int = rawStream.read()
        override fun read(b: ByteArray): Int = rawStream.read(b)
        override fun read(b: ByteArray, off: Int, len: Int): Int = rawStream.read(b, off, len)
        override fun available(): Int = rawStream.available()

        override fun close() {
          try {
            rawStream.close()
          } catch (e: Exception) {
            // Ignore
          }
          try {
            response.close()
          } catch (e: Exception) {
            // Ignore
          }
        }
      }

      // Buffer the response stream so NanoHTTPD's 16 KiB response reads are
      // served from memory instead of one network read per chunk.
      return BufferedInputStream(wrappedStream, 1024 * 1024)

    } catch (e: Exception) {
      return null
    }
  }

  /**
   * Generates a seekable InputStream for SMB files.
   *
   * Reuses the SmbClient's shared session so each new HTTP range request
   * (i.e. every seek) no longer pays for a full connection setup (TCP +
   * negotiate + NTLM auth + tree connect ≈ 6-8 RTTs, which dominated seek
   * latency); only a fresh tree connection and file handle are opened per
   * request, and the stream's close() tears those down.
   */
  private suspend fun getStreamWithOffsetSMB(
    streamInfo: StreamInfo,
    offset: Long,
    contentLength: Long,
  ): InputStream? {
    val smbClient = streamInfo.client as? SmbClient ?: return null

    try {
      Log.d(TAG, "SMB getStreamWithOffset called, offset=$offset")
      Log.d(TAG, "  Connection path: ${streamInfo.connection.path}")
      Log.d(TAG, "  File path: ${streamInfo.filePath}")

      // Isolate the relative file path within the share
      val relativePath = when {
        streamInfo.filePath.startsWith("smb://", ignoreCase = true) -> {
          val pathAfterProtocol = streamInfo.filePath.substring(6)
          val firstSlash = pathAfterProtocol.indexOf('/')
          if (firstSlash == -1) {
            Log.e(TAG, "Invalid SMB path format")
            return null
          }

          val pathAfterHost = pathAfterProtocol.substring(firstSlash + 1)
          val secondSlash = pathAfterHost.indexOf('/')
          if (secondSlash == -1) "" else pathAfterHost.substring(secondSlash + 1)
        }
        else -> streamInfo.filePath.trim('/')
      }

      // Callers pass a literal share-relative path from the SMB directory listing.
      val smbPath = relativePath.replace('/', '\\')

      // Reuse the shared session (with auto-reconnect) instead of building a
      // whole new SMB connection per range request.
      return smbClient.withSharedSession { session, shareName ->
        val diskShare = session.connectShare(shareName) as DiskShare
        try {
          val file = diskShare.openFile(
            smbPath,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            null,
          )

          Log.d(TAG, "  Stream created successfully starting at offset $offset, contentLength=$contentLength")

          PrefetchingSmbInputStream(
            fileHandle = file,
            diskShare = diskShare,
            initialOffset = offset,
            contentLength = contentLength,
            blockSize = if (streamInfo.isThumbnailProbe) PrefetchingSmbInputStream.THUMB_BLOCK_SIZE else PrefetchingSmbInputStream.BLOCK_SIZE,
            prefetchDepth = if (streamInfo.isThumbnailProbe) 1 else PrefetchingSmbInputStream.PREFETCH_DEPTH,
          )
        } catch (e: Exception) {
          runCatching { diskShare.close() }
          throw e
        }
      }
    } catch (e: Exception) {
      Log.e(TAG, "SMB getStreamWithOffset error: ${e.message}", e)
      return null
    }
  }

  /**
   * Generic stream with offset using skip (less efficient, for other protocols)
   */
  private suspend fun getStreamWithOffsetGeneric(streamInfo: StreamInfo, offset: Long): InputStream? {
    val client = streamInfo.client
    if (!client.isConnected()) client.connect().getOrThrow()

    val stream = client.getFileStream(streamInfo.filePath).getOrNull()

    if (stream != null && offset > 0) {
      var remaining = offset
      val buffer = ByteArray(8192)

      while (remaining > 0) {
        val toSkip = minOf(remaining, buffer.size.toLong()).toInt()
        val skipped = stream.read(buffer, 0, toSkip)
        if (skipped <= 0) {
          stream.close()
          return null
        }
        remaining -= skipped
      }
    }

    return stream
  }

  /**
   * Seekable SMB stream with an internal prefetching double-buffer.
   *
   * WHY: NanoHTTPD 2.3.1 streams response bodies by reading the wrapped
   * InputStream in hard-coded 16 KiB chunks (Response.sendBody), and with a
   * non-buffered SMB stream each chunk becomes one synchronous SMB2 READ
   * round-trip. On Wi-Fi (3-5 ms RTT) that caps throughput at roughly
   * 16 KiB / RTT ≈ 4-6 MB/s, no matter how much bandwidth is available.
   *
   * This stream decouples the consumer's read granularity from the SMB read
   * granularity: a dedicated daemon thread issues large (1 MiB) SMB2 reads
   * ahead of the consumer and pushes them into a small block queue. The
   * consumer (NanoHTTPD) keeps reading its 16 KiB chunks, but they are served
   * from memory instead of the network, making throughput bandwidth-bound
   * (1 MiB per RTT) instead of latency-bound.
   *
   * The prefetch thread self-limits to [contentLength] bytes so an abandoned
   * connection (NanoHTTPD does not close the stream when the client drops
   * mid-response) does not keep pulling the whole 20 GiB file.
   *
   * Only the file handle and this stream's own tree connection are closed by
   * [close]; the underlying session/connection are shared via
   * [SmbClient.withSharedSession] and owned by the client.
   */
  private class PrefetchingSmbInputStream(
    private val fileHandle: com.hierynomus.smbj.share.File,
    private val diskShare: DiskShare,
    initialOffset: Long,
    private val contentLength: Long,
    private val blockSize: Int = BLOCK_SIZE,
    prefetchDepth: Int = PREFETCH_DEPTH,
  ) : InputStream() {

    companion object {
      private const val TAG = "NetworkStreamingProxy"

      /** Size of each SMB2 read issued by the prefetch thread for video playback (1 MiB). */
      const val BLOCK_SIZE = 1024 * 1024

      /** Lightweight read block size for thumbnail header/keyframe probes (128 KiB — 16x less slow-link waste). */
      const val THUMB_BLOCK_SIZE = 128 * 1024

      /** Blocks buffered ahead of the consumer for playback streams. */
      const val PREFETCH_DEPTH = 3

      /** Sentinel pushed by the prefetch thread to signal EOF / error. */
      private val EOF_MARKER = ByteArray(0)
    }

    /** Block queue; [EOF_MARKER] signals EOF / error (null is not allowed). */
    private val queue = ArrayBlockingQueue<ByteArray>(prefetchDepth.coerceAtLeast(1))

    private var currentBlock: ByteArray? = null
    private var blockPos = 0
    private var eof = false
    private val closed = AtomicBoolean(false)

    /** Prefetch thread's read cursor; only touched by the prefetch thread. */
    private var readPosition = initialOffset

    /** Total bytes read from the file; only touched by the prefetch thread. */
    private var bytesReadFromFile = 0L

    private val prefetchThread =
      Thread({ prefetchLoop() }, "SmbPrefetch-${System.identityHashCode(this)}").apply {
        isDaemon = true
        start()
      }

    private fun prefetchLoop() {
      try {
        while (!closed.get()) {
          val remaining = contentLength - bytesReadFromFile
          if (remaining <= 0) break
          val requestLen = minOf(blockSize.toLong(), remaining).toInt()
          val block = ByteArray(requestLen)
          val n = fileHandle.read(block, readPosition, 0, requestLen)
          if (n <= 0) break // EOF or error
          readPosition += n
          bytesReadFromFile += n
          // Full-block reads are handed over as-is; short reads (last block,
          // or a server that returned less than requested) are trimmed.
          queue.put(if (n == block.size) block else block.copyOf(n))
        }
        // Signal EOF to the consumer. offer() is used so a consumer that
        // already went away (close()) can never leave us blocked here.
        if (!closed.get()) {
          runCatching { queue.put(EOF_MARKER) }
        }
      } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
      } catch (e: Exception) {
        Log.e(TAG, "SMB prefetch error: ${e.message}", e)
        runCatching { queue.offer(EOF_MARKER) }
      }
    }

    override fun read(): Int {
      val buf = ByteArray(1)
      val n = read(buf, 0, 1)
      return if (n == 1) buf[0].toInt() and 0xFF else -1
    }

    override fun read(b: ByteArray): Int = read(b, 0, b.size)

    @Synchronized
    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (closed.get()) return -1
      if (len == 0) return 0

      // Ensure we have a current block to serve from.
      while (currentBlock == null) {
        if (eof) return -1
        val block =
          try {
            queue.take()
          } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return -1
          }
        if (block === EOF_MARKER) {
          eof = true
          return -1
        }
        currentBlock = block
        blockPos = 0
      }

      val block = currentBlock!!
      val n = minOf(len, block.size - blockPos)
      System.arraycopy(block, blockPos, b, off, n)
      blockPos += n
      if (blockPos >= block.size) {
        currentBlock = null
      }
      return n
    }

    override fun available(): Int {
      if (closed.get() || eof) return 0
      val inCurrent = currentBlock?.let { it.size - blockPos } ?: 0
      return inCurrent + queue.size * blockSize
    }

    override fun close() {
      if (closed.compareAndSet(false, true)) {
        // Wake the prefetch thread if it is blocked in queue.put().
        prefetchThread.interrupt()
        // Wake a consumer blocked in queue.take().
        queue.drainTo(ArrayList())
        queue.offer(EOF_MARKER)
        // Only the file handle and this stream's own tree connection are
        // owned here; the shared session/connection belong to SmbClient and
        // must not be closed from this stream.
        runCatching { fileHandle.close() }
        runCatching { diskShare.close() }
      }
    }
  }

  /**
   * Serves the pre-cached remembered video segment instantaneously from RAM, then lazily opens
   * and chains the live SMB stream if playback continues past the pre-cached byte window.
   */
  internal class CachedPrefixInputStream(
    private val segment: PrefetchedSegment,
    requestOffset: Long,
    requestLength: Long,
    private val tailSupplier: (Long, Long) -> InputStream?,
  ) : InputStream() {
    private var cursor = requestOffset
    private val requestEndExclusive = if (requestLength > 0L) requestOffset + requestLength else Long.MAX_VALUE
    private var tailStream: InputStream? = null
    private var tailOpened = false
    private var closed = false

    override fun read(): Int {
      val single = ByteArray(1)
      val n = read(single, 0, 1)
      return if (n == 1) single[0].toInt() and 0xFF else -1
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      if (closed || len == 0) return if (closed) -1 else 0
      val totalRemaining = requestEndExclusive - cursor
      if (totalRemaining <= 0L) return -1

      val cachedRemaining = segment.endExclusive - cursor
      if (cachedRemaining > 0L) {
        val toCopy = minOf(len.toLong(), totalRemaining, cachedRemaining).toInt()
        val srcPos = (cursor - segment.startOffset).toInt()
        System.arraycopy(segment.bytes, srcPos, b, off, toCopy)
        cursor += toCopy
        return toCopy
      }

      if (!tailOpened) {
        tailOpened = true
        tailStream = tailSupplier(cursor, totalRemaining)
      }
      val tail = tailStream ?: return -1
      val maxRead = minOf(len.toLong(), totalRemaining).toInt()
      val n = tail.read(b, off, maxRead)
      if (n > 0) cursor += n
      return n
    }

    override fun close() {
      if (!closed) {
        closed = true
        runCatching { tailStream?.close() }
        tailStream = null
      }
    }
  }
}
