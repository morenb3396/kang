package xyz.mpv.rex.kang.player

import kotlin.math.ln
import kotlin.random.Random
import xyz.mpv.rex.kang.catalog.ShortsMedia
import xyz.mpv.rex.kang.catalog.normalizeRemotePath

internal data class ShortsPage(val media: ShortsMedia, val cycle: Int = 0) {
  val key get() = "$cycle:${media.serverId}:${media.file.path}"
}

private const val MIXED_GROUP_SIZE = 10
private const val IMAGES_PER_GROUP = 3

/**
 * Dynamically re-weights media across parent folders so giant folders (e.g. 500 videos) do not
 * monopolize Shorts playback over smaller folders (e.g. 5 videos).
 *
 * At every draw step, each non-empty folder's dynamic weight combines:
 * - Sub-linear size factor (`1 + 0.45 * ln(remaining)`), compressing 100x folder disparity to ~2x.
 * - Dynamic exposure decay (`1 / (1 + picked * 0.85)`), lowering a folder's weight each time it appears.
 * - Recency anti-streak cooldown (`0.04x` for immediate repeat, `0.30x` for 2-back repeat).
 */
internal fun balanceShortsByFolder(
  media: List<ShortsMedia>,
  random: Random,
): List<ShortsMedia> {
  if (media.size <= 1) return media

  class FolderBucket(
    val key: String,
    val items: MutableList<ShortsMedia>,
    var picked: Int = 0,
  )

  val grouped = LinkedHashMap<String, MutableList<ShortsMedia>>()
  for (item in media) {
    val normalized = normalizeRemotePath(item.file.path)
    val parent = normalized.substringBeforeLast('/', "")
    val folderKey = "${item.serverId}|$parent"
    grouped.getOrPut(folderKey) { ArrayList() }.add(item)
  }

  if (grouped.size <= 1) {
    return media.shuffled(random)
  }

  val activeBuckets = grouped.entries.map { (key, list) ->
    list.shuffle(random)
    FolderBucket(key, list)
  }.toMutableList()

  val result = ArrayList<ShortsMedia>(media.size)
  var lastFolderKey: String? = null
  var secondLastFolderKey: String? = null

  while (activeBuckets.isNotEmpty()) {
    if (activeBuckets.size == 1) {
      val remaining = activeBuckets.first().items
      while (remaining.isNotEmpty()) {
        result.add(remaining.removeAt(remaining.lastIndex))
      }
      break
    }

    var totalWeight = 0.0
    val weights = DoubleArray(activeBuckets.size)
    for (i in activeBuckets.indices) {
      val bucket = activeBuckets[i]
      val sizeFactor = 1.0 + 0.45 * ln(bucket.items.size.toDouble().coerceAtLeast(1.0))
      val exposureDecay = 1.0 / (1.0 + bucket.picked * 0.85)
      val recencyFactor = when (bucket.key) {
        lastFolderKey -> 0.04
        secondLastFolderKey -> 0.30
        else -> 1.0
      }
      val w = (sizeFactor * exposureDecay * recencyFactor).coerceAtLeast(1e-6)
      weights[i] = w
      totalWeight += w
    }

    var roll = random.nextDouble() * totalWeight
    var chosenIndex = activeBuckets.lastIndex
    for (i in weights.indices) {
      roll -= weights[i]
      if (roll <= 0.0) {
        chosenIndex = i
        break
      }
    }

    val chosen = activeBuckets[chosenIndex]
    result.add(chosen.items.removeAt(chosen.items.lastIndex))
    chosen.picked++
    secondLastFolderKey = lastFolderKey
    lastFolderKey = chosen.key

    if (chosen.items.isEmpty()) {
      activeBuckets.removeAt(chosenIndex)
    }
  }

  return result
}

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
