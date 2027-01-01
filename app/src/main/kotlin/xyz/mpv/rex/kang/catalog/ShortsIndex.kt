package xyz.mpv.rex.kang.catalog

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.repository.NetworkRepository

internal fun PreferenceStore.shortsRoots(serverId: Long) = getStringSet("kang_shorts_roots_$serverId")

data class ShortsIndexRoot(val serverId: Long, val path: String, val share: String)

@Entity(
  tableName = "kang_shorts_index_roots",
  primaryKeys = ["serverId", "path"],
  foreignKeys = [ForeignKey(
    entity = NetworkConnection::class,
    parentColumns = ["id"],
    childColumns = ["serverId"],
    onDelete = ForeignKey.CASCADE,
  )],
)
data class IndexedShortsRoot(
  @Embedded val root: ShortsIndexRoot,
  @ColumnInfo(defaultValue = "0") val includesImages: Boolean,
)

@Entity(
  tableName = "kang_shorts_index_videos",
  primaryKeys = ["serverId", "rootPath", "path"],
  foreignKeys = [ForeignKey(
    entity = IndexedShortsRoot::class,
    parentColumns = ["serverId", "path"],
    childColumns = ["serverId", "rootPath"],
    onDelete = ForeignKey.CASCADE,
  )],
)
data class ShortsIndexMedia(
  val serverId: Long,
  val rootPath: String,
  val path: String,
  val name: String,
  val size: Long,
  val lastModified: Long,
  val mimeType: String?,
)

@Dao
abstract class ShortsIndexDao {
  @Query("SELECT * FROM kang_shorts_index_roots")
  protected abstract suspend fun indexedRoots(): List<IndexedShortsRoot>

  @Query("SELECT * FROM kang_shorts_index_videos")
  protected abstract suspend fun indexedMedia(): List<ShortsIndexMedia>

  @Query("SELECT * FROM kang_shorts_index_videos")
  abstract fun observeAllMedia(): Flow<List<ShortsIndexMedia>>

  @Query("SELECT * FROM kang_shorts_index_videos WHERE serverId = :serverId AND rootPath = :path")
  protected abstract suspend fun indexedMedia(serverId: Long, path: String): List<ShortsIndexMedia>

  @Delete
  protected abstract suspend fun deleteRoots(roots: List<IndexedShortsRoot>)

  @Delete
  protected abstract suspend fun deleteMedia(media: List<ShortsIndexMedia>)

  @Upsert
  protected abstract suspend fun upsertRoot(root: IndexedShortsRoot)

  @Upsert
  protected abstract suspend fun upsertMedia(media: List<ShortsIndexMedia>)

  @Transaction
  open suspend fun load(roots: Set<ShortsIndexRoot>): Map<IndexedShortsRoot, List<ShortsIndexMedia>> {
    val (saved, obsolete) = indexedRoots().partition { it.root in roots }
    if (obsolete.isNotEmpty()) deleteRoots(obsolete)
    val media = indexedMedia().groupBy { it.serverId to it.rootPath }
    return saved.associateWith { media[it.root.serverId to it.root.path].orEmpty() }
  }

  @Transaction
  open suspend fun update(
    root: ShortsIndexRoot,
    media: List<ShortsIndexMedia>,
    unreadableDirectories: Set<String>,
  ): List<ShortsIndexMedia> {
    val previous = indexedMedia(root.serverId, root.path).associateBy { it.path }
    val retained = previous.values.filter { entry ->
      unreadableDirectories.any { entry.path.startsWith("$it/") }
    }
    val current = (retained + media).associateBy { it.path }
    upsertRoot(IndexedShortsRoot(root, includesImages = true))
    val removed = previous.filterKeys { it !in current }.values.toList()
    if (removed.isNotEmpty()) deleteMedia(removed)
    val changed = media.filter { previous[it.path] != it }
    if (changed.isNotEmpty()) upsertMedia(changed)
    return current.values.toList()
  }
}

internal data class ShortsMedia(val serverId: Long, val file: NetworkFile) {
  val reference get() = SmbMediaReference(serverId, file.path)
  val isImage get() = MediaKinds.isImage(file.name)
}

internal data class ShortsIndexScan(val media: List<ShortsMedia>, val partial: Boolean)

internal class ShortsIndex(
  private val dao: ShortsIndexDao,
  private val repository: NetworkRepository,
  private val prefs: PreferenceStore,
) {
  @OptIn(ExperimentalCoroutinesApi::class)
  fun roots(): Flow<Set<ShortsIndexRoot>> = repository.getAllConnections()
    .map { connections -> connections.filter { it.protocol == NetworkProtocol.SMB }.associate { it.id to it.shortsShare() } }
    .distinctUntilChanged()
    .flatMapLatest { servers ->
      val roots = servers.map { (id, share) ->
        prefs.shortsRoots(id).changes().map { paths ->
          paths.map { ShortsIndexRoot(id, normalizeRemotePath(it), share) }
        }
      }
      if (roots.isEmpty()) flowOf(emptySet()) else combine(roots) { it.flatMap { paths -> paths }.toSet() }
    }
    .distinctUntilChanged()

  suspend fun load(roots: Set<ShortsIndexRoot>): Map<IndexedShortsRoot, List<ShortsMedia>> =
    dao.load(roots).mapValues { (_, media) -> media.map { it.toShortsMedia() } }

  suspend fun scan(root: ShortsIndexRoot): ShortsIndexScan {
    val server = repository.getConnectionById(root.serverId)
      ?.takeIf { it.protocol == NetworkProtocol.SMB && it.shortsShare() == root.share }
      ?: error("Shorts source changed")
    val pending = ArrayDeque(listOf(root.path))
    val visited = mutableSetOf<String>()
    val media = linkedMapOf<String, ShortsIndexMedia>()
    val unreadable = mutableSetOf<String>()
    while (pending.isNotEmpty()) {
      currentCoroutineContext().ensureActive()
      KangThumbnailPriority.yieldForForegroundLoads()
      val path = pending.removeLast()
      if (!visited.add(path)) continue
      val entries = repository.listFiles(server, path.ifEmpty { "/" }).getOrElse { error ->
        if (error is CancellationException || path == root.path) throw error
        unreadable.add(path)
        continue
      }
      for (entry in entries) {
        val normalized = normalizeRemotePath(entry.path)
        if (entry.isDirectory) {
          if (entry.name != "." && entry.name != "..") pending.addLast(normalized)
        } else if (MediaKinds.isVideo(entry.name) || MediaKinds.isImage(entry.name)) {
          media[normalized] = ShortsIndexMedia(root.serverId, root.path, normalized, entry.name, entry.size, entry.lastModified, entry.mimeType)
        }
      }
    }
    currentCoroutineContext().ensureActive()
    val indexed = dao.update(root, media.values.toList(), unreadable)
    return ShortsIndexScan(indexed.map { it.toShortsMedia() }, partial = unreadable.isNotEmpty())
  }

  private fun NetworkConnection.shortsShare() = "${host.lowercase()}:$port/$smbShareName"

  private fun ShortsIndexMedia.toShortsMedia() = ShortsMedia(serverId, NetworkFile(name, path, size, false, lastModified, mimeType))
}
