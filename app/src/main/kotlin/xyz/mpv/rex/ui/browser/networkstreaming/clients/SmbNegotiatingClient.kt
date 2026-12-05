package xyz.mpv.rex.ui.browser.networkstreaming.clients

import android.net.Uri
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import java.io.InputStream

/** Tries secure SMB2/3 first and only falls back to SMB1 after explicit opt-in. */
class SmbNegotiatingClient(override val connection: NetworkConnection) : NetworkClient {
  private var delegate: NetworkClient = SmbClient(connection)

  override suspend fun connect(): Result<Unit> {
    val modern = delegate.connect()
    if (modern.isSuccess || !connection.allowSmb1) return modern
    delegate.disconnect()
    delegate = LegacySmb1Client(connection)
    return delegate.connect()
  }

  override suspend fun disconnect() = delegate.disconnect()
  override fun isConnected() = delegate.isConnected()
  override suspend fun listFiles(path: String): Result<List<NetworkFile>> = delegate.listFiles(path)
  override suspend fun getFileStream(path: String): Result<InputStream> = delegate.getFileStream(path)
  override suspend fun getFileUri(path: String): Result<Uri> = delegate.getFileUri(path)
  override suspend fun getFileSize(path: String): Result<Long> = delegate.getFileSize(path)
  override suspend fun writeFile(path: String, bytes: ByteArray): Result<Unit> = delegate.writeFile(path, bytes)

  /** Exposes the negotiated implementation to the local seek proxy without leaking it to UI code. */
  internal suspend fun activeClient(): NetworkClient {
    if (!isConnected()) connect().getOrThrow()
    return delegate
  }
}
