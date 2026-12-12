package xyz.mpv.rex.kang.catalog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.repository.NetworkRepository
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

private const val MAX_IMAGE_BYTES = 48 * 1024 * 1024
private const val GPU_SAFE_MAX_EDGE = 4096

internal suspend fun loadSmbImageBitmap(
  repository: NetworkRepository,
  connection: NetworkConnection,
  path: String,
  target: Int,
  pageToken: Long = KangThumbnailPriority.currentActiveToken(),
): Bitmap = withContext(Dispatchers.IO) {
  currentCoroutineContext().ensureActive()
  KangThumbnailPriority.imageDecodePool.withPermit(pageToken) {
    currentCoroutineContext().ensureActive()
    val bytes = readSmbBytesWithRetry(repository, connection, path)
    currentCoroutineContext().ensureActive()
    require(bytes.isNotEmpty()) { "图片文件为空" }

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法解析图片尺寸" }

    val safeTarget = target.coerceIn(256, GPU_SAFE_MAX_EDGE)
    val sample = computeImageSampleSize(bounds.outWidth, bounds.outHeight, safeTarget)
    val options = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    try {
      requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) { "图片解码失败" }
    } catch (_: OutOfMemoryError) {
      val fallback = BitmapFactory.Options().apply {
        inSampleSize = (sample * 2).coerceAtLeast(2)
        inPreferredConfig = Bitmap.Config.RGB_565
      }
      requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, fallback)) { "图片解码失败" }
    }
  }
}

internal fun friendlySmbImageError(error: Throwable?): String {
  if (error == null) return "图片加载失败，请重试"
  val chain = generateSequence(error) { it.cause }.toList()
  val combinedMsg = chain.mapNotNull { it.message }.joinToString(" ").lowercase()
  return when {
    chain.any { it is TimeoutException || it is SocketTimeoutException } || combinedMsg.contains("timeout") ->
      "SMB 服务器响应超时，请稍后重试"
    chain.any { it is UnknownHostException || it is NoRouteToHostException || it is ConnectException } ->
      "无法连接到局域网服务器，请检查 Wi-Fi 或 NAS 状态"
    chain.any { it is FileNotFoundException } ||
      combinedMsg.contains("status_object_name_not_found") ||
      combinedMsg.contains("status_object_path_not_found") ||
      combinedMsg.contains("no such file") ->
      "图片文件已移动或被删除"
    combinedMsg.contains("status_access_denied") || combinedMsg.contains("status_logon_failure") ->
      "SMB 访问权限不足或凭据已失效"
    chain.any { it is SocketException || it is EOFException } || combinedMsg.contains("transport") ->
      "SMB 连接短暂中断，请点击重试"
    combinedMsg.contains("过大") -> "图片体积超出内存上限"
    combinedMsg.contains("解码") || combinedMsg.contains("尺寸") || combinedMsg.contains("为空") ->
      error.message ?: "图片格式不支持或文件已损坏"
    else -> "图片加载失败，请稍后重试"
  }
}

private suspend fun readSmbBytesWithRetry(
  repository: NetworkRepository,
  connection: NetworkConnection,
  path: String,
): ByteArray {
  var lastError: Exception? = null
  repeat(2) { attempt ->
    currentCoroutineContext().ensureActive()
    try {
      return repository.openFile(connection, path).getOrThrow().use { stream ->
        readBoundedBytes(stream)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (e: Exception) {
      lastError = e
      if (attempt == 0) {
        currentCoroutineContext().ensureActive()
        runCatching { repository.connect(connection, silent = true, forceReconnect = true) }
      }
    }
  }
  throw lastError ?: IllegalStateException("无法读取图片")
}

private suspend fun readBoundedBytes(stream: InputStream): ByteArray {
  val output = ByteArrayOutputStream(64 * 1024)
  val buffer = ByteArray(32 * 1024)
  var total = 0
  while (true) {
    currentCoroutineContext().ensureActive()
    val read = stream.read(buffer)
    if (read <= 0) break
    total += read
    if (total > MAX_IMAGE_BYTES) error("图片过大，超出安全内存上限")
    output.write(buffer, 0, read)
  }
  return output.toByteArray()
}

private fun computeImageSampleSize(width: Int, height: Int, target: Int): Int {
  var sample = 1
  val maxEdge = target.coerceAtMost(GPU_SAFE_MAX_EDGE)
  val maxPixels = maxEdge.toLong() * maxEdge.toLong()
  // Always keep both edges within GPU texture limit (4096) and total pixels bounded,
  // while avoiding aggressive downsampling that crushes tall/portrait images.
  while (true) {
    val w = width / sample
    val h = height / sample
    val exceedsGpu = w > GPU_SAFE_MAX_EDGE || h > GPU_SAFE_MAX_EDGE
    val exceedsTarget = (w > maxEdge && h > maxEdge) || (w.toLong() * h.toLong() > maxPixels)
    if (!exceedsGpu && !exceedsTarget) break
    sample *= 2
  }
  return sample
}
