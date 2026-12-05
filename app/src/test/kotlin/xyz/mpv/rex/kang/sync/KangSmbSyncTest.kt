package xyz.mpv.rex.kang.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol

class KangSmbSyncTest {
  private fun smbConn(id: Long, host: String, path: String) = NetworkConnection(
    id = id,
    name = "NAS-$id",
    protocol = NetworkProtocol.SMB,
    host = host,
    port = 445,
    username = "user",
    password = "",
    path = path,
  )

  @Test
  fun codecRoundTripsSyncPayloadWithoutPasswords() {
    val payload = KangSyncPayload(
      updatedAtMs = 123456L,
      deviceLabel = "Pixel 9",
      favoriteFiles = listOf(
        KangSyncFileEntry("192.168.1.10:445/media", "media", "Photos/1.jpg", "1.jpg"),
      ),
      pinnedFolders = listOf(
        KangSyncPinnedFolder("192.168.1.10:445/media", "media", "Comics/Vol1", "Vol1", 999L),
      ),
      mangaProgress = listOf(
        KangSyncMangaProgress("192.168.1.10:445/media", "media", "Comics/Vol1", 42, 100, 2000L),
      ),
    )
    val encoded = KangSyncCodec.encode(payload)
    val decoded = KangSyncCodec.decode(encoded)
    assertEquals(1, decoded.favoriteFiles.size)
    assertEquals("1.jpg", decoded.favoriteFiles.first().fileName)
    assertEquals(42, decoded.mangaProgress.first().pageIndex)
    assertEquals("Vol1", decoded.pinnedFolders.first().displayName)
  }

  @Test
  fun mergesLocalAndRemoteUnionsAndKeepsNewestMangaProgress() {
    val local = KangSyncPayload(
      favoriteFiles = listOf(
        KangSyncFileEntry("192.168.1.10:445/media", "media", "a.jpg", "a.jpg"),
      ),
      mangaProgress = listOf(
        KangSyncMangaProgress("192.168.1.10:445/media", "media", "Comics/1", 10, 50, 1000L),
      ),
    )
    val remote = KangSyncPayload(
      favoriteFiles = listOf(
        KangSyncFileEntry("100.64.0.1:445/media", "media", "a.jpg", "a.jpg"),
        KangSyncFileEntry("100.64.0.1:445/media", "media", "b.mp4", "b.mp4"),
      ),
      mangaProgress = listOf(
        KangSyncMangaProgress("100.64.0.1:445/media", "media", "Comics/1", 35, 50, 5000L),
      ),
    )
    val merged = KangSyncCodec.mergePayloads(local, remote, nowMs = 9999L)
    assertEquals(2, merged.favoriteFiles.size)
    assertEquals(1, merged.mangaProgress.size)
    assertEquals(35, merged.mangaProgress.first().pageIndex)
  }

  @Test
  fun resolvesConnectionAcrossDifferentDeviceIdsAndChangedIps() {
    val deviceBConns = listOf(
      smbConn(id = 99L, host = "10.0.0.5", path = "/Media/Library"),
    )
    val matched = KangSyncCodec.resolveConnection(
      shareKey = "192.168.1.20:445/media",
      shareName = "Media",
      smbConnections = deviceBConns,
      preferredServerId = 99L,
    )
    assertEquals(99L, matched?.id)
    assertNull(KangSyncCodec.resolveConnection("a", "b", emptyList()))
  }

  @Test
  fun buildsCleanSyncFilePathInsideSelectedFolder() {
    assertEquals("kang-sync.json", KangSyncTarget(1L, "NAS", "/").syncFilePath())
    assertEquals("Library/Sync/kang-sync.json", KangSyncTarget(1L, "NAS", "/Library/Sync/").syncFilePath())
  }
}
