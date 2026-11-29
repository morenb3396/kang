package xyz.mpv.rex.kang.catalog

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mpv.rex.R
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.smbInitialPath
import xyz.mpv.rex.repository.NetworkRepository

class CatalogScanCoordinator(
  private val context: Context,
  private val scanner: CatalogScanner,
  private val scanRootDao: ScanRootDao,
  private val repository: NetworkRepository,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var active: Job? = null

  fun start(server: NetworkConnection) {
    if (active?.isActive == true) return
    ContextCompat.startForegroundService(context, Intent(context, CatalogScanService::class.java))
    active = scope.launch {
      try {
        val secured = repository.getConnectionById(server.id) ?: return@launch
        decodeRoots(server.scanRootsJson).ifEmpty { listOf(secured.smbInitialPath) }.forEach { path ->
          val normalized = normalizeRemotePath(path)
          val root = ScanRoot("${server.id}:$normalized", server.id, normalized, server.name)
          scanRootDao.upsert(root)
          scanner.scan(root, RemoteDirectorySource { repository.listFiles(secured, it).getOrThrow() })
        }
      } finally {
        context.stopService(Intent(context, CatalogScanService::class.java))
      }
    }
  }

  fun isOnUnmeteredLocalNetwork(): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
      capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
  }

  fun pause() = scanner.pause()
  fun resume() = scanner.resume()
  fun cancel() { active?.cancel() }

  private fun decodeRoots(value: String): List<String> = runCatching {
    Json.decodeFromString(ListSerializer(String.serializer()), value)
  }.getOrDefault(emptyList())
}

class CatalogScanService : Service() {
  override fun onCreate() {
    super.onCreate()
    val manager = getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      manager.createNotificationChannel(NotificationChannel(CHANNEL, "目录扫描", NotificationManager.IMPORTANCE_LOW))
    }
    val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_launcher_monochrome)
      .setContentTitle("kang 正在扫描媒体目录")
      .setContentText("可在收藏页查看进度、暂停或取消")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .build()
    startForeground(NOTIFICATION_ID, notification)
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private companion object {
    const val CHANNEL = "kang_catalog_scan"
    const val NOTIFICATION_ID = 4102
  }
}
