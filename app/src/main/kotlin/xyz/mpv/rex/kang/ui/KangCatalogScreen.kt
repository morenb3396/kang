package xyz.mpv.rex.kang.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.kang.catalog.CatalogAvailability
import xyz.mpv.rex.kang.catalog.CatalogDirectory
import xyz.mpv.rex.kang.catalog.CatalogScanner
import xyz.mpv.rex.kang.catalog.CatalogScanCoordinator
import xyz.mpv.rex.kang.catalog.CatalogType
import xyz.mpv.rex.kang.catalog.ScanStatus
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.ui.browser.networkstreaming.NetworkBrowserScreen
import xyz.mpv.rex.ui.utils.LocalBackStack

@Composable
fun KangCatalogScreen() {
  val database = koinInject<MpvExDatabase>()
  val repository = koinInject<NetworkRepository>()
  val scanner = koinInject<CatalogScanner>()
  val scanCoordinator = koinInject<CatalogScanCoordinator>()
  val backstack = LocalBackStack.current
  val catalog by database.catalogDao().observeAll().collectAsState(initial = emptyList())
  val servers by repository.getAllConnections().collectAsState(initial = emptyList())
  val scanJob by scanner.job.collectAsState()
  val scope = rememberCoroutineScope()
  var type by remember { mutableStateOf<CatalogType?>(null) }
  var favoritesOnly by remember { mutableStateOf(false) }
  var galleryItem by remember { mutableStateOf<CatalogDirectory?>(null) }
  var cellularPending by remember { mutableStateOf<NetworkConnection?>(null) }
  val visible = catalog.filter { (!favoritesOnly || it.favorite) && (type == null || it.type == type) }

  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp)) {
    Text("收藏", style = MaterialTheme.typography.displaySmall)
    Text("扫描并归纳 Samba 中的图片与视频目录", color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(
      Modifier.fillMaxWidth().padding(top = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      FilterChip(favoritesOnly, { favoritesOnly = !favoritesOnly }, label = { Text("已收藏") })
      FilterChip(type == CatalogType.IMAGES, { type = type.toggle(CatalogType.IMAGES) }, label = { Text("纯图片") })
      FilterChip(type == CatalogType.VIDEOS, { type = type.toggle(CatalogType.VIDEOS) }, label = { Text("纯视频") })
      FilterChip(type == CatalogType.MIXED, { type = type.toggle(CatalogType.MIXED) }, label = { Text("混合") })
    }
    if (scanJob.status == ScanStatus.RUNNING || scanJob.status == ScanStatus.PAUSED) {
      Card(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
      ) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(Modifier.padding(end = 12.dp))
          Column(Modifier.weight(1f)) {
            Text(if (scanJob.status == ScanStatus.PAUSED) "扫描已暂停" else "正在扫描")
            Text(scanJob.currentPath.ifBlank { "准备目录…" }, maxLines = 1, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text("已访问 ${scanJob.visitedDirectories} 个目录 · 归纳 ${scanJob.discoveredDirectories} 个")
          }
          IconButton(onClick = { if (scanJob.status == ScanStatus.PAUSED) scanner.resume() else scanner.pause() }) {
            Icon(if (scanJob.status == ScanStatus.PAUSED) Icons.Default.PlayArrow else Icons.Default.Pause, "暂停或继续")
          }
          IconButton(onClick = scanCoordinator::cancel) { Icon(Icons.Default.Cancel, "取消扫描") }
        }
      }
    }
    FlowRow(
      Modifier.fillMaxWidth().padding(vertical = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      servers.forEach { server ->
        AssistChip(
          onClick = {
            if (scanCoordinator.isOnUnmeteredLocalNetwork()) scanCoordinator.start(server)
            else cellularPending = server
          },
          label = { Text("扫描 ${server.name}") },
          leadingIcon = { Icon(Icons.Default.Refresh, null) },
        )
      }
    }
    if (visible.isEmpty()) {
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
          Text(if (servers.isEmpty()) "请先在首页添加 Samba 服务器" else "选择上方服务器开始扫描")
        }
      }
    } else {
      LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(visible, key = { it.id }) { item ->
          CatalogCard(
            item = item,
            onOpen = {
              servers.firstOrNull { it.id == item.serverId }?.let { server ->
                if (item.type == CatalogType.IMAGES) {
                  galleryItem = item
                } else {
                  backstack.add(NetworkBrowserScreen(server.id, server.name, item.path))
                }
              }
            },
            onGallery = if (item.type == CatalogType.MIXED) ({ galleryItem = item }) else null,
            onFavorite = { favorite -> scope.launch { database.catalogDao().setFavorite(item.id, favorite) } },
          )
        }
      }
    }
  }
  galleryItem?.let { item ->
    servers.firstOrNull { it.id == item.serverId }?.let { server ->
      KangImageGallery(server, item.path, repository, onDismiss = { galleryItem = null })
    }
  }
  cellularPending?.let { server ->
    AlertDialog(
      onDismissRequest = { cellularPending = null },
      title = { Text("当前不是 Wi‑Fi 网络") },
      text = { Text("扫描可能产生大量流量，并且 Samba 通常只能在本地网络或 VPN 中访问。仍要继续吗？") },
      confirmButton = {
        Button(onClick = { cellularPending = null; scanCoordinator.start(server) }) { Text("继续扫描") }
      },
      dismissButton = {
        Button(onClick = { cellularPending = null }) { Text("取消") }
      },
    )
  }
}

@Composable
private fun CatalogCard(
  item: CatalogDirectory,
  onOpen: () -> Unit,
  onGallery: (() -> Unit)?,
  onFavorite: (Boolean) -> Unit,
) {
  Card(
    modifier = Modifier.clickable(enabled = item.availability == CatalogAvailability.AVAILABLE, onClick = onOpen),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    shape = MaterialTheme.shapes.extraLarge,
  ) {
    Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(
        when {
          item.availability == CatalogAvailability.UNAVAILABLE -> Icons.Default.BrokenImage
          item.type == CatalogType.IMAGES -> Icons.Default.Image
          item.type == CatalogType.VIDEOS -> Icons.Default.Movie
          else -> Icons.Default.Folder
        },
        contentDescription = null,
        tint = if (item.availability == CatalogAvailability.UNAVAILABLE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
      )
      Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
        Text(item.displayName, style = MaterialTheme.typography.titleMedium)
        Text(item.path, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${item.imageCount} 张图片 · ${item.videoCount} 个视频")
      }
      if (onGallery != null) {
        IconButton(onClick = onGallery) {
          Icon(Icons.Default.Image, "查看图片")
        }
      }
      IconButton(onClick = { onFavorite(!item.favorite) }) {
        Icon(if (item.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "收藏")
      }
    }
  }
}

private fun CatalogType?.toggle(target: CatalogType): CatalogType? = if (this == target) null else target

