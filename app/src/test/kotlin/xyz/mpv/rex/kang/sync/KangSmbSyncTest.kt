package xyz.mpv.rex.kang.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

  @Test
  fun decodesLegacyV1PayloadCleanlyAndMergesV2HighlightsFlightsAndSettings() {
    val legacyV1Json = """
      {
        "schemaVersion": 1,
        "updatedAtMs": 5000,
        "deviceLabel": "OldPhone",
        "favoriteFiles": [
          {"shareKey": "10.0.0.2:445/media", "shareName": "media", "path": "clip.mp4", "fileName": "clip.mp4"}
        ]
      }
    """.trimIndent()
    val decodedV1 = KangSyncCodec.decode(legacyV1Json)
    assertEquals(1, decodedV1.schemaVersion)
    assertEquals(1, decodedV1.favoriteFiles.size)
    assertTrue(decodedV1.videoHighlights.isEmpty())
    assertTrue(decodedV1.flightRecords.isEmpty())
    assertNull(decodedV1.settingsSnapshot)

    val local = KangSyncPayload(
      videoHighlights = listOf(
        KangSyncVideoHighlights("192.168.1.2:445/media", "media", "Movies/a.mp4", listOf(15.0, 90.0), 600.0),
      ),
      flightRecords = listOf(
        KangSyncFlightRecord("f-1", 1000L, 61000L, 60000L),
      ),
      settingsSnapshot = KangSyncSettingsSnapshot(
        updatedAtMs = 2000L,
        preferences = mapOf("dark_mode" to KangSyncPrefValue("S", "Dark")),
        shortsRoots = listOf(KangSyncFileEntry("192.168.1.2:445/media", "media", "ShortsA", "ShortsA")),
      ),
    )
    val remote = KangSyncPayload(
      videoHighlights = listOf(
        KangSyncVideoHighlights("10.0.0.5:445/media", "media", "Movies/a.mp4", listOf(16.0, 180.0), 600.0),
      ),
      flightRecords = listOf(
        KangSyncFlightRecord("f-1", 1000L, 61000L, 60000L),
        KangSyncFlightRecord("f-2", 70000L, 190000L, 120000L),
      ),
      settingsSnapshot = KangSyncSettingsSnapshot(
        updatedAtMs = 9000L,
        preferences = mapOf(
          "dark_mode" to KangSyncPrefValue("S", "System"),
          "kang_volume_down_boss_key" to KangSyncPrefValue("B", "true"),
        ),
        shortsRoots = listOf(KangSyncFileEntry("10.0.0.5:445/media", "media", "ShortsB", "ShortsB")),
      ),
    )
    val merged = KangSyncCodec.mergePayloads(local, remote, nowMs = 10000L)
    assertEquals(KANG_SYNC_SCHEMA_VERSION, merged.schemaVersion)
    assertEquals(listOf(15.0, 90.0, 180.0), merged.videoHighlights.single().timestampsSec)
    assertEquals(2, merged.flightRecords.size)
    // Remote snapshot is newer (9000 > 2000), so its dark_mode wins and roots are unioned
    val mergedSettings = merged.settingsSnapshot!!
    assertEquals("System", mergedSettings.preferences["dark_mode"]!!.value)
    assertEquals("true", mergedSettings.preferences["kang_volume_down_boss_key"]!!.value)
    assertEquals(2, mergedSettings.shortsRoots.size)
  }

  @Test
  fun settingsPolicyAllowsSafePortableKeysAndStrictlyBlocksSecretsAndDeviceLocalState() {
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("dark_mode"))
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("kang_glass_mode"))
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("kang_volume_down_boss_key"))
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("kang_filter_video_covers_v1"))
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("default_speed"))
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("double_tap_seek_area_width"))
    assertTrue(KangSyncSettingsPolicy.isPortableSettingKey("kang_update_mirror_id"))

    // Strictly blocked: biometric lock, credentials, API keys, local paths, sync metadata, crash draft
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("kang_biometric_lock"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("subdl_api_key"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("wyzie_api_key"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("smb_password"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("auth_token"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("kang_smb_sync_target_v1"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("kang_shorts_roots_1"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("mpv_conf_storage_location_uri"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("kang_flight_active_draft_v1"))
    assertFalse(KangSyncSettingsPolicy.isPortableSettingKey("custom_profile_image_path"))
  }
}
