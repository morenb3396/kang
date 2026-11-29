package xyz.mpv.rex.kang.catalog

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.repository.NetworkRepository

private val imageDecoders = Semaphore(3)

internal suspend fun loadSmbImageBitmap(
  repository: NetworkRepository,
  connection: NetworkConnection,
  path: String,
  target: Int,
): android.graphics.Bitmap = withContext(Dispatchers.IO) {
  imageDecoders.withPermit {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    repository.openFile(connection, path).getOrThrow().use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0)
    var sample = 1
    while (bounds.outWidth / sample > target || bounds.outHeight / sample > target) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    requireNotNull(repository.openFile(connection, path).getOrThrow().use { BitmapFactory.decodeStream(it, null, options) })
  }
}

