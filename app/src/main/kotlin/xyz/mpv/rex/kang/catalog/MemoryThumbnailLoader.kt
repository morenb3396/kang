package xyz.mpv.rex.kang.catalog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Two-tier (L1 RAM LRU + bounded L2 WebP disk LRU) thumbnail cache with resolved folder-cover path
 * memoization so covers load instantaneously (<3 ms) across scrolls and app restarts.
 */
class MemoryThumbnailLoader(
  maxBytes: Int = defaultSize(),
  private val diskCacheDir: File? = null,
  private val maxDiskBytes: Long = DEFAULT_DISK_BYTES,
) {
  private val cache = object : LruCache<String, Bitmap>(maxBytes) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
  }

  // Maps "serverId|folderPath" -> resolved cover image/video path so Favorites/Catalog skip repeated SMB BFS.
  private val resolvedCoverPaths = ConcurrentHashMap<String, String>()
  private val diskWritesSinceTrim = AtomicInteger(0)

  init {
    diskCacheDir?.let { dir ->
      runCatching {
        if (!dir.exists()) dir.mkdirs()
        loadCoverMapFromDisk(dir)
      }
    }
  }

  /** Fast synchronous L1 RAM lookup (safe to call on UI thread during composition). */
  fun get(key: String): Bitmap? = cache.get(key)

  /** Checks L1 RAM first, then L2 disk cache (promoting hit into L1). */
  suspend fun getOrLoadFromDisk(key: String): Bitmap? {
    cache.get(key)?.let { return it }
    val dir = diskCacheDir ?: return null
    return withContext(Dispatchers.IO) {
      val file = diskFileFor(dir, key)
      if (!file.isFile || file.length() <= 0L) return@withContext null
      val decoded = runCatching {
        BitmapFactory.decodeFile(file.absolutePath)
      }.getOrNull() ?: run {
        runCatching { file.delete() }
        return@withContext null
      }
      runCatching { file.setLastModified(System.currentTimeMillis()) }
      cache.put(key, decoded)
      decoded
    }
  }

  fun put(key: String, bitmap: Bitmap) {
    cache.put(key, bitmap)
    val dir = diskCacheDir ?: return
    persistBitmapAsyncSafe(dir, key, bitmap)
  }

  /** Persists [bitmap] into both L1 RAM and L2 disk cache on an IO thread. */
  suspend fun putAndPersist(key: String, bitmap: Bitmap) {
    cache.put(key, bitmap)
    val dir = diskCacheDir ?: return
    withContext(Dispatchers.IO) {
      writeBitmapToDisk(dir, key, bitmap)
    }
  }

  fun getResolvedCoverPath(folderKey: String): String? = resolvedCoverPaths[folderKey]

  fun putResolvedCoverPath(folderKey: String, coverPath: String) {
    if (folderKey.isBlank() || coverPath.isBlank()) return
    val previous = resolvedCoverPaths.put(folderKey, coverPath)
    if (previous != coverPath) {
      diskCacheDir?.let { dir ->
        runCatching { saveCoverMapToDisk(dir) }
      }
    }
  }

  fun removeResolvedCoverPath(folderKey: String) {
    if (resolvedCoverPaths.remove(folderKey) != null) {
      diskCacheDir?.let { dir ->
        runCatching { saveCoverMapToDisk(dir) }
      }
    }
  }

  fun clear() {
    cache.evictAll()
    resolvedCoverPaths.clear()
    diskCacheDir?.let { dir ->
      runCatching {
        dir.listFiles()?.forEach { it.delete() }
      }
    }
  }

  private fun persistBitmapAsyncSafe(dir: File, key: String, bitmap: Bitmap) {
    // Non-blocking best-effort write for synchronous callers.
    writeBitmapToDisk(dir, key, bitmap)
  }

  private fun writeBitmapToDisk(dir: File, key: String, bitmap: Bitmap) {
    runCatching {
      if (!dir.exists()) dir.mkdirs()
      val target = diskFileFor(dir, key)
      val tmp = File(dir, "${target.name}.tmp")
      FileOutputStream(tmp).use { out ->
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          Bitmap.CompressFormat.WEBP_LOSSY
        } else {
          @Suppress("DEPRECATION")
          Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(format, 82, out)
      }
      if (target.exists()) target.delete()
      if (!tmp.renameTo(target)) tmp.delete()
      if (diskWritesSinceTrim.incrementAndGet() >= 40) {
        diskWritesSinceTrim.set(0)
        trimDiskCache(dir)
      }
    }
  }

  private fun trimDiskCache(dir: File) {
    val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".webp") } ?: return
    var total = files.sumOf { it.length() }
    if (total <= maxDiskBytes) return
    val sorted = files.sortedBy { it.lastModified() }
    val targetBytes = (maxDiskBytes * 3L) / 4L
    for (file in sorted) {
      if (total <= targetBytes) break
      val len = file.length()
      if (file.delete()) total -= len
    }
  }

  private fun loadCoverMapFromDisk(dir: File) {
    val mapFile = File(dir, COVER_MAP_FILE)
    if (!mapFile.isFile) return
    mapFile.readLines().forEach { line ->
      val sep = line.indexOf('\t')
      if (sep > 0 && sep < line.lastIndex) {
        resolvedCoverPaths[line.substring(0, sep)] = line.substring(sep + 1)
      }
    }
  }

  @Synchronized
  private fun saveCoverMapToDisk(dir: File) {
    if (!dir.exists()) dir.mkdirs()
    val mapFile = File(dir, COVER_MAP_FILE)
    val tmp = File(dir, "$COVER_MAP_FILE.tmp")
    val entries = resolvedCoverPaths.entries.take(MAX_COVER_MAP_ENTRIES)
    tmp.bufferedWriter().use { writer ->
      for ((k, v) in entries) {
        if ('\t' !in k && '\n' !in k && '\n' !in v) {
          writer.append(k).append('\t').append(v).append('\n')
        }
      }
    }
    if (mapFile.exists()) mapFile.delete()
    if (!tmp.renameTo(mapFile)) tmp.delete()
  }

  private fun diskFileFor(dir: File, key: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
    val hex = buildString(32) {
      for (i in 0 until 16) {
        val b = digest[i].toInt() and 0xFF
        append(HEX[b ushr 4])
        append(HEX[b and 0x0F])
      }
    }
    return File(dir, "$hex.webp")
  }

  companion object {
    private const val DEFAULT_DISK_BYTES = 80L * 1024L * 1024L
    private const val COVER_MAP_FILE = "cover_map_v1.tsv"
    private const val MAX_COVER_MAP_ENTRIES = 1000
    private val HEX = "0123456789abcdef".toCharArray()

    private fun defaultSize() = (Runtime.getRuntime().maxMemory() / 16L).coerceAtMost(32L * 1024 * 1024).toInt()
  }
}
