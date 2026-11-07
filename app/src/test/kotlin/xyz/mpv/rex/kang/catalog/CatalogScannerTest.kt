package xyz.mpv.rex.kang.catalog

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.domain.network.NetworkFile

class CatalogScannerTest {
  private val dao = mockk<CatalogDao>(relaxed = true)

  @Test
  fun `recursively classifies content directories without adding grouping parents`() = runTest {
    coEvery { dao.byServer(7) } returns emptyList()
    val tree = mapOf(
      "" to listOf(dir("group", "group")),
      "group" to listOf(dir("photos", "group/photos"), dir("clips", "group/clips"), dir("mixed", "group/mixed")),
      "group/photos" to listOf(file("a.jpg", "group/photos/a.jpg"), file("note.txt", "group/photos/note.txt")),
      "group/clips" to listOf(file("a.mkv", "group/clips/a.mkv"), file("a.srt", "group/clips/a.srt")),
      "group/mixed" to listOf(file("cover.webp", "group/mixed/cover.webp"), dir("child", "group/mixed/child")),
      "group/mixed/child" to listOf(file("movie.mp4", "group/mixed/child/movie.mp4")),
    )
    val scanner = CatalogScanner(dao)
    val captured = slot<List<CatalogDirectory>>()
    coEvery { dao.upsertAll(capture(captured)) } returns Unit

    scanner.scan(
      ScanRoot("7:root", 7, "", "测试库"),
      RemoteDirectorySource { tree[it].orEmpty() },
    )

    assertEquals(4, captured.captured.size)
    assertEquals(CatalogType.IMAGES, captured.captured.single { it.path == "group/photos" }.type)
    assertEquals(CatalogType.VIDEOS, captured.captured.single { it.path == "group/clips" }.type)
    assertEquals(CatalogType.MIXED, captured.captured.single { it.path == "group/mixed" }.type)
    assertTrue(captured.captured.none { it.path == "group" || it.path.isEmpty() })
    assertEquals(ScanStatus.COMPLETED, scanner.job.value.status)
  }

  @Test
  fun `cancellation never commits a partial generation`() = runTest {
    val scanner = CatalogScanner(dao)
    val source = RemoteDirectorySource { throw CancellationException("stop") }

    runCatching { scanner.scan(ScanRoot("1:root", 1, "", "root"), source) }

    coVerify(exactly = 0) { dao.upsertAll(any()) }
    assertEquals(ScanStatus.CANCELLED, scanner.job.value.status)
  }

  private fun dir(name: String, path: String) = NetworkFile(name, path, 0, true)
  private fun file(name: String, path: String) = NetworkFile(name, path, 1, false)
}
