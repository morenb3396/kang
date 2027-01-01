package xyz.mpv.rex.kang.catalog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.repository.NetworkRepository
import java.io.ByteArrayInputStream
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
import java.util.concurrent.atomic.AtomicReference

private const val MAX_IMAGE_BYTES = 48 * 1024 * 1024
private const val GPU_SAFE_MAX_EDGE = 4096
private const val EXIF_HEAD_BYTES = 64 * 1024
private const val EXIF_THUMB_MIN_EDGE = 160

internal suspend fun loadSmbImageBitmap(
  repository: NetworkRepository,
  connection: NetworkConnection,
  path: String,
  target: Int,
  pageToken: Long = KangThumbnailPriority.currentActiveToken(),
  tier: ThumbnailTier = ThumbnailTier.VISIBLE,
): Bitmap = withContext(Dispatchers.IO) {
  currentCoroutineContext().ensureActive()
  val activeStreamRef = AtomicReference<InputStream?>(null)
  KangThumbnailPriority.withForegroundLoad(
    pageToken = pageToken,
    tier = tier,
    onPreempt = { runCatching { activeStreamRef.getAndSet(null)?.close() } },
  ) {
    KangThumbnailPriority.imageDecodePool.withPermit(pageToken, tier) {
      currentCoroutineContext().ensureActive()
      val safeTarget = target.coerceIn(256, GPU_SAFE_MAX_EDGE)

      // Fast path for JPEG thumbnails: read only first 64 KiB and decode embedded EXIF thumbnail
      // (cuts network payload by 50x-150x on multi-megabyte photos!).
      if (safeTarget <= 600 && isJpegPath(path)) {
        val head = runCatching {
          repository.readFileHead(connection, path, EXIF_HEAD_BYTES).getOrNull()
        }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (head != null && head.isNotEmpty()) {
          tryDecodeExifThumbnail(head)?.let { return@withPermit it }
          // If the entire JPEG fit inside 64 KiB, decode it directly with zero second SMB round-trip!
          if (head.size < EXIF_HEAD_BYTES) {
            decodeScaledBitmapWithExif(head, safeTarget)?.let { return@withPermit it }
          }
        }
      }

      val bytes = readSmbBytesWithRetry(repository, connection, path, activeStreamRef)
      currentCoroutineContext().ensureActive()
      require(bytes.isNotEmpty()) { "图片文件为空" }

      decodeScaledBitmapWithExif(bytes, safeTarget) ?: error("图片解码失败")
    }
  }
}

private fun isJpegPath(path: String): Boolean {
  val ext = path.substringAfterLast('.', "").lowercase()
  return ext == "jpg" || ext == "jpeg"
}

private fun tryDecodeExifThumbnail(headBytes: ByteArray): Bitmap? {
  return runCatching {
    val exif = ExifInterface(ByteArrayInputStream(headBytes))
    val thumbBytes = exif.thumbnailBytes ?: return null
    val bmp = BitmapFactory.decodeByteArray(thumbBytes, 0, thumbBytes.size) ?: return null
    if (maxOf(bmp.width, bmp.height) < EXIF_THUMB_MIN_EDGE) {
      bmp.recycle()
      return null
    }
    applyExifOrientation(bmp, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
  }.getOrNull()
}

private fun decodeScaledBitmapWithExif(bytes: ByteArray, safeTarget: Int): Bitmap? {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
  require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法解析图片尺寸" }

  val sample = computeImageSampleSize(bounds.outWidth, bounds.outHeight, safeTarget)
  val options = BitmapFactory.Options().apply {
    inSampleSize = sample
    inPreferredConfig = Bitmap.Config.ARGB_8888
  }
  val decoded = try {
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
  } catch (_: OutOfMemoryError) {
    val fallback = BitmapFactory.Options().apply {
      inSampleSize = (sample * 2).coerceAtLeast(2)
      inPreferredConfig = Bitmap.Config.RGB_565
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, fallback)
  } ?: return null

  val orientation = runCatching {
    ExifInterface(ByteArrayInputStream(bytes))
      .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
  }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
  return applyExifOrientation(decoded, orientation)
}

private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
  val matrix = Matrix()
  when (orientation) {
    ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
    ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
    ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
    ExifInterface.ORIENTATION_TRANSPOSE -> {
      matrix.postRotate(90f)
      matrix.postScale(-1f, 1f)
    }
    ExifInterface.ORIENTATION_TRANSVERSE -> {
      matrix.postRotate(270f)
      matrix.postScale(-1f, 1f)
    }
    else -> return bitmap
  }
  return runCatching {
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    rotated
  }.getOrDefault(bitmap)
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
  activeStreamRef: AtomicReference<InputStream?>,
): ByteArray {
  var lastError: Exception? = null
  repeat(2) { attempt ->
    currentCoroutineContext().ensureActive()
    try {
      val opened = repository.openFile(connection, path).getOrThrow()
      activeStreamRef.set(opened)
      return try {
        opened.use { stream ->
          readBoundedBytes(stream)
        }
      } finally {
        activeStreamRef.compareAndSet(opened, null)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (e: Exception) {
      currentCoroutineContext().ensureActive()
      lastError = e
      if (attempt == 0) {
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
