package xyz.mpv.rex.kang.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import xyz.mpv.rex.domain.network.NetworkFile

fun interface RemoteDirectorySource {
  suspend fun list(path: String): List<NetworkFile>
}

/** Read-only, cancellable directory classifier. Results are committed only after a root completes. */
class CatalogScanner(
  private val catalogDao: CatalogDao,
) {
  private val mutableJob = MutableStateFlow(ScanJob())
  val job: StateFlow<ScanJob> = mutableJob.asStateFlow()
  private val paused = MutableStateFlow(false)

  fun pause() {
    paused.value = true
    mutableJob.value = mutableJob.value.copy(status = ScanStatus.PAUSED)
  }

  fun resume() {
    paused.value = false
    mutableJob.value = mutableJob.value.copy(status = ScanStatus.RUNNING)
  }

  suspend fun scan(root: ScanRoot, source: RemoteDirectorySource) {
    val generation = System.currentTimeMillis()
    val staged = mutableListOf<CatalogDirectory>()
    mutableJob.value = ScanJob(root = root, status = ScanStatus.RUNNING)
    try {
      visit(root, normalizeRemotePath(root.path), source, generation, staged)
      catalogDao.upsertAll(staged)
      catalogDao.markStaleFavoritesUnavailable(root.id, generation)
      catalogDao.removeStale(root.id, generation)
      mutableJob.value = mutableJob.value.copy(status = ScanStatus.COMPLETED, currentPath = "")
    } catch (cancelled: CancellationException) {
      mutableJob.value = mutableJob.value.copy(status = ScanStatus.CANCELLED)
      throw cancelled
    } catch (error: Throwable) {
      mutableJob.value = mutableJob.value.copy(
        status = ScanStatus.FAILED,
        error = error.message ?: error::class.java.simpleName,
      )
    }
  }

  private suspend fun visit(
    root: ScanRoot,
    path: String,
    source: RemoteDirectorySource,
    generation: Long,
    staged: MutableList<CatalogDirectory>,
  ): Totals {
    currentCoroutineContext().ensureActive()
    paused.first { !it }
    mutableJob.value = mutableJob.value.copy(
      status = ScanStatus.RUNNING,
      currentPath = path,
      visitedDirectories = mutableJob.value.visitedDirectories + 1,
    )

    val entries = source.list(path)
    val directImages = entries.count { !it.isDirectory && MediaKinds.isImage(it.name) }
    val directVideos = entries.count { !it.isDirectory && MediaKinds.isVideo(it.name) }
    var totals = Totals(directImages, directVideos)
    entries.asSequence().filter { it.isDirectory && !it.isHidden }.forEach { directory ->
      totals += visit(root, directory.path, source, generation, staged)
    }

    if (directImages + directVideos > 0) {
      val previous = catalogDao.byServer(root.serverId).firstOrNull {
        it.id == stableCatalogId(root.serverId, path)
      }
      staged += CatalogDirectory(
        id = stableCatalogId(root.serverId, path),
        rootId = root.id,
        serverId = root.serverId,
        path = path,
        displayName = path.substringAfterLast('/').ifBlank { root.displayName },
        type = when {
          totals.images > 0 && totals.videos > 0 -> CatalogType.MIXED
          totals.images > 0 -> CatalogType.IMAGES
          else -> CatalogType.VIDEOS
        },
        imageCount = totals.images,
        videoCount = totals.videos,
        favorite = previous?.favorite == true,
        availability = CatalogAvailability.AVAILABLE,
        lastSuccessfulScan = generation,
        generation = generation,
      )
      mutableJob.value = mutableJob.value.copy(
        discoveredDirectories = mutableJob.value.discoveredDirectories + 1,
      )
    }
    return totals
  }

  private data class Totals(val images: Int, val videos: Int) {
    operator fun plus(other: Totals) = Totals(images + other.images, videos + other.videos)
  }
}

object MediaKinds {
  private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
  private val videoExtensions = setOf("mp4", "mkv", "avi", "mov", "m4v", "webm", "ts", "m2ts", "flv", "wmv", "rmvb", "3gp")
  fun isImage(name: String) = name.substringAfterLast('.', "").lowercase() in imageExtensions
  fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() in videoExtensions
}

