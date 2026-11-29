package xyz.mpv.rex.kang.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class NaturalImageSortTest {
  @Test
  fun sortsNumberedMangaPagesInHumanOrder() {
    val shuffled = listOf(
      "/漫画/100.jpg",
      "/漫画/2.jpg",
      "/漫画/10.jpg",
      "/漫画/1.jpg",
      "/漫画/11.jpg",
      "/漫画/9.jpg",
      "/漫画/20.jpg",
    )
    assertEquals(
      listOf(
        "/漫画/1.jpg",
        "/漫画/2.jpg",
        "/漫画/9.jpg",
        "/漫画/10.jpg",
        "/漫画/11.jpg",
        "/漫画/20.jpg",
        "/漫画/100.jpg",
      ),
      shuffled.sortedWith(naturalPathComparator),
    )
  }

  @Test
  fun sortsZeroPaddedAndChapterFoldersNaturally() {
    val input = listOf(
      "/作品/第10话/002.png",
      "/作品/第2话/10.png",
      "/作品/第2话/1.png",
      "/作品/第1话/01.png",
      "/作品/第10话/001.png",
    )
    assertEquals(
      listOf(
        "/作品/第1话/01.png",
        "/作品/第2话/1.png",
        "/作品/第2话/10.png",
        "/作品/第10话/001.png",
        "/作品/第10话/002.png",
      ),
      input.sortedWith(naturalPathComparator),
    )
  }

  @Test
  fun filtersOnlyThumbDuplicatesWhenOriginalExists() {
    val input = listOf(
      "/相册/1.jpg",
      "/相册/1_thumb.jpg",
      "/相册/2.png",
      "/相册/orphan_thumb.jpg",
    )
    assertEquals(
      listOf(
        "/相册/1.jpg",
        "/相册/2.png",
        "/相册/orphan_thumb.jpg",
      ),
      filterDuplicateThumbnails(input),
    )
  }
}
