package xyz.mpv.rex.kang.catalog

import android.net.Uri
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore

internal fun PreferenceStore.kangFilterVideoCovers(): Preference<Boolean> =
  getBoolean("kang_filter_video_covers_v1", true)

internal fun PreferenceStore.kangHiddenMedia(): Preference<Set<String>> =
  getStringSet("kang_hidden_media_v1")

internal fun PreferenceStore.kangHiddenFolders(): Preference<Set<String>> =
  getStringSet("kang_hidden_folders_v1")

/**
 * Persists user-hidden media files and hidden parent folders ("不再出现"), keyed by canonical SMB
 * URIs (`kang-smb://<serverId>/<path>`) and folder keys (`<serverId>|<normalizedFolderPath>`).
 */
object KangHiddenMediaStore {
  fun canonicalMediaUri(serverId: Long, filePath: String): String {
    val norm = normalizeRemotePath(filePath)
    return runCatching {
      SmbMediaReference(serverId, norm).toUri()?.toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "kang-smb://$serverId/$norm"
  }

  fun folderKey(serverId: Long, folderPath: String): String =
    "$serverId|${normalizeRemotePath(folderPath)}"

  fun parentFolderPathOf(filePath: String): String =
    normalizeRemotePath(filePath).substringBeforeLast('/', "")

  fun parentFolderKeyOf(serverId: Long, filePath: String): String =
    folderKey(serverId, parentFolderPathOf(filePath))

  fun parseFolderKey(raw: String): Pair<Long, String>? {
    val sep = raw.indexOf('|')
    if (sep <= 0) return null
    val id = raw.substring(0, sep).toLongOrNull() ?: return null
    val path = normalizeRemotePath(raw.substring(sep + 1))
    return id to path
  }

  fun hideMedia(prefs: PreferenceStore, serverId: Long, filePath: String): String {
    val uri = canonicalMediaUri(serverId, filePath)
    val pref = prefs.kangHiddenMedia()
    val current = pref.get()
    if (uri !in current) pref.set(current + uri)
    return uri
  }

  fun unhideMedia(prefs: PreferenceStore, uri: String) {
    val pref = prefs.kangHiddenMedia()
    val current = pref.get()
    if (uri in current) pref.set(current - uri)
  }

  fun hideFolder(prefs: PreferenceStore, serverId: Long, folderPath: String): String {
    val key = folderKey(serverId, folderPath)
    val pref = prefs.kangHiddenFolders()
    val current = pref.get()
    if (key !in current) pref.set(current + key)
    return key
  }

  fun unhideFolder(prefs: PreferenceStore, key: String) {
    val pref = prefs.kangHiddenFolders()
    val current = pref.get()
    if (key in current) pref.set(current - key)
  }

  fun clearAll(prefs: PreferenceStore) {
    prefs.kangHiddenMedia().set(emptySet())
    prefs.kangHiddenFolders().set(emptySet())
  }

  fun isHidden(
    serverId: Long,
    filePath: String,
    hiddenMedia: Set<String>,
    hiddenFolders: Set<String>,
  ): Boolean {
    if (hiddenMedia.isEmpty() && hiddenFolders.isEmpty()) return false
    val normPath = normalizeRemotePath(filePath)
    if (hiddenMedia.isNotEmpty()) {
      val uri = canonicalMediaUri(serverId, normPath)
      if (uri in hiddenMedia || "kang-smb://$serverId/$normPath" in hiddenMedia) return true
    }
    if (hiddenFolders.isNotEmpty()) {
      val folderPrefix = "$serverId|"
      for (entry in hiddenFolders) {
        if (!entry.startsWith(folderPrefix)) continue
        val hiddenDir = entry.substring(folderPrefix.length)
        if (hiddenDir.isEmpty()) {
          // Root directory of this server was explicitly hidden.
          return true
        }
        if (normPath == hiddenDir || normPath.startsWith("$hiddenDir/")) {
          return true
        }
      }
    }
    return false
  }

  fun displayMediaTitle(uri: String): String {
    val ref = SmbMediaReference.fromUri(Uri.parse(uri))
    val clean = ref?.path?.let(::normalizeRemotePath) ?: uri
    return clean.substringAfterLast('/').ifBlank { clean }
  }

  fun displayMediaParent(uri: String): String {
    val ref = SmbMediaReference.fromUri(Uri.parse(uri)) ?: return ""
    return parentFolderPathOf(ref.path)
  }
}

/**
 * Identifies downloaded video sidecar cover images so Shorts and Home Carousel can hide them while
 * leaving manual file browsing intact.
 *
 * Dual rule:
 * 1. Same directory: image stem matches a video stem in the exact same directory
 *    (e.g. `Movie.mp4` + `Movie.jpg` / `Movie.mp4.jpg` / `Movie-poster.jpg` / `Movie_cover.jpg`).
 * 2. Split sibling subfolders under the same parent folder ("图片和视频在同一个上级文件夹分开装"):
 *    - Any image whose stem matches a video stem in the same parent group (same parent or sibling subfolder).
 *    - If a subfolder has ≥ 2 images and ≥ 50% of its images match sibling video stems under the
 *      same parent group, that subfolder is recognized as a companion video-cover directory and its
 *      remaining unmatched sidecar covers are also filtered out.
 */
object KangVideoCoverFilter {
  private val VIDEO_EXT_SET = xyz.mpv.rex.utils.storage.FileTypeUtils.VIDEO_EXTENSIONS
  private val SIDECAR_SUFFIXES = listOf(
    "-poster", "_poster", "-cover", "_cover", "-thumb", "_thumb",
    "-fanart", "_fanart", "-landscape", "_landscape", "-backdrop", "_backdrop",
  )

