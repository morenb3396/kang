package xyz.mpv.rex.kang.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.mpv.rex.BuildConfig
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

const val KANG_GITHUB_OWNER = "morenb3396"
const val KANG_GITHUB_REPO = "kang"
const val KANG_RELEASES_API_URL = "https://api.github.com/repos/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases/latest"
const val KANG_RELEASES_WEB_URL = "https://github.com/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases"
const val KANG_RELEASES_LATEST_WEB_URL = "$KANG_RELEASES_WEB_URL/latest"

@Serializable
data class KangReleaseAsset(
  @SerialName("name") val name: String,
  @SerialName("browser_download_url") val downloadUrl: String,
  @SerialName("size") val size: Long = 0L,
)

@Serializable
data class KangReleaseInfo(
  @SerialName("tag_name") val tagName: String,
  @SerialName("name") val name: String = "",
  @SerialName("body") val body: String = "",
  @SerialName("published_at") val publishedAt: String = "",
  @SerialName("html_url") val htmlUrl: String = KANG_RELEASES_WEB_URL,
  @SerialName("assets") val assets: List<KangReleaseAsset> = emptyList(),
) {
  val normalizedVersion: String
    get() = tagName.trim().removePrefix("v").removePrefix("V")
}

data class KangUpdateMirror(
  val id: String,
  val label: String,
  val prefix: String,
  val description: String,
)

object KangUpdateMirrors {
  const val ID_DIRECT = "direct"
  const val ID_GHFAST = "ghfast"
  const val ID_GHPROXY_COM = "ghproxy_com"
  const val ID_GHPROXY_NET = "ghproxy_net"
  const val ID_CUSTOM = "custom"

  val presets: List<KangUpdateMirror> = listOf(
    KangUpdateMirror(
      id = ID_DIRECT,
      label = "直连 GitHub",
      prefix = "",
      description = "直接访问 GitHub 官方源",
    ),
    KangUpdateMirror(
      id = ID_GHFAST,
      label = "ghfast.top",
      prefix = "https://ghfast.top/",
      description = "镜像加速下载与拉取",
    ),
    KangUpdateMirror(
      id = ID_GHPROXY_COM,
      label = "gh-proxy.com",
      prefix = "https://gh-proxy.com/",
      description = "镜像加速下载与拉取",
    ),
    KangUpdateMirror(
      id = ID_GHPROXY_NET,
      label = "ghproxy.net",
      prefix = "https://ghproxy.net/",
      description = "备用镜像加速节点",
    ),
    KangUpdateMirror(
      id = ID_CUSTOM,
      label = "自定义镜像站",
      prefix = "",
      description = "填入你自己的 GitHub 代理前缀",
    ),
  )

  fun normalizePrefix(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
      trimmed
    } else {
      "https://$trimmed"
    }
    return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
  }

  fun isValidCustomPrefix(raw: String): Boolean {
    val normalized = normalizePrefix(raw)
    if (normalized.isEmpty()) return false
    val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme != "https" && scheme != "http") return false
    return !uri.host.isNullOrBlank()
  }

  fun resolvePrefix(mirrorId: String, customUrl: String): String {
    return when (mirrorId) {
      ID_DIRECT -> ""
      ID_CUSTOM -> normalizePrefix(customUrl)
      else -> presets.firstOrNull { it.id == mirrorId }?.prefix.orEmpty()
    }
  }

  fun applyMirror(targetUrl: String, mirrorPrefix: String): String {
    val cleanTarget = targetUrl.trim()
    if (cleanTarget.isEmpty()) return cleanTarget
    val prefix = normalizePrefix(mirrorPrefix)
    if (prefix.isEmpty()) return cleanTarget
    if (cleanTarget.startsWith(prefix, ignoreCase = true)) return cleanTarget
    return "$prefix$cleanTarget"
  }

  fun displayName(mirrorId: String, customUrl: String): String {
    return when (mirrorId) {
      ID_CUSTOM -> {
        val host = runCatching { URI(normalizePrefix(customUrl)).host }.getOrNull()
        if (!host.isNullOrBlank()) "自定义 ($host)" else "自定义镜像站"
      }
      else -> presets.firstOrNull { it.id == mirrorId }?.label ?: "直连 GitHub"
    }
  }
}

