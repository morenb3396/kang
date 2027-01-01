package xyz.mpv.rex.kang.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.kang.sync.KangSyncCodec
import xyz.mpv.rex.kang.sync.KangSyncFileEntry
import xyz.mpv.rex.kang.sync.KangSyncPayload

class KangMediaFilterTest {
  @Test
  fun filtersSameDirectoryVideoSidecarCoversWithoutTouchingPurePhotos() {
    val entries = listOf(
      1L to "Downloads/clip01.mp4",
      1L to "Downloads/clip01.jpg",
      1L to "Downloads/clip02.mkv",
      1L to "Downloads/clip02-poster.jpg",
      1L to "Downloads/clip02.mkv.jpg",
      1L to "Downloads/standalone.jpg",
      1L to "Photos/trip01.jpg",
      1L to "Photos/trip02.png",
    )

    val covers = KangVideoCoverFilter.detectVideoCoverImageKeys(entries)

    assertTrue((1L to "Downloads/clip01.jpg") in covers)
    assertTrue((1L to "Downloads/clip02-poster.jpg") in covers)
    assertTrue((1L to "Downloads/clip02.mkv.jpg") in covers)
    assertFalse((1L to "Downloads/standalone.jpg") in covers)
    assertFalse((1L to "Photos/trip01.jpg") in covers)
    assertFalse((1L to "Photos/trip02.png") in covers)
  }

  @Test
  fun filtersSplitSubfolderSidecarCoversUnderSameParent() {
    val entries = listOf(
      // Parent folder `PackA` has videos in `PackA/video` and covers in `PackA/cover`
      1L to "PackA/video/[001] sample.mp4",
      1L to "PackA/video/[002] sample.mp4",
      1L to "PackA/video/[003] sample.mp4",
      1L to "PackA/cover/[001] sample.jpg",
      1L to "PackA/cover/[002] sample.jpg",
      1L to "PackA/cover/[003] sample.jpg",
      // Extra leftover cover in the same cover folder (3/4 = 75% >= 50%)
      1L to "PackA/cover/[004] deleted_video.jpg",
      // Pure photo album under the same parent should NOT be filtered
      1L to "PackA/gallery/p1.jpg",
      1L to "PackA/gallery/p2.jpg",
      1L to "PackA/gallery/p3.jpg",
    )

    val covers = KangVideoCoverFilter.detectVideoCoverImageKeys(entries)

    assertTrue((1L to "PackA/cover/[001] sample.jpg") in covers)
    assertTrue((1L to "PackA/cover/[002] sample.jpg") in covers)
    assertTrue((1L to "PackA/cover/[003] sample.jpg") in covers)
    assertTrue((1L to "PackA/cover/[004] deleted_video.jpg") in covers)
    assertFalse((1L to "PackA/gallery/p1.jpg") in covers)
    assertFalse((1L to "PackA/gallery/p2.jpg") in covers)
    assertFalse((1L to "PackA/gallery/p3.jpg") in covers)
  }

  @Test
  fun hiddenMediaStoreMatchesExactFileAndAncestorFolders() {
    val hiddenMedia = setOf("kang-smb://1/Album/bad.jpg")
    val hiddenFolders = setOf(KangHiddenMediaStore.folderKey(1L, "BlockedDir/Sub"))

    assertTrue(KangHiddenMediaStore.isHidden(1L, "Album/bad.jpg", hiddenMedia, hiddenFolders))
    assertFalse(KangHiddenMediaStore.isHidden(1L, "Album/good.jpg", hiddenMedia, hiddenFolders))

    // Direct child and deep nested child inside hidden folder are hidden
    assertTrue(KangHiddenMediaStore.isHidden(1L, "BlockedDir/Sub/a.jpg", hiddenMedia, hiddenFolders))
    assertTrue(KangHiddenMediaStore.isHidden(1L, "BlockedDir/Sub/Deep/b.mp4", hiddenMedia, hiddenFolders))
    // Sibling folder with shared prefix must NOT falsely match
    assertFalse(KangHiddenMediaStore.isHidden(1L, "BlockedDir/Sub2/a.jpg", hiddenMedia, hiddenFolders))
    // Different server must NOT match
    assertFalse(KangHiddenMediaStore.isHidden(2L, "BlockedDir/Sub/a.jpg", hiddenMedia, hiddenFolders))
  }

  @Test
  fun syncPayloadMergesHiddenMediaAndFoldersCleanly() {
    val local = KangSyncPayload(
      hiddenMedia = listOf(KangSyncFileEntry("h:445/s", "s", "A/1.jpg", "1.jpg")),
      hiddenFolders = listOf(KangSyncFileEntry("h:445/s", "s", "BadDir", "BadDir")),
    )
    val remote = KangSyncPayload(
      hiddenMedia = listOf(
        KangSyncFileEntry("h:445/s", "s", "A/1.jpg", "1.jpg"),
        KangSyncFileEntry("h:445/s", "s", "B/2.mp4", "2.mp4"),
      ),
      hiddenFolders = listOf(KangSyncFileEntry("h:445/s", "s", "OtherBad", "OtherBad")),
    )

    val merged = KangSyncCodec.mergePayloads(local, remote)
    assertEquals(2, merged.hiddenMedia.size)
    assertEquals(2, merged.hiddenFolders.size)

    val roundTrip = KangSyncCodec.decode(KangSyncCodec.encode(merged))
    assertEquals(merged.hiddenMedia, roundTrip.hiddenMedia)
    assertEquals(merged.hiddenFolders, roundTrip.hiddenFolders)
  }
}
