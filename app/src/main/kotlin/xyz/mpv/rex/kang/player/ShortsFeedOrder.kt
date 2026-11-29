package xyz.mpv.rex.kang.player

import kotlin.random.Random
import xyz.mpv.rex.kang.catalog.ShortsMedia

internal data class ShortsPage(val media: ShortsMedia, val cycle: Int = 0) {
  val key get() = "$cycle:${media.serverId}:${media.file.path}"
}

private const val MIXED_GROUP_SIZE = 10
private const val IMAGES_PER_GROUP = 3

/** Give each complete group a fixed mix, with randomized positions within the group. */
internal fun mixShortsPages(media: List<ShortsMedia>, random: Random): List<ShortsPage> {
  val (images, videos) = media.partition { it.isImage }
  if (media.size < MIXED_GROUP_SIZE || images.isEmpty() || videos.isEmpty()) {
    return media.map { ShortsPage(it) }
  }

  val imageSlots = MutableList(MIXED_GROUP_SIZE) { it < IMAGES_PER_GROUP }
  var imagePosition = 0
  var videoPosition = 0
  return buildList {
    while (imagePosition < images.size || videoPosition < videos.size) {
      imageSlots.shuffle(random)
      for (isImage in imageSlots) {
        val pool = if (isImage) images else videos
        val position = if (isImage) imagePosition++ else videoPosition++
        add(ShortsPage(pool[position % pool.size], cycle = position / pool.size))
        if (imagePosition >= images.size && videoPosition >= videos.size) break
      }
    }
  }
}