  /**
   * Returns the set of `(serverId, normalizedPath)` keys belonging to images identified as
   * video sidecar covers.
   */
  fun detectVideoCoverImageKeys(entries: List<Pair<Long, String>>): Set<Pair<Long, String>> {
    if (entries.isEmpty()) return emptySet()

    data class ItemInfo(
      val serverId: Long,
      val normPath: String,
      val dir: String,
      val parentGroup: String,
      val stem: String,
      val isImage: Boolean,
      val isVideo: Boolean,
    )

    val parsed = ArrayList<ItemInfo>(entries.size)
    // Stems indexed by (serverId, dir) and by (serverId, parentGroup)
    val videoStemsByDir = HashMap<Pair<Long, String>, MutableSet<String>>()
    val videoStemsByParent = HashMap<Pair<Long, String>, MutableSet<String>>()

    for ((serverId, rawPath) in entries) {
      val norm = normalizeRemotePath(rawPath)
      val fileName = norm.substringAfterLast('/')
      if (fileName.isBlank()) continue
      val isVid = MediaKinds.isVideo(fileName)
      val isImg = !isVid && MediaKinds.isImage(fileName)
      if (!isVid && !isImg) continue

      val dir = norm.substringBeforeLast('/', "")
      val parentGroup = dir.substringBeforeLast('/', "")
      val stem = normalizeStem(fileName, isImage = isImg)
      parsed += ItemInfo(serverId, norm, dir, parentGroup, stem, isImg, isVid)

      if (isVid && stem.isNotEmpty()) {
        videoStemsByDir.getOrPut(serverId to dir) { HashSet() }.add(stem)
        // Register under both `dir` (so sibling subfolders whose parent == `dir` match)
        // and `parentGroup` (so sibling subfolders sharing the same parent match).
        videoStemsByParent.getOrPut(serverId to dir) { HashSet() }.add(stem)
        if (dir.isNotEmpty()) {
          videoStemsByParent.getOrPut(serverId to parentGroup) { HashSet() }.add(stem)
        }
      }
    }

    if (videoStemsByDir.isEmpty()) return emptySet()

    val imagesByDir = HashMap<Pair<Long, String>, MutableList<ItemInfo>>()
    val directMatches = HashSet<Pair<Long, String>>()

    for (item in parsed) {
      if (!item.isImage) continue
      val dirKey = item.serverId to item.dir
      imagesByDir.getOrPut(dirKey) { ArrayList() }.add(item)

      val sameDirMatch = videoStemsByDir[dirKey]?.contains(item.stem) == true
      val siblingGroupMatch = item.dir.isNotEmpty() &&
        videoStemsByParent[item.serverId to item.parentGroup]?.contains(item.stem) == true

      if (sameDirMatch || siblingGroupMatch) {
        directMatches.add(item.serverId to item.normPath)
      }
    }

    // Rule 2b: If a dedicated image-only cover subfolder (no videos inside itself) has >= 2 images
    // and >= 50% match sibling video stems under the same parent group, treat the whole subfolder as a video-cover folder.
    val result = HashSet(directMatches)
    for ((dirKey, imgs) in imagesByDir) {
      val (serverId, dir) = dirKey
      if (dir.isEmpty() || imgs.size < 2) continue
      if (!videoStemsByDir[dirKey].isNullOrEmpty()) continue
      val parentGroup = dir.substringBeforeLast('/', "")
      val hasSiblingVideos = videoStemsByParent[serverId to parentGroup]?.isNotEmpty() == true
      if (!hasSiblingVideos) continue
      val matchedCount = imgs.count { (it.serverId to it.normPath) in directMatches }
      if (matchedCount >= 2 && matchedCount * 2 >= imgs.size) {
        for (img in imgs) {
          result.add(img.serverId to img.normPath)
        }
      }
    }

    return result
  }

  internal fun normalizeStem(fileName: String, isImage: Boolean): String {
    var base = fileName.substringBeforeLast('.', fileName).trim().lowercase()
    if (isImage) {
      // Handle double extensions like `movie.mp4.jpg`
      val innerExt = base.substringAfterLast('.', "")
      if (innerExt.isNotEmpty() && innerExt in VIDEO_EXT_SET && '.' in base) {
        base = base.substringBeforeLast('.')
      }
      for (suffix in SIDECAR_SUFFIXES) {
        if (base.endsWith(suffix) && base.length > suffix.length) {
          base = base.removeSuffix(suffix)
          break
        }
      }
    }
    return base.trim()
  }
}
