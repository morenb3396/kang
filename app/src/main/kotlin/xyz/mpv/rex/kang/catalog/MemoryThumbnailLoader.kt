package xyz.mpv.rex.kang.catalog

import android.graphics.Bitmap
import android.util.LruCache

/** Session-only thumbnail cache. It never opens or writes a disk file. */
class MemoryThumbnailLoader(maxBytes: Int = defaultSize()) {
  private val cache = object : LruCache<String, Bitmap>(maxBytes) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
  }

  fun get(key: String): Bitmap? = cache.get(key)
  fun put(key: String, bitmap: Bitmap) { cache.put(key, bitmap) }
  fun clear() = cache.evictAll()

  companion object {
    private fun defaultSize() = (Runtime.getRuntime().maxMemory() / 16L).coerceAtMost(32L * 1024 * 1024).toInt()
  }
}
