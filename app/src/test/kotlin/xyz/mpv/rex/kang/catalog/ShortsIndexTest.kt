package xyz.mpv.rex.kang.catalog

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.NetworkProtocol

class ShortsIndexTest {
  private val root = ShortsIndexRoot(7, "短片", "nas:445/媒体")
  private val server = NetworkConnection(7, "NAS", NetworkProtocol.SMB, "nas", 445, path = "媒体")
  private val dao = MemoryDao()

  @Test
  fun `loading a saved index including an empty root never lists the share`() = runTest {
    val emptyRoot = root.copy(path = "空目录")
    dao.update(root, listOf(row("短片/视频.mp4")), emptySet())
    dao.update(emptyRoot, emptyList(), emptySet())

    val index = ShortsIndex(dao, mockk(), mockk())
    val restored = index.load(setOf(root, emptyRoot))

    assertEquals("短片/视频.mp4", restored.getValue(IndexedShortsRoot(root, true)).single().file.path)
    assertTrue(restored.getValue(IndexedShortsRoot(emptyRoot, true)).isEmpty())
  }

  @Test
  fun `old video index remains readable until images are installed`() = runTest {
    val video = row("短片/视频.mp4")
    val image = row("短片/图片.jpg")
    dao.seed(IndexedShortsRoot(root, false), video)
    val index = ShortsIndex(dao, mockk {
      coEvery { getConnectionById(root.serverId) } returns server
      coEvery { listFiles(server, root.path) } returns Result.success(
        listOf(video, image).map { NetworkFile(it.name, it.path, it.size, false) },
      )
    }, mockk())

    assertEquals(video.path, index.load(setOf(root)).getValue(IndexedShortsRoot(root, false)).single().file.path)
    index.scan(root)
    val restored = index.load(setOf(root)).getValue(IndexedShortsRoot(root, true))
    assertEquals(image.path, restored.single { it.isImage }.file.path)
    assertEquals(video.path, restored.single { !it.isImage }.file.path)
  }

  @Test
  fun `refresh replaces reachable files and retains previous files in unreadable directories`() = runTest {
    dao.update(root, listOf(row("短片/removed.mp4"), row("短片/子目录/保留.mp4")), emptySet())
    val index = ShortsIndex(dao, mockk {
      coEvery { getConnectionById(root.serverId) } returns server
      coEvery { listFiles(server, "短片") } returns Result.success(listOf(
        NetworkFile("added.mp4", "短片/added.mp4", 100, false),
        NetworkFile("子目录", "短片/子目录", 0, true),
        NetworkFile("cover.png", "短片/cover.png", 100, false),
      ))
      coEvery { listFiles(server, "短片/子目录") } returns Result.failure(IllegalStateException("Offline"))
    }, mockk())

    val result = index.scan(root)

    assertTrue(result.partial)
    assertEquals(setOf("短片/added.mp4", "短片/cover.png", "短片/子目录/保留.mp4"), result.media.map { it.file.path }.toSet())
    assertEquals(result.media.toSet(), index.load(setOf(root)).getValue(IndexedShortsRoot(root, true)).toSet())
  }

  @Test
  fun `editing the share or removing the root discards the old index`() = runTest {
    dao.update(root, listOf(row("短片/视频.mp4")), emptySet())
    val index = ShortsIndex(dao, mockk(), mockk())

    assertTrue(index.load(setOf(root.copy(share = "nas:445/新共享"))).isEmpty())
    assertTrue(index.load(setOf(root)).isEmpty())
    dao.update(root, emptyList(), emptySet())
    assertTrue(index.load(emptySet()).isEmpty())
    assertTrue(index.load(setOf(root)).isEmpty())
  }

  private fun row(path: String) = ShortsIndexMedia(7, root.path, path, path.substringAfterLast('/'), 100, 0, null)

  private class MemoryDao : ShortsIndexDao() {
    private val roots = mutableMapOf<Pair<Long, String>, IndexedShortsRoot>()
    private val media = mutableMapOf<Triple<Long, String, String>, ShortsIndexMedia>()

    suspend fun seed(root: IndexedShortsRoot, entry: ShortsIndexMedia) {
      upsertRoot(root)
      upsertMedia(listOf(entry))
    }

    override suspend fun indexedRoots() = roots.values.toList()

    override suspend fun indexedMedia() = media.values.toList()

    override fun observeAllMedia() = kotlinx.coroutines.flow.flowOf(media.values.toList())

    override suspend fun indexedMedia(serverId: Long, path: String) =
      media.values.filter { it.serverId == serverId && it.rootPath == path }

    override suspend fun deleteRoots(roots: List<IndexedShortsRoot>) {
      for ((root) in roots) {
        this.roots.remove(root.serverId to root.path)
        media.values.removeAll { it.serverId == root.serverId && it.rootPath == root.path }
      }
    }

    override suspend fun deleteMedia(media: List<ShortsIndexMedia>) {
      media.forEach { this.media.remove(Triple(it.serverId, it.rootPath, it.path)) }
    }

    override suspend fun upsertRoot(root: IndexedShortsRoot) {
      roots[root.root.serverId to root.root.path] = root
    }

    override suspend fun upsertMedia(media: List<ShortsIndexMedia>) {
      media.forEach { this.media[Triple(it.serverId, it.rootPath, it.path)] = it }
    }
  }
}
