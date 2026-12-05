package xyz.mpv.rex.kang.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.smbInitialPath
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.ui.browser.networkstreaming.clients.NetworkClientFactory
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

private val extrasJson = Json { ignoreUnknownKeys = true }

// --- Manga Reading Progress Store (Preference-backed, no Room migration) ---

@Serializable
data class MangaProgressEntry(
  val pageIndex: Int,
  val totalPages: Int,
  val updatedAtMs: Long,
)

private const val MAX_MANGA_PROGRESS_ENTRIES = 200

fun PreferenceStore.kangMangaProgressJson(): Preference<String> =
  getString("kang_manga_progress_v1", "{}")

object KangMangaProgressStore {
  fun folderKey(serverId: Long, rootPath: String): String =
    "$serverId:${normalizeRemotePath(rootPath)}"

  fun decode(raw: String): Map<String, MangaProgressEntry> {
    if (raw.isBlank()) return emptyMap()
    return runCatching {
      extrasJson.decodeFromString(
        MapSerializer(String.serializer(), MangaProgressEntry.serializer()),
        raw,
      )
    }.getOrDefault(emptyMap())
  }

  fun encode(map: Map<String, MangaProgressEntry>): String {
    val trimmed = if (map.size > MAX_MANGA_PROGRESS_ENTRIES) {
      map.entries
        .sortedByDescending { it.value.updatedAtMs }
        .take(MAX_MANGA_PROGRESS_ENTRIES)
        .associate { it.key to it.value }
    } else {
      map
    }
    return extrasJson.encodeToString(
      MapSerializer(String.serializer(), MangaProgressEntry.serializer()),
      trimmed,
    )
  }

  fun getSavedPage(prefs: PreferenceStore, serverId: Long, rootPath: String): MangaProgressEntry? {
    val key = folderKey(serverId, rootPath)
    return decode(prefs.kangMangaProgressJson().get())[key]
  }

  fun savePage(
    prefs: PreferenceStore,
    serverId: Long,
    rootPath: String,
    pageIndex: Int,
    totalPages: Int,
    nowMs: Long = System.currentTimeMillis(),
  ) {
    val pref = prefs.kangMangaProgressJson()
    val current = decode(pref.get()).toMutableMap()
    val key = folderKey(serverId, rootPath)
    if (pageIndex <= 0) {
      current.remove(key)
    } else {
      current[key] = MangaProgressEntry(
        pageIndex = pageIndex,
        totalPages = totalPages,
        updatedAtMs = nowMs,
      )
    }
    pref.set(encode(current))
  }
}

// --- Pinned SMB Folders Store (Quick Shortcuts on Home) ---

@Serializable
data class KangPinnedFolder(
  val serverId: Long,
  val serverName: String,
  val path: String,
  val displayName: String,
  val pinnedAtMs: Long = 0L,
) {
  val key: String get() = "$serverId:${normalizeRemotePath(path)}"
}

fun PreferenceStore.kangPinnedFoldersJson(): Preference<String> =
  getString("kang_pinned_smb_folders_v1", "[]")

object KangPinnedFoldersStore {
  fun decode(raw: String): List<KangPinnedFolder> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
      extrasJson.decodeFromString(ListSerializer(KangPinnedFolder.serializer()), raw)
    }.getOrDefault(emptyList())
  }

  fun encode(list: List<KangPinnedFolder>): String =
    extrasJson.encodeToString(ListSerializer(KangPinnedFolder.serializer()), list)

  fun observe(prefs: PreferenceStore): Flow<List<KangPinnedFolder>> =
    prefs.kangPinnedFoldersJson().changes().map { decode(it) }

  fun isPinned(list: List<KangPinnedFolder>, serverId: Long, path: String): Boolean {
    val target = "$serverId:${normalizeRemotePath(path)}"
    return list.any { it.key == target }
  }

  fun toggle(
    prefs: PreferenceStore,
    serverId: Long,
    serverName: String,
    path: String,
    nowMs: Long = System.currentTimeMillis(),
  ): Boolean {
    val pref = prefs.kangPinnedFoldersJson()
    val normalized = normalizeRemotePath(path)
    val current = decode(pref.get())
    val targetKey = "$serverId:$normalized"
    return if (current.any { it.key == targetKey }) {
      pref.set(encode(current.filterNot { it.key == targetKey }))
      false
    } else {
      val label = normalized.trim('/').substringAfterLast('/').ifBlank { serverName }
      val entry = KangPinnedFolder(
        serverId = serverId,
        serverName = serverName,
        path = normalized,
        displayName = label,
        pinnedAtMs = nowMs,
      )
      pref.set(encode(listOf(entry) + current.filterNot { it.key == targetKey }))
      true
    }
  }

  fun remove(prefs: PreferenceStore, serverId: Long, path: String) {
    val pref = prefs.kangPinnedFoldersJson()
    val targetKey = "$serverId:${normalizeRemotePath(path)}"
    val current = decode(pref.get())
    pref.set(encode(current.filterNot { it.key == targetKey }))
  }
}

// --- LAN SMB Host Discovery & Connection Test ---

data class DiscoveredSmbHost(
  val ip: String,
  val hostName: String?,
  val latencyMs: Long,
)

data class SmbConnectionTestResult(
  val success: Boolean,
  val latencyMs: Long,
  val message: String,
)

