package xyz.mpv.rex.ui.browser.networkstreaming.clients

import android.net.Uri
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.domain.network.NetworkFile
import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Properties

/** Isolated SMB1 implementation. This class is reachable only when allowSmb1 is true. */
class LegacySmb1Client(connection: NetworkConnection) : BaseNetworkClient(connection) {
  private var context: CIFSContext? = null
  private var connected = false
  private val share = connection.smbShareName

  override suspend fun performConnect() {
    require(connection.allowSmb1) { "SMB1 必须由用户显式开启" }
    require(share.isNotBlank() && !share.contains('/')) { "需要填写共享名" }
    val properties = Properties().apply {
      setProperty("jcifs.smb.client.minVersion", "SMB1")
      setProperty("jcifs.smb.client.maxVersion", "SMB1")
      setProperty("jcifs.smb.client.responseTimeout", "30000")
      setProperty("jcifs.smb.client.soTimeout", "35000")
    }
    val base = BaseContext(PropertyConfiguration(properties))
    context = if (connection.isAnonymous) base
    else base.withCredentials(NtlmPasswordAuthenticator(connection.domain, connection.username, connection.password))
    SmbFile(url("", isDirectory = true), context).use { it.list() }
    connected = true
  }

  override suspend fun performDisconnect() { connected = false; context = null }
  override fun checkIsConnected() = connected && context != null

  override suspend fun performListFiles(path: String): List<NetworkFile> =
    SmbFile(url(path, isDirectory = true), requireNotNull(context)).use { directory ->
      directory.listFiles().map { file ->
        val name = file.name.trimEnd('/')
        NetworkFile(
          name = name,
          path = listOf(path.trim('/'), name).filter(String::isNotBlank).joinToString("/"),
          size = if (file.isFile) file.length() else 0,
          isDirectory = file.isDirectory,
          lastModified = file.lastModified(),
          isHidden = file.isHidden || name.startsWith('.'),
        )
      }
    }

  override suspend fun performGetFileStream(path: String): InputStream =
    SmbFile(url(path, isDirectory = false), requireNotNull(context)).inputStream

  override suspend fun performGetFileUri(path: String): Uri = Uri.parse(url(path, isDirectory = false))
  override suspend fun performGetFileSize(path: String): Long =
    SmbFile(url(path, isDirectory = false), requireNotNull(context)).use { it.length() }

  private fun url(path: String, isDirectory: Boolean): String {
    val safePath = (listOf(share) + path.trim('/').split('/').filter(String::isNotEmpty)).joinToString("/") {
      URLEncoder.encode(it, StandardCharsets.UTF_8.name()).replace("+", "%20")
    }
    val host = connection.host.let { if (':' in it && !it.startsWith('[')) "[$it]" else it }
    val base = "smb://$host:${connection.port}/$safePath"
    return if (isDirectory) "$base/" else base
  }
}