fun PreferenceStore.kangUpdateAutoCheck(): Preference<Boolean> = getBoolean("kang_update_auto_check", true)
fun PreferenceStore.kangUpdateMirrorId(): Preference<String> = getString("kang_update_mirror_id", KangUpdateMirrors.ID_DIRECT)
fun PreferenceStore.kangUpdateCustomMirror(): Preference<String> = getString("kang_update_custom_mirror", "")
fun PreferenceStore.kangUpdateIgnoredVersion(): Preference<String> = getString("kang_update_ignored_version", "")
fun PreferenceStore.kangUpdateLastCheckMs(): Preference<Long> = getLong("kang_update_last_check_ms", 0L)

sealed interface KangUpdateCheckOutcome {
  data class UpdateAvailable(
    val release: KangReleaseInfo,
    val usedMirrorPrefix: String,
    val checkedViaFallbackPage: Boolean = false,
  ) : KangUpdateCheckOutcome

  data class AlreadyLatest(
    val currentVersion: String,
    val remoteVersion: String,
  ) : KangUpdateCheckOutcome

  data class Error(val message: String) : KangUpdateCheckOutcome
}

data class KangDownloadProgress(
  val bytesRead: Long,
  val totalBytes: Long,
) {
  val fraction: Float?
    get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

class KangUpdateManager(
  private val context: Context,
) {
  private val json = Json { ignoreUnknownKeys = true }

  private val apiClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .followRedirects(true)
    .addInterceptor { chain ->
      chain.proceed(
        chain.request().newBuilder()
          .header("User-Agent", "Kang/${BuildConfig.VERSION_NAME}")
          .header("Accept", "application/vnd.github+json")
          .build(),
      )
    }
    .build()

  private val downloadClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .followRedirects(true)
    .addInterceptor { chain ->
      chain.proceed(
        chain.request().newBuilder()
          .header("User-Agent", "Kang/${BuildConfig.VERSION_NAME}")
          .build(),
      )
    }
    .build()

  fun currentVersionName(): String = BuildConfig.VERSION_NAME.substringBefore('-').trim()

  fun cleanupOldApks(currentVersion: String = currentVersionName()) {
    runCatching {
      val dir = File(context.cacheDir, UPDATE_CACHE_DIR)
      val nowMs = System.currentTimeMillis()
      if (dir.isDirectory) {
        dir.listFiles()?.forEach { file ->
          if (!file.isFile) return@forEach
          if (shouldDeleteCachedFile(file.name, file.lastModified(), currentVersion, nowMs)) {
            file.delete()
          }
        }
      }
    }
  }

  fun findCachedApk(asset: KangReleaseAsset): File? {
    val updatesDir = File(context.cacheDir, UPDATE_CACHE_DIR)
    val targetFile = File(updatesDir, safeAssetFileName(asset.name))
    return targetFile.takeIf { isCachedApkValid(it, asset.size) }
  }

  suspend fun checkForUpdate(
    mirrorId: String,
    customMirrorUrl: String,
    currentVersion: String = currentVersionName(),
  ): KangUpdateCheckOutcome = withContext(Dispatchers.IO) {
    val mirrorPrefix = KangUpdateMirrors.resolvePrefix(mirrorId, customMirrorUrl)
    if (mirrorId == KangUpdateMirrors.ID_CUSTOM && !KangUpdateMirrors.isValidCustomPrefix(customMirrorUrl)) {
      return@withContext KangUpdateCheckOutcome.Error("自定义镜像站地址无效，请填写以 https:// 开头的完整地址")
    }

    val errors = mutableListOf<Throwable>()

    // 1. If a mirror is chosen, try mirror-proxied GitHub API first, then direct API, then mirror web release page.
    // If direct is chosen, try direct GitHub API first, then direct web release page.
    val apiCandidates = buildList {
      if (mirrorPrefix.isNotEmpty()) {
        add(KangUpdateMirrors.applyMirror(KANG_RELEASES_API_URL, mirrorPrefix))
      }
      add(KANG_RELEASES_API_URL)
    }

    for (url in apiCandidates) {
      currentCoroutineContext().ensureActive()
      try {
        val release = fetchReleaseJson(url)
        val sanitized = sanitizeRelease(release)
        return@withContext evaluateRelease(sanitized, currentVersion, mirrorPrefix, fallback = false)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (e: Exception) {
        errors += e
      }
    }

    // 2. Fallback: parse GitHub releases/latest redirect or HTML (works even on mirrors that don't proxy api.github.com).
    val webCandidates = buildList {
      if (mirrorPrefix.isNotEmpty()) {
        add(KangUpdateMirrors.applyMirror(KANG_RELEASES_LATEST_WEB_URL, mirrorPrefix))
      }
      add(KANG_RELEASES_LATEST_WEB_URL)
    }

    for (url in webCandidates) {
      currentCoroutineContext().ensureActive()
      try {
        val release = fetchReleaseFromLatestPage(url)
        if (release != null) {
          return@withContext evaluateRelease(release, currentVersion, mirrorPrefix, fallback = true)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (e: Exception) {
        errors += e
      }
    }

    val primaryError = errors.firstOrNull()
    KangUpdateCheckOutcome.Error(formatNetworkError(primaryError, mirrorPrefix.isNotEmpty()))
  }

  private fun evaluateRelease(
    release: KangReleaseInfo,
    currentVersion: String,
    mirrorPrefix: String,
    fallback: Boolean,
  ): KangUpdateCheckOutcome {
    val remoteVersion = release.normalizedVersion
    if (remoteVersion.isBlank()) {
      return KangUpdateCheckOutcome.Error("未解析到有效版本号，请稍后重试")
    }
    return if (isNewerVersion(remoteVersion, currentVersion)) {
      KangUpdateCheckOutcome.UpdateAvailable(
        release = release,
        usedMirrorPrefix = mirrorPrefix,
        checkedViaFallbackPage = fallback,
      )
    } else {
      KangUpdateCheckOutcome.AlreadyLatest(
        currentVersion = currentVersion,
        remoteVersion = remoteVersion,
      )
    }
  }

  private fun fetchReleaseJson(url: String): KangReleaseInfo {
    val request = Request.Builder().url(url).build()
    apiClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw IOException("HTTP ${response.code}")
      }
      val body = response.body.string()
      if (!body.trimStart().startsWith("{")) {
        throw IOException("响应不是有效的 Release JSON")
      }
      return json.decodeFromString(KangReleaseInfo.serializer(), body)
    }
  }

  private fun fetchReleaseFromLatestPage(url: String): KangReleaseInfo? {
    val request = Request.Builder()
      .url(url)
      .header("Accept", "text/html,application/xhtml+xml")
      .build()
    apiClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw IOException("HTTP ${response.code}")
      }
      val finalUrl = response.request.url.toString()
      val html = response.body.string()
      return parseReleaseFromLatestHtml(finalUrl, html)
    }
  }

  suspend fun downloadApk(
    asset: KangReleaseAsset,
    mirrorPrefix: String,
    forceRedownload: Boolean = false,
    onProgress: (KangDownloadProgress) -> Unit,
  ): File = withContext(Dispatchers.IO) {
    val updatesDir = File(context.cacheDir, UPDATE_CACHE_DIR).apply { mkdirs() }
    val safeName = safeAssetFileName(asset.name)
    val targetFile = File(updatesDir, safeName)
    if (!forceRedownload && isCachedApkValid(targetFile, asset.size)) {
      val len = targetFile.length()
      onProgress(KangDownloadProgress(len, len))
      return@withContext targetFile
    }

    val downloadUrl = KangUpdateMirrors.applyMirror(asset.downloadUrl, mirrorPrefix)
    val tempFile = File(updatesDir, "$safeName.part")
    if (tempFile.exists()) tempFile.delete()

    val request = Request.Builder().url(downloadUrl).build()
    try {
      downloadClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          throw IOException("下载失败（HTTP ${response.code}）")
        }
        val body = response.body
        val total = body.contentLength().takeIf { it > 0L } ?: asset.size
        var bytesRead = 0L
        onProgress(KangDownloadProgress(0L, total))

        body.byteStream().use { input ->
          FileOutputStream(tempFile).use { output ->
            val buffer = ByteArray(32 * 1024)
            var lastEmit = 0L
            while (true) {
              currentCoroutineContext().ensureActive()
              val count = input.read(buffer)
              if (count == -1) break
              output.write(buffer, 0, count)
              bytesRead += count
              val now = System.currentTimeMillis()
              if (now - lastEmit >= 120L || (total > 0L && bytesRead >= total)) {
                lastEmit = now
                onProgress(KangDownloadProgress(bytesRead, total))
              }
            }
            output.flush()
          }
        }
        onProgress(KangDownloadProgress(bytesRead, total.coerceAtLeast(bytesRead)))
      }

      if (!isLikelyValidApk(tempFile)) {
        tempFile.delete()
        throw IOException("下载的文件不是有效的 APK（可能被镜像站拦截），请切换镜像站或使用浏览器下载")
      }
      if (targetFile.exists()) targetFile.delete()
      if (!tempFile.renameTo(targetFile)) {
        tempFile.copyTo(targetFile, overwrite = true)
        tempFile.delete()
      }
      targetFile
    } catch (e: Exception) {
      tempFile.delete()
      throw e
    }
  }

  fun buildInstallIntent(apkFile: File): Intent {
    val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", apkFile)
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(contentUri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }

  fun canRequestPackageInstalls(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      context.packageManager.canRequestPackageInstalls()
    } else {
      true
    }
  }

  fun buildUnknownSourcesIntent(): Intent {
    return Intent(
      android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
      Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }

  companion object {
    const val AUTO_CHECK_INTERVAL_MS = 60L * 60L * 1000L
    private const val UPDATE_CACHE_DIR = "kang_updates"

    fun isAutoCheckDue(lastCheckMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
      if (lastCheckMs <= 0L) return true
      if (nowMs < lastCheckMs) return true
      return nowMs - lastCheckMs >= AUTO_CHECK_INTERVAL_MS
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
      val rParts = remote.trim().removePrefix("v").removePrefix("V")
        .substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
      val cParts = current.trim().removePrefix("v").removePrefix("V")
        .substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
      val maxLen = maxOf(rParts.size, cParts.size)
      for (i in 0 until maxLen) {
        val r = rParts.getOrElse(i) { 0 }
        val c = cParts.getOrElse(i) { 0 }
        if (r > c) return true
        if (r < c) return false
      }
      return false
    }

    fun primaryDeviceAbi(): String = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()

    fun selectBestApkAsset(
      assets: List<KangReleaseAsset>,
      primaryAbi: String = primaryDeviceAbi(),
    ): KangReleaseAsset? {
      val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
      if (apks.isEmpty()) return null

      val abiTokens = when (primaryAbi.lowercase()) {
        "arm64-v8a" -> listOf("arm64-v8a", "arm64")
        "armeabi-v7a" -> listOf("armeabi-v7a", "armv7")
        "x86_64" -> listOf("x86_64", "x64")
        "x86" -> listOf("x86")
        else -> emptyList()
      }

      for (token in abiTokens) {
        val match = apks.firstOrNull { asset ->
          val lower = asset.name.lowercase()
          if (token == "x86") lower.contains("x86") && !lower.contains("x86_64")
          else lower.contains(token)
        }
        if (match != null) return match
      }

      return apks.firstOrNull { it.name.contains("universal", ignoreCase = true) } ?: apks.first()
    }

    fun isTrustedGitHubUrl(url: String?): Boolean {
      if (url.isNullOrBlank()) return false
      val uri = runCatching { URI(url) }.getOrNull() ?: return false
      if (!uri.scheme.equals("https", ignoreCase = true)) return false
      if (uri.rawUserInfo != null || uri.port != -1) return false
      val host = uri.host?.lowercase() ?: return false
      val path = uri.path.orEmpty()
      return when (host) {
        "github.com" -> path.startsWith("/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/")
        "objects.githubusercontent.com", "release-assets.githubusercontent.com" -> true
        else -> false
      }
    }

    fun sanitizeRelease(release: KangReleaseInfo): KangReleaseInfo {
      val safeHtml = release.htmlUrl.takeIf { isTrustedGitHubUrl(it) }
        ?: "$KANG_RELEASES_WEB_URL/tag/${release.tagName}"
      val safeAssets = release.assets.filter { isTrustedGitHubUrl(it.downloadUrl) }
      return release.copy(htmlUrl = safeHtml, assets = safeAssets)
    }

    internal fun parseReleaseFromLatestHtml(finalUrl: String, html: String): KangReleaseInfo? {
      val tagPattern = Regex("""/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases/tag/([A-Za-z0-9._-]+)""")
      val tag = tagPattern.find(finalUrl)?.groupValues?.getOrNull(1)
        ?: tagPattern.find(html)?.groupValues?.getOrNull(1)
        ?: return null
      val version = tag.removePrefix("v").removePrefix("V")

      // Look for actual APK download links in the page; if GitHub renders assets lazily,
      // synthesize standard Kang arm64 + universal release URLs for the discovered tag.
      val assetPattern = Regex("""/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases/download/[^"'\s<>]+\.apk""")
      val discoveredAssets = assetPattern.findAll(html)
        .map { it.value }
        .distinct()
        .map { path ->
          KangReleaseAsset(
            name = path.substringAfterLast('/'),
            downloadUrl = "https://github.com$path",
          )
        }
        .toList()

      val assets = if (discoveredAssets.isNotEmpty()) {
        discoveredAssets
      } else {
        listOf(
          KangReleaseAsset(
            name = "kang-$version-arm64.apk",
            downloadUrl = "https://github.com/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases/download/$tag/kang-$version-arm64.apk",
          ),
          KangReleaseAsset(
            name = "kang-$version-universal.apk",
            downloadUrl = "https://github.com/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases/download/$tag/kang-$version-universal.apk",
          ),
        )
      }

      return KangReleaseInfo(
        tagName = tag,
        name = "Kang $version",
        body = "已通过 GitHub Release 页面检测到新版本 $version，可点击下方按钮下载更新或查看完整发布说明。",
        htmlUrl = "https://github.com/$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO/releases/tag/$tag",
        assets = assets,
      )
    }

    private const val CACHED_APK_MAX_AGE_MS = 3L * 24L * 60L * 60L * 1000L

    internal fun safeAssetFileName(name: String): String {
      return name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "kang-update.apk" }
    }

    internal fun isCachedApkValid(file: File, expectedSize: Long): Boolean {
      if (!isLikelyValidApk(file)) return false
      if (expectedSize > 0L && file.length() != expectedSize) return false
      return true
    }

    internal fun shouldDeleteCachedFile(
      fileName: String,
      lastModifiedMs: Long,
      currentVersion: String,
      nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
      if (fileName.endsWith(".part", ignoreCase = true)) return true
      if (!fileName.endsWith(".apk", ignoreCase = true)) return false
      if (nowMs - lastModifiedMs > CACHED_APK_MAX_AGE_MS) return true
      val versionInName = Regex("""(\d+\.\d+(?:\.\d+)*)""").find(fileName)?.groupValues?.getOrNull(1)
        ?: return true
      return !isNewerVersion(versionInName, currentVersion)
    }

    private fun isLikelyValidApk(file: File): Boolean {
      if (!file.isFile || file.length() < 1024L * 100L) return false
      return runCatching {
        file.inputStream().use { input ->
          val header = ByteArray(4)
          input.read(header) == 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
        }
      }.getOrDefault(false)
    }

    internal fun formatNetworkError(error: Throwable?, usedMirror: Boolean): String {
      val hint = if (usedMirror) "可尝试切换其他镜像站或改用直连" else "如无法直连 GitHub，可选择下方镜像站后重试"
      return when (error) {
        is UnknownHostException -> "网络不可达或域名解析失败，$hint"
        is SocketTimeoutException -> "连接超时，$hint"
        else -> {
          val msg = error?.message.orEmpty()
          when {
            msg.contains("HTTP 403") || msg.contains("HTTP 429") -> "GitHub 接口请求次数受限，请稍后重试或切换镜像站"
            msg.contains("HTTP 404") -> "未找到发布版本，请稍后重试"
            msg.isNotBlank() -> "检查更新失败（$msg），$hint"
            else -> "检查更新失败，$hint"
          }
        }
      }
    }
  }
}
