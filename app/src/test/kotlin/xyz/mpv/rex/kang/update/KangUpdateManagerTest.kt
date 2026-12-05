package xyz.mpv.rex.kang.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KangUpdateManagerTest {
  @Test
  fun comparesSemanticVersionsWithAndWithoutPrefix() {
    assertTrue(KangUpdateManager.isNewerVersion("2.7.88", "2.7.87"))
    assertTrue(KangUpdateManager.isNewerVersion("v2.8.0", "2.7.99"))
    assertTrue(KangUpdateManager.isNewerVersion("3.0.0", "2.9.9"))
    assertFalse(KangUpdateManager.isNewerVersion("2.7.87", "2.7.87"))
    assertFalse(KangUpdateManager.isNewerVersion("v2.7.86", "2.7.87"))
    assertFalse(KangUpdateManager.isNewerVersion("2.7.87", "2.7.87-12"))
  }

  @Test
  fun selectsArm64ApkForArm64DevicesAndUniversalFallback() {
    val assets = listOf(
      KangReleaseAsset("kang-2.7.88-universal.apk", "https://github.com/morenb3396/kang/releases/download/2.7.88/kang-2.7.88-universal.apk", 99_000_000L),
      KangReleaseAsset("kang-2.7.88-arm64.apk", "https://github.com/morenb3396/kang/releases/download/2.7.88/kang-2.7.88-arm64.apk", 38_000_000L),
    )
    assertEquals("kang-2.7.88-arm64.apk", KangUpdateManager.selectBestApkAsset(assets, "arm64-v8a")?.name)
    assertEquals("kang-2.7.88-universal.apk", KangUpdateManager.selectBestApkAsset(assets, "x86_64")?.name)
    assertEquals("kang-2.7.88-universal.apk", KangUpdateManager.selectBestApkAsset(assets, "armeabi-v7a")?.name)
  }

  @Test
  fun normalizesAndAppliesMirrorPrefixWithoutDoublePrefixing() {
    assertEquals("https://ghfast.top/", KangUpdateMirrors.normalizePrefix("ghfast.top"))
    assertEquals("https://gh-proxy.com/", KangUpdateMirrors.normalizePrefix("https://gh-proxy.com"))
    assertTrue(KangUpdateMirrors.isValidCustomPrefix("https://mirror.example.com"))
    assertFalse(KangUpdateMirrors.isValidCustomPrefix(""))
    assertFalse(KangUpdateMirrors.isValidCustomPrefix("javascript:alert(1)"))

    val original = "https://github.com/morenb3396/kang/releases/download/2.7.88/kang-2.7.88-arm64.apk"
    val mirrored = KangUpdateMirrors.applyMirror(original, "https://ghfast.top/")
    assertEquals("https://ghfast.top/$original", mirrored)
    assertEquals(mirrored, KangUpdateMirrors.applyMirror(mirrored, "https://ghfast.top/"))
    assertEquals(original, KangUpdateMirrors.applyMirror(original, ""))
  }

  @Test
  fun parsesLatestReleaseHtmlFallback() {
    val parsed = KangUpdateManager.parseReleaseFromLatestHtml(
      finalUrl = "https://ghfast.top/https://github.com/morenb3396/kang/releases/tag/2.7.89",
      html = "<html><title>Release 2.7.89</title></html>",
    )
    assertNotNull(parsed)
    assertEquals("2.7.89", parsed?.normalizedVersion)
    assertEquals(2, parsed?.assets?.size)
    assertEquals(
      "https://github.com/morenb3396/kang/releases/download/2.7.89/kang-2.7.89-arm64.apk",
      parsed?.assets?.first()?.downloadUrl,
    )
  }

  @Test
  fun dropsUntrustedAssetUrlsDuringSanitize() {
    val raw = KangReleaseInfo(
      tagName = "2.7.89",
      htmlUrl = "https://evil.example.com/phish",
      assets = listOf(
        KangReleaseAsset("kang-2.7.89-arm64.apk", "https://github.com/morenb3396/kang/releases/download/2.7.89/kang-2.7.89-arm64.apk"),
        KangReleaseAsset("evil.apk", "https://evil.example.com/evil.apk"),
      ),
    )
    val sanitized = KangUpdateManager.sanitizeRelease(raw)
    assertEquals("https://github.com/morenb3396/kang/releases/tag/2.7.89", sanitized.htmlUrl)
    assertEquals(1, sanitized.assets.size)
    assertEquals("kang-2.7.89-arm64.apk", sanitized.assets.first().name)
  }
}
