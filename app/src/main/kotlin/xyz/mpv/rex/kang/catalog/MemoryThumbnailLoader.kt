package xyz.mpv.rex.kang.catalog

import android.graphics.Bitmap
import android.util.LruCache
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-RAM LRU thumbnail cache with in-memory folder-cover path memoization (zero disk writes).
 * Preserves full API compatibility with legacy callers while freeing any stale on-disk WebP cache
 * so Kang consumes zero extra phone storage.
 */
class MemoryThumbnailLoader(
  maxBytes: Int = defaultSize(),
  private val diskCacheDir: File? = null,
  @Suppress("UNUSED_PARAMETER") maxDiskBytes: Long = DEFAULT_DISK_BYTES,
) {
  private val cache = object : LruCache<String, Bitmap>(maxBytes) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
  }

  // Maps "serverId|folderPath" -> resolved cover image/video path in RAM so scrolling skips repeated SMB BFS.
  private val resolvedCoverPaths = ConcurrentHashMap<String, String>()

  init {
    // Reclaim any legacy on-disk thumbnail cache files once without writing anything new to disk.
    diskCacheDir?.let { dir ->
      runCatching {
        if (dir.isDirectory) {
          dir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".webp") || file.name.endsWith(".tmp") || file.name == COVER_MAP_FILE)) {
              file.delete()
            }
          }
        }
      }
    }
  }

  /** Fast synchronous L1 RAM lookup (safe to call on UI thread during composition). */
  fun get(key: String): Bitmap? = cache.get(key)

  /** Pure-RAM lookup (kept suspend for caller compatibility; zero disk I/O). */
  suspend fun getOrLoadFromDisk(key: String): Bitmap? = cache.get(key)

  fun put(key: String, bitmap: Bitmap) {
    cache.put(key, bitmap)
  }

  /** Stores [bitmap] strictly in RAM (zero disk writes). */
  suspend fun putAndPersist(key: String, bitmap: Bitmap) {
    cache.put(key, bitmap)
  }

  fun getResolvedCoverPath(folderKey: String): String? = resolvedCoverPaths[folderKey]

  fun putResolvedCoverPath(folderKey: String, coverPath: String) {
    if (folderKey.isBlank() || coverPath.isBlank()) return
    resolvedCoverPaths[folderKey] = coverPath
  }

  fun removeResolvedCoverPath(folderKey: String) {
    resolvedCoverPaths.remove(folderKey)
  }

  fun clear() {
    cache.evictAll()
    resolvedCoverPaths.clear()
  }

  companion object {
    private const val DEFAULT_DISK_BYTES = 0L
    private const val COVER_MAP_FILE = "cover_map_v1.tsv"

    // Pure-RAM budget: 1/8 of heap capped at 64 MiB for instant cover scrolling without disk writes.
    private fun defaultSize() = (Runtime.getRuntime().maxMemory() / 8L).coerceAtMost(64L * 1024 * 1024).toInt()
  }
}
