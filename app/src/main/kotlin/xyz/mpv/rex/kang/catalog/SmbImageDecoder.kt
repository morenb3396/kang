package xyz.mpv.rex.kang.catalog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.repository.NetworkRepository
import java.io.ByteArrayOutputStream
import java.io.InputStream

private val imageDecoders = Semaphore(3)
private const val MAX_IMAGE_BYTES = 48 * 1024 * 1024
private const val GPU_SAFE_MAX_EDGE = 4096

internal suspend fun loadSmbImageBitmap(
  repository: NetworkRepository,
  connection: NetworkConnection,
  path: String,
  target: Int,
): Bitmap = withContext(Dispatchers.IO) {
  imageDecoders.withPermit {
    val bytes = readSmbBytesWithRetry(repository, connection, path)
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

private suspend fun readSmbBytesWithRetry(
  repository: NetworkRepository,
  connection: NetworkConnection,
  path: String,
): ByteArray {
  var lastError: Exception? = null
  repeat(2) { attempt ->
    try {
      return repository.openFile(connection, path).getOrThrow().use { stream ->
        readBoundedBytes(stream)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (e: Exception) {
      lastError = e
      if (attempt == 0) {
        runCatching { repository.connect(connection) }
      }
    }
  }
  throw lastError ?: IllegalStateException("无法读取图片")
}

private fun readBoundedBytes(stream: InputStream): ByteArray {
  val output = ByteArrayOutputStream(64 * 1024)
  val buffer = ByteArray(32 * 1024)
  var total = 0
  while (true) {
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