object SmbLanTools {
  fun localIpv4Prefix(context: Context): Pair<String, String>? {
    // 1. Prefer active Wi-Fi / Ethernet LinkProperties IPv4 address.
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val active = cm?.activeNetwork
    val caps = active?.let { cm.getNetworkCapabilities(it) }
    val isLocalTransport = caps != null && (
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
      )
    if (isLocalTransport) {
      val lp: LinkProperties? = cm.getLinkProperties(active)
      val addr = lp?.linkAddresses
        ?.mapNotNull { it.address as? Inet4Address }
        ?.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
      if (addr != null) {
        val ip = addr.hostAddress.orEmpty()
        val prefix = ip.substringBeforeLast('.', "")
        if (prefix.count { it == '.' } == 2) return prefix to ip
      }
    }

    // 2. Fallback to inspecting site-local IPv4 network interfaces.
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
    for (ni in interfaces) {
      if (!ni.isUp || ni.isLoopback) continue
      val addr = ni.inetAddresses.toList()
        .filterIsInstance<Inet4Address>()
        .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
      if (addr != null) {
        val ip = addr.hostAddress.orEmpty()
        val prefix = ip.substringBeforeLast('.', "")
        if (prefix.count { it == '.' } == 2) return prefix to ip
      }
    }
    return null
  }

  /**
   * Scans the local /24 subnet for hosts listening on SMB port 445.
   * Uses bounded concurrency so a full /24 scan finishes in ~1.5s without exhausting sockets.
   */
  suspend fun discoverSmbHosts(context: Context, port: Int = 445): List<DiscoveredSmbHost> =
    withContext(Dispatchers.IO) {
      val (prefix, selfIp) = localIpv4Prefix(context) ?: return@withContext emptyList()
      val limiter = Semaphore(48)
      coroutineScope {
        (1..254).map { hostByte ->
          async {
            val candidateIp = "$prefix.$hostByte"
            if (candidateIp == selfIp) return@async null
            limiter.withPermit {
              val started = SystemClock.elapsedRealtime()
              val reachable = runCatching {
                Socket().use { socket ->
                  socket.connect(InetSocketAddress(candidateIp, port), 260)
                  true
                }
              }.getOrDefault(false)
              if (!reachable) return@withPermit null
              val latency = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
              val hostName = withTimeoutOrNull(350L) {
                runCatching {
                  val resolved = InetAddress.getByName(candidateIp).canonicalHostName
                  resolved.takeIf { it.isNotBlank() && it != candidateIp }
                }.getOrNull()
              }
              DiscoveredSmbHost(ip = candidateIp, hostName = hostName, latencyMs = latency)
            }
          }
        }.awaitAll().filterNotNull().sortedBy { it.latencyMs }
      }
    }

  suspend fun testConnection(connection: NetworkConnection): SmbConnectionTestResult =
    withContext(Dispatchers.IO) {
      val started = SystemClock.elapsedRealtime()
      val client = NetworkClientFactory.createClient(connection)
      try {
        val connectResult = client.connect()
        if (connectResult.isFailure) {
          val err = connectResult.exceptionOrNull()
          return@withContext SmbConnectionTestResult(
            success = false,
            latencyMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L),
            message = formatSmbTestError(err),
          )
        }
        val initialPath = if (connection.protocol == xyz.mpv.rex.domain.network.NetworkProtocol.SMB) {
          connection.smbInitialPath
        } else {
          connection.path.ifBlank { "/" }
        }
        val listResult = client.listFiles(initialPath)
        val latency = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
        listResult.fold(
          onSuccess = { files ->
            SmbConnectionTestResult(
              success = true,
              latencyMs = latency,
              message = "连接成功（${latency} ms · 读取到 ${files.size} 项）",
            )
          },
          onFailure = { err ->
            SmbConnectionTestResult(
              success = false,
              latencyMs = latency,
              message = formatSmbTestError(err),
            )
          },
        )
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (e: Exception) {
        SmbConnectionTestResult(
          success = false,
          latencyMs = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L),
          message = formatSmbTestError(e),
        )
      } finally {
        runCatching { client.disconnect() }
      }
    }

  internal fun formatSmbTestError(error: Throwable?): String {
    val chain = generateSequence(error) { it.cause }.toList()
    val msg = chain.mapNotNull { it.message }.joinToString(" ")
    val lower = msg.lowercase()
    return when {
      lower.contains("status_logon_failure") || lower.contains("authentication") -> "账号或密码错误，请检查凭据"
      lower.contains("status_bad_network_name") -> "共享名不存在，请检查路径第一段是否为正确的共享名"
      lower.contains("status_access_denied") -> "拒绝访问该共享或子目录，请检查 NAS 权限"
      lower.contains("status_object_name_not_found") || lower.contains("status_object_path_not_found") -> "子目录路径不存在，请检查路径拼写"
      lower.contains("timeout") -> "连接超时，请确认设备在同一局域网且端口正确"
      lower.contains("refused") -> "连接被拒绝，请检查主机 IP 与端口（SMB 默认 445）"
      lower.contains("请填写 smb 共享名") -> error?.message ?: "请填写 SMB 共享名"
      msg.isNotBlank() -> "连接失败：${error?.message ?: msg}"
      else -> "连接失败，请检查地址、共享名和网络状态"
    }
  }
}
