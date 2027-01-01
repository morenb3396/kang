package xyz.mpv.rex.kang.player

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.kang.catalog.ShortsMedia

class ShortsFeedOrderTest {
  @Test
  fun `a large photo library mixes three images into each complete group with varied positions`() {
    val photos = List(34_132) { media("$it.jpg") }
    val videos = List(946) { media("$it.mp4") }

    val pages = mixShortsPages(photos + videos, Random(12))
    val groups = pages.chunked(10)

    assertEquals(pages.size, pages.map { it.key }.toSet().size)
    assertTrue(groups.dropLast(1).all { group -> group.count { it.media.isImage } == 3 })
    assertTrue(groups.take(12).map { group -> group.map { it.media.isImage } }.distinct().size > 1)
    assertEquals(photos, pages.filter { it.media.isImage }.map { it.media })
    val videoPages = pages.filterNot { it.media.isImage }
    assertEquals(videos, videoPages.take(videos.size).map { it.media })
    assertEquals(ShortsPage(videos.first(), cycle = 1), videoPages[videos.size])
  }

  @Test
  fun `one type is kept in its shuffled order without repetitions`() {
    val videos = List(21) { media("${20 - it}.mp4") }

    assertEquals(videos.map { ShortsPage(it) }, mixShortsPages(videos, Random(12)))
    assertTrue(mixShortsPages(emptyList(), Random(12)).isEmpty())
  }

  @Test
  fun `a collection smaller than a full group is shown once`() {
    val photos = listOf(media("a.jpg"))
    val videos = listOf(media("b.mp4"), media("a.mp4"))

    assertEquals((videos + photos).map { ShortsPage(it) }, mixShortsPages(videos + photos, Random(12)))
  }

  @Test
  fun `rebuilding a mixed feed with the same seed keeps its order`() {
    val media = List(22) { media("$it.mp4") } + listOf(media("a.jpg"))
    val pages = mixShortsPages(media, Random(12))

    assertEquals(pages, mixShortsPages(media, Random(12)))
    assertEquals(media.filterNot { it.isImage }, pages.filterNot { it.media.isImage }.map { it.media })
  }

  @Test
  fun `dynamic folder weighting prevents a giant folder from monopolizing early shorts`() {
    val giant = List(300) { folderMedia("giant", "v$it.mp4") }
    val smallA = List(8) { folderMedia("smallA", "a$it.mp4") }
    val smallB = List(8) { folderMedia("smallB", "b$it.mp4") }
    val smallC = List(8) { folderMedia("smallC", "c$it.mp4") }
    val all = giant + smallA + smallB + smallC

    val ordered = balanceShortsByFolder(all, Random(42))

    // Every single item must be preserved once with zero drops or duplicates.
    assertEquals(all.size, ordered.size)
    assertEquals(all.map { it.reference }.toSet(), ordered.map { it.reference }.toSet())

    // Without dynamic weighting, giant folder (92.6% of total) would take ~22 of the first 24 slots.
    // With dynamic weighting + exposure decay, small folders get strong early representation.
    val first24 = ordered.take(24)
    val giantCount = first24.count { it.file.path.startsWith("giant/") }
    val smallFoldersSeen = first24.map { it.file.path.substringBefore('/') }.toSet() - "giant"
    assertTrue("Expected giant folder <= 12 of first 24, got $giantCount", giantCount <= 12)
    assertEquals(setOf("smallA", "smallB", "smallC"), smallFoldersSeen)
  }

  @Test
  fun `dynamic folder weighting suppresses immediate same-folder streaks while alternatives exist`() {
    val folders = (1..4).flatMap { f -> List(15) { i -> folderMedia("dir$f", "v$i.mp4") } }
    val ordered = balanceShortsByFolder(folders, Random(7))

    val first40Folders = ordered.take(40).map { it.file.path.substringBefore('/') }
    val immediateRepeats = first40Folders.zipWithNext().count { (a, b) -> a == b }
    assertTrue("Expected very few immediate repeats, got $immediateRepeats", immediateRepeats <= 3)
  }

  private fun media(name: String) = ShortsMedia(1, NetworkFile(name, "test/$name", 100, false))

  private fun folderMedia(folder: String, name: String) =
    ShortsMedia(1, NetworkFile(name, "$folder/$name", 100, false))
}
