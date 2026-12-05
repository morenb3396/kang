package xyz.mpv.rex.kang.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KangSmbExtrasTest {
  @Test
  fun mangaProgressCodecRoundTripsAndCapsEntries() {
    val initial = mapOf(
      KangMangaProgressStore.folderKey(1L, "/Comics/Vol1") to MangaProgressEntry(12, 100, 1000L),
      KangMangaProgressStore.folderKey(1L, "Comics/Vol2/") to MangaProgressEntry(45, 80, 2000L),
    )
    val encoded = KangMangaProgressStore.encode(initial)
    val decoded = KangMangaProgressStore.decode(encoded)
    assertEquals(2, decoded.size)
    assertEquals(12, decoded["1:Comics/Vol1"]?.pageIndex)
    assertEquals(45, decoded["1:Comics/Vol2"]?.pageIndex)
    assertNull(decoded["1:Comics/Missing"])
  }

  @Test
  fun pinnedFoldersCodecAndMatchingNormalizePaths() {
    val pinned = listOf(
      KangPinnedFolder(serverId = 7L, serverName = "NAS", path = "/Movies/4K/", displayName = "4K", pinnedAtMs = 500L),
    )
    val roundTripped = KangPinnedFoldersStore.decode(KangPinnedFoldersStore.encode(pinned))
    assertEquals(1, roundTripped.size)
    assertTrue(KangPinnedFoldersStore.isPinned(roundTripped, 7L, "Movies/4K"))
    assertTrue(KangPinnedFoldersStore.isPinned(roundTripped, 7L, "/Movies/4K/"))
    assertFalse(KangPinnedFoldersStore.isPinned(roundTripped, 7L, "/Movies/HD"))
  }

  @Test
  fun smbTestErrorProducesFriendlyChineseMessages() {
    assertTrue(SmbLanTools.formatSmbTestError(RuntimeException("STATUS_LOGON_FAILURE")).contains("账号或密码"))
    assertTrue(SmbLanTools.formatSmbTestError(RuntimeException("STATUS_BAD_NETWORK_NAME")).contains("共享名"))
    assertTrue(SmbLanTools.formatSmbTestError(RuntimeException("Connection refused")).contains("连接被拒绝"))
  }
}
