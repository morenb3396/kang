package xyz.mpv.rex.kang.catalog

/**
 * Natural numeric path comparator so numbered comic/manga files sort as
 * `1.jpg, 2.jpg, ..., 10.jpg, ..., 100.jpg` rather than `1, 10, 100, 2`.
 */
internal val naturalPathComparator: Comparator<String> = Comparator { left, right ->
  compareNaturalPaths(left, right)
}

internal fun compareNaturalPaths(a: String, b: String): Int {
  val aParts = a.split('/')
  val bParts = b.split('/')
  val count = minOf(aParts.size, bParts.size)
  for (i in 0 until count) {
    val cmp = compareNaturalSegment(aParts[i], bParts[i])
    if (cmp != 0) return cmp
  }
  return aParts.size.compareTo(bParts.size)
}

internal fun compareNaturalSegment(a: String, b: String): Int {
  var i = 0
  var j = 0
  while (i < a.length && j < b.length) {
    val ca = a[i]
    val cb = b[j]
    if (ca.isDigit() && cb.isDigit()) {
      val aStart = i
      while (i < a.length && a[i].isDigit()) i++
      val bStart = j
      while (j < b.length && b[j].isDigit()) j++

      val aNum = a.substring(aStart, i)
      val bNum = b.substring(bStart, j)
      val aTrim = aNum.trimStart('0')
      val bTrim = bNum.trimStart('0')

      if (aTrim.length != bTrim.length) return aTrim.length.compareTo(bTrim.length)
      val valCmp = aTrim.compareTo(bTrim)
      if (valCmp != 0) return valCmp
      // Tie-break same numeric value by fewer leading zeros (e.g. "1" before "01") or raw length.
      if (aNum.length != bNum.length) return aNum.length.compareTo(bNum.length)
    } else {
      val la = ca.lowercaseChar()
      val lb = cb.lowercaseChar()
      if (la != lb) return la.compareTo(lb)
      i++
      j++
    }
  }
  return (a.length - i).compareTo(b.length - j)
}

/**
 * Removes export-generated `*_thumb.*` duplicates only when a corresponding non-thumb original
 * exists in the same directory, preserving numbered manga folders without duplicate thumbnails.
 */
internal fun filterDuplicateThumbnails(paths: List<String>): List<String> {
  if (paths.size <= 1) return paths
  val nonThumbStems = HashSet<String>(paths.size)
  for (path in paths) {
    val stem = stemWithoutExtension(path)
    if (!stem.endsWith("_thumb", ignoreCase = true) && !stem.endsWith("-thumb", ignoreCase = true)) {
      nonThumbStems.add(stem.lowercase())
    }
  }
  if (nonThumbStems.isEmpty()) return paths
  return paths.filterNot { path ->
    val stem = stemWithoutExtension(path)
    val stripped = when {
      stem.endsWith("_thumb", ignoreCase = true) -> stem.dropLast(6)
      stem.endsWith("-thumb", ignoreCase = true) -> stem.dropLast(6)
      else -> null
    }
    stripped != null && stripped.lowercase() in nonThumbStems
  }
}

private fun stemWithoutExtension(path: String): String {
  val slash = path.lastIndexOf('/')
  val dot = path.lastIndexOf('.')
  return if (dot > slash) path.substring(0, dot) else path
}
