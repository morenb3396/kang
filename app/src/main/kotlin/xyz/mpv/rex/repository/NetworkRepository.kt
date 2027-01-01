package xyz.mpv.rex.repository

import xyz.mpv.rex.database.dao.NetworkConnectionDao
import java.util.concurrent.ConcurrentHashMap

import xyz.mpv.rex.domain.network.ConnectionStatus
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.ui.browser.networkstreaming.clients.NetworkClient
import xyz.mpv.rex.ui.browser.networkstreaming.clients.NetworkClientFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mpv.rex.security.CredentialStore
import java.io.InputStream

/**
 * Repository for managing network connections and file browsing
 */
class NetworkRepository(
  private val dao: NetworkConnectionDao,
  private val credentialStore: CredentialStore,
) {
  // Active network clients
  private val activeClients = ConcurrentHashMap<Long, NetworkClient>()
  private val connectMutexes = ConcurrentHashMap<Long, Mutex>()

  private fun mutexFor(connectionId: Long): Mutex =
    connectMutexes.computeIfAbsent(connectionId) { Mutex() }

  // Connection statuses
  private val _connectionStatuses = MutableStateFlow<Map<Long, ConnectionStatus>>(emptyMap())
  val connectionStatuses: StateFlow<Map<Long, ConnectionStatus>> = _connectionStatuses.asStateFlow()

  /**
   * Get all saved connections as a Flow
   */
  fun getAllConnections(): Flow<List<NetworkConnection>> = dao.getAllConnections()

  /**
   * Get all saved connections with decrypted credentials.
   */
  suspend fun getAllConnectionsList(): List<NetworkConnection> = dao.getAllConnectionsList().map(::withCredential)

  /**
   * Get connections that should auto-connect on launch
   */
  suspend fun getAutoConnectConnections(): List<NetworkConnection> = dao.getAutoConnectConnections().map(::withCredential)

  /**
   * Get a connection by ID
   */
  suspend fun getConnectionById(id: Long): NetworkConnection? = dao.getConnectionById(id)?.let(::withCredential)

  /**
   * Find the saved SMB connection that owns `smb://[host]/[share]/…`, or null if none is saved.
   *
   * There is no query for this, so the (short) list is matched in Kotlin. Host names and SMB share
   * names are case-insensitive, and the saved share may or may not carry surrounding slashes.
   */
  suspend fun findSmbConnection(
    host: String,
    share: String,
  ): NetworkConnection? {
    fun normalizeHost(raw: String): String {
      val trimmed = raw.trim().removePrefix("smb://").trimEnd('/')
      return when {
        trimmed.startsWith('[') && trimmed.contains(']') -> trimmed.substringAfter('[').substringBefore(']')
        trimmed.count { it == ':' } > 1 -> trimmed
        else -> trimmed.substringBefore(':')
      }
    }

    val cleanHost = normalizeHost(host)
    val cleanShare = share.trim('/')
    val smbConnections = dao.getAllConnectionsList().filter {
      it.protocol == NetworkProtocol.SMB &&
        normalizeHost(it.host).equals(cleanHost, ignoreCase = true)
    }

    return (smbConnections.firstOrNull {
      it.smbShareName.equals(cleanShare, ignoreCase = true)
    } ?: smbConnections.firstOrNull {
      it.path.trim('/').isEmpty()
    }?.copy(path = cleanShare))?.let(::withCredential)
  }

  /**
   * Strips stray whitespace from the fields that address the server.
   *
   * A pasted or fat-fingered space in the username authenticates as a different (non-existent)
   * account, which surfaces as a confusing "share not found" rather than a login failure. The
   * password is deliberately left alone — spaces can be part of a real one.
   */
  private fun NetworkConnection.trimmed(): NetworkConnection =
    copy(
      name = name.trim(),
      host = host.trim(),
      username = username.trim(),
      path = path.trim(),
    )

  /**
   * Add a new connection
   */
  suspend fun addConnection(connection: NetworkConnection): Long {
    val password = connection.password.toCharArray()
    val id = dao.insert(connection.trimmed().copy(password = ""))
    if (!connection.isAnonymous && password.isNotEmpty()) credentialStore.put(id, password)
    return id
  }

  /**
   * Update an existing connection
   */
  suspend fun updateConnection(connection: NetworkConnection) {
    if (connection.isAnonymous) {
      credentialStore.remove(connection.id)
    } else if (connection.password.isNotEmpty()) {
      credentialStore.put(connection.id, connection.password.toCharArray())
    }
    dao.update(connection.trimmed().copy(password = ""))
    // Disconnect and remove cached client if it exists
    // This ensures the next connection uses the updated credentials
    activeClients[connection.id]?.let { client ->
      try {
        client.disconnect()
      } catch (e: Exception) {
        // Ignore errors during cleanup
      }
      activeClients.remove(connection.id)
      // Update status to disconnected
      updateConnectionStatus(
        connection.id,
        ConnectionStatus(
          connectionId = connection.id,
          isConnected = false,
          isConnecting = false,
        ),
      )
    }
  }

  /**
   * Delete a connection
   */
  suspend fun deleteConnection(connection: NetworkConnection) {
    credentialStore.remove(connection.id)
    dao.delete(connection)
    // Clean up connection status
    _connectionStatuses.value -= connection.id
    // Disconnect if active
    activeClients[connection.id]?.let { client ->
      try {
        client.disconnect()
      } catch (e: Exception) {
        // Ignore errors during cleanup
      }
      activeClients.remove(connection.id)
    }
  }

  /**
   * Connect to a network share. Concurrent calls for the same connection coalesce cleanly.
   * When [silent] is true (background warm-up on launch), failures do not surface an error banner.
   */
  suspend fun connect(
    connection: NetworkConnection,
    silent: Boolean = false,
    forceReconnect: Boolean = false,
  ): Result<Unit> = ensureConnected(connection, silent = silent, forceReconnect = forceReconnect).map {}

  /**
   * Returns a live, connected [NetworkClient] for [connection], connecting automatically on demand.
   */
  suspend fun ensureConnected(
    connection: NetworkConnection,
    silent: Boolean = false,
    forceReconnect: Boolean = false,
  ): Result<NetworkClient> {
    val dbConnection = if (connection.id > 0) dao.getConnectionById(connection.id) else null
    val resolvedConnection = dbConnection?.copy(
      path = connection.path.takeIf { it.isNotBlank() && it != "/" } ?: dbConnection.path,
      port = connection.port.takeIf { it > 0 } ?: dbConnection.port,
    )?.let(::withCredential) ?: withCredential(connection)

    if (!forceReconnect) {
      val fastExisting = activeClients[connection.id]
      if (fastExisting != null && fastExisting.isConnected() && fastExisting.connection.path == resolvedConnection.path) {
        if (_connectionStatuses.value[connection.id]?.isConnected != true) {
          updateConnectionStatus(
            connection.id,
            ConnectionStatus(connectionId = connection.id, isConnected = true, isConnecting = false),
          )
        }
        return Result.success(fastExisting)
      }
    }

    return mutexFor(connection.id).withLock {
      val existing = activeClients[connection.id]
      if (!forceReconnect && existing != null && existing.isConnected() && existing.connection.path == resolvedConnection.path) {
        if (_connectionStatuses.value[connection.id]?.isConnected != true) {
          updateConnectionStatus(
            connection.id,
            ConnectionStatus(connectionId = connection.id, isConnected = true, isConnecting = false),
          )
        }
        return@withLock Result.success(existing)
      }

      if (existing != null) {
        runCatching { existing.disconnect() }
        activeClients.remove(connection.id, existing)
      }

      updateConnectionStatus(
        connection.id,
        ConnectionStatus(
          connectionId = connection.id,
          isConnected = false,
          isConnecting = true,
        ),
      )

      try {
        val client = NetworkClientFactory.createClient(resolvedConnection)
        client.connect().getOrThrow()
        activeClients[connection.id] = client
        if (connection.id > 0) {
          runCatching { dao.updateLastConnected(connection.id, System.currentTimeMillis()) }
        }
        updateConnectionStatus(
          connection.id,
          ConnectionStatus(
            connectionId = connection.id,
            isConnected = true,
            isConnecting = false,
          ),
        )
        Result.success(client)
      } catch (cancelled: kotlinx.coroutines.CancellationException) {
        updateConnectionStatus(
          connection.id,
          ConnectionStatus(connectionId = connection.id, isConnected = false, isConnecting = false),
        )
        throw cancelled
      } catch (e: Exception) {
        updateConnectionStatus(
          connection.id,
          ConnectionStatus(
            connectionId = connection.id,
            isConnected = false,
            isConnecting = false,
            error = if (silent) null else (e.message ?: "连接失败"),
          ),
        )
        Result.failure(e)
      }
    }
  }

  /**
   * Disconnect from a network share
   */
  suspend fun disconnect(connection: NetworkConnection): Result<Unit> =
    try {
      // Get and disconnect the client
      activeClients[connection.id]?.let { client ->
        client.disconnect()
        activeClients.remove(connection.id)
      }

      // Update status to disconnected
      updateConnectionStatus(
        connection.id,
        ConnectionStatus(
          connectionId = connection.id,
          isConnected = false,
          isConnecting = false,
        ),
      )
      Result.success(Unit)
    } catch (e: Exception) {
      // Even if disconnect fails, update status
      updateConnectionStatus(
        connection.id,
        ConnectionStatus(
          connectionId = connection.id,
          isConnected = false,
          isConnecting = false,
          error = e.message,
        ),
      )
      Result.failure(e)
    }

  /**
   * List files in a directory on a network share, auto-connecting (and retrying once on stale session).
   */
  suspend fun listFiles(
    connection: NetworkConnection,
    path: String,
  ): Result<List<NetworkFile>> =
    try {
      if (connection.id <= 0) {
        val client = NetworkClientFactory.createClient(connection)
        try {
          client.connect().getOrThrow()
          client.listFiles(path)
        } finally {
          client.disconnect()
        }
      } else {
        val clientUsed = ensureConnected(connection).getOrThrow()
        try {
          clientUsed.listFiles(path).getOrThrow().let { Result.success(it) }
        } catch (e: Exception) {
          if (e is kotlinx.coroutines.CancellationException) throw e
          val refreshed = ensureConnected(connection, forceReconnect = activeClients[connection.id] === clientUsed).getOrThrow()
          refreshed.listFiles(path)
        }
      }
    } catch (e: Exception) {
      if (e is kotlinx.coroutines.CancellationException) throw e
      Result.failure(e)
    }

  /**
   * Get an active client for a connection
   */
  fun getActiveClient(connectionId: Long): NetworkClient? = activeClients[connectionId]

  /** Opens a read-only remote stream; callers own and must close the returned stream. */
  suspend fun openFile(connection: NetworkConnection, path: String): Result<InputStream> = runCatching {
    val clientUsed = ensureConnected(connection, silent = true).getOrThrow()
    try {
      clientUsed.getFileStream(path).getOrThrow()
    } catch (e: Exception) {
      if (e is kotlinx.coroutines.CancellationException) throw e
      // Reconnect once if this specific client went stale mid-flight.
      val refreshed = ensureConnected(
        connection = connection,
        silent = true,
        forceReconnect = activeClients[connection.id] === clientUsed,
      ).getOrThrow()
      refreshed.getFileStream(path).getOrThrow()
    }
  }

  /**
   * Fast single-read fetch of the first [maxBytes] of a remote file (e.g. 64 KiB EXIF thumbnail
   * header on SMB) without downloading multi-megabyte photos over the network.
   */
  suspend fun readFileHead(connection: NetworkConnection, path: String, maxBytes: Int): Result<ByteArray> = runCatching {
    val clientUsed = ensureConnected(connection, silent = true).getOrThrow()
    val smb = when (clientUsed) {
      is xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbClient -> clientUsed
      is xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbNegotiatingClient ->
        clientUsed.activeClient() as? xyz.mpv.rex.ui.browser.networkstreaming.clients.SmbClient
      else -> null
    }
    if (smb != null) {
      smb.readRange(path, 0L, maxBytes)
    } else {
      clientUsed.getFileStream(path).getOrThrow().use { stream ->
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 32 * 1024))
        val buf = ByteArray(16 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
          val n = stream.read(buf, 0, minOf(buf.size, remaining))
          if (n <= 0) break
          out.write(buf, 0, n)
          remaining -= n
        }
        out.toByteArray()
      }
    }
  }

  /** Writes (creates or overwrites) a small sync/config file on the remote share. */
  suspend fun writeFile(connection: NetworkConnection, path: String, bytes: ByteArray): Result<Unit> = runCatching {
    val clientUsed = ensureConnected(connection, silent = true).getOrThrow()
    try {
      clientUsed.writeFile(path, bytes).getOrThrow()
    } catch (e: Exception) {
      if (e is kotlinx.coroutines.CancellationException) throw e
      val refreshed = ensureConnected(
        connection = connection,
        silent = true,
        forceReconnect = activeClients[connection.id] === clientUsed,
      ).getOrThrow()
      refreshed.writeFile(path, bytes).getOrThrow()
    }
  }

  /**
   * Check if a connection is active
   */
  fun isConnected(connectionId: Long): Boolean = activeClients.containsKey(connectionId)

  /**
   * Disconnect all active connections
   */
  suspend fun disconnectAll() {
    activeClients.values.forEach { client ->
      try {
        client.disconnect()
      } catch (e: Exception) {
        // Ignore errors during cleanup
      }
    }
    activeClients.clear()
    _connectionStatuses.value = emptyMap()
  }

  /** One-time hardening for databases created by upstream REX versions. */
  suspend fun migrateLegacyCredentials() {
    dao.getAllConnectionsList().filter { it.password.isNotEmpty() }.forEach { connection ->
      if (!connection.isAnonymous) credentialStore.put(connection.id, connection.password.toCharArray())
      dao.update(connection.copy(password = ""))
    }
  }

  private fun updateConnectionStatus(
    connectionId: Long,
    status: ConnectionStatus,
  ) {
    _connectionStatuses.value += (connectionId to status)
  }

  private fun withCredential(connection: NetworkConnection): NetworkConnection =
    if (connection.isAnonymous) connection.copy(password = "")
    else connection.copy(password = connection.password.ifEmpty { credentialStore.get(connection.id) })
}
