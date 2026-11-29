package xyz.mpv.rex.domain.network

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents a network connection configuration
 */
@Entity(tableName = "network_connections")
data class NetworkConnection(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  val name: String,
  val protocol: NetworkProtocol,
  val host: String,
  val port: Int,
  val username: String = "",
  val password: String = "",
  val path: String = "/",
  val isAnonymous: Boolean = false,
  val lastConnected: Long = 0,
  val autoConnect: Boolean = false,
  val useHttps: Boolean = false,  // For WebDAV: use HTTPS instead of HTTP
  val domain: String = "",
  val authMode: SmbAuthMode = if (isAnonymous) SmbAuthMode.GUEST else SmbAuthMode.PASSWORD,
  val scanRootsJson: String = "[]",
  val allowSmb1: Boolean = false,
)

enum class SmbAuthMode {
  PASSWORD,
  DOMAIN,
  GUEST,
}

val NetworkConnection.smbShareName: String
  get() = path.replace('\\', '/').trim('/').substringBefore('/')

val NetworkConnection.smbInitialPath: String
  get() = path.replace('\\', '/').trim('/').substringAfter('/', "")

/**
 * Supported network protocols
 */
enum class NetworkProtocol(val displayName: String, val defaultPort: Int) {
  SMB("SMB", 445),
  FTP("FTP", 21),
  WEBDAV("WebDAV", 80),
}

/**
 * Runtime status of a network connection
 */
data class ConnectionStatus(
  val connectionId: Long,
  val isConnected: Boolean = false,
  val isConnecting: Boolean = false,
  val error: String? = null,
)
