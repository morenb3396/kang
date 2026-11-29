package xyz.mpv.rex.kang.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.SmbAuthMode
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.domain.network.smbInitialPath

@Serializable
data class SmbServerConfig(
  val name: String,
  val host: String,
  val port: Int = 445,
  val shareName: String,
  val initialPath: String = "",
  val username: String = "",
  val domain: String = "",
  val authMode: SmbAuthMode = SmbAuthMode.PASSWORD,
  val scanRoots: List<String> = emptyList(),
  val allowSmb1: Boolean = false,
)

/** Portable server configuration. Passwords are deliberately absent from this wire format. */
@Serializable
data class KangServerExport(
  val format: String = "kang-server-config",
  val version: Int = 1,
  val servers: List<SmbServerConfig>,
)

object ServerConfigCodec {
  private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

  fun encode(connections: List<NetworkConnection>): String = json.encodeToString(
    KangServerExport.serializer(),
    KangServerExport(servers = connections.filter { it.protocol == NetworkProtocol.SMB }.map { it.toPortable() }),
  )

  fun decode(value: String): List<NetworkConnection> =
    json.decodeFromString(KangServerExport.serializer(), value).servers.map { it.toConnection() }

  private fun NetworkConnection.toPortable() = SmbServerConfig(
    name = name,
    host = host,
    port = port,
    shareName = smbShareName,
    initialPath = smbInitialPath,
    username = username,
    domain = domain,
    authMode = authMode,
    scanRoots = runCatching {
      json.decodeFromString(ListSerializer(String.serializer()), scanRootsJson)
    }.getOrDefault(emptyList()),
    allowSmb1 = allowSmb1,
  )

  private fun SmbServerConfig.toConnection() = NetworkConnection(
    name = name,
    protocol = NetworkProtocol.SMB,
    host = host,
    port = port,
    username = username,
    password = "",
    path = listOf(shareName.trim('/'), initialPath.trim('/')).filter(String::isNotEmpty).joinToString("/"),
    isAnonymous = authMode == SmbAuthMode.GUEST,
    domain = domain,
    authMode = authMode,
    scanRootsJson = json.encodeToString(ListSerializer(String.serializer()), scanRoots),
    allowSmb1 = allowSmb1,
  )
}
