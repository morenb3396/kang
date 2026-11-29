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

  private fun media(name: String) = ShortsMedia(1, NetworkFile(name, "test/$name", 100, false))
}
