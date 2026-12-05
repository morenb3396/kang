package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.kang.catalog.CatalogAvailability
import xyz.mpv.rex.kang.catalog.CatalogDirectory
import xyz.mpv.rex.kang.catalog.CatalogScanner
import xyz.mpv.rex.kang.catalog.CatalogScanCoordinator
import xyz.mpv.rex.kang.catalog.CatalogType
import xyz.mpv.rex.kang.catalog.ScanStatus
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.ui.browser.networkstreaming.NetworkBrowserScreen
import xyz.mpv.rex.ui.browser.cards.NetworkVideoCard
import xyz.mpv.rex.preferences.UiPreferences
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.utils.media.MediaUtils
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.theme.kangGlass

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
  val context = LocalContext.current
  val preferenceStore = koinInject<PreferenceStore>()
  val shortsFavorites = remember(preferenceStore) { preferenceStore.shortsFavorites() }
  val savedMedia by shortsFavorites.collectAsState()
  val uiPreferences = koinInject<UiPreferences>()
  val uiSettings by remember(uiPreferences) { uiPreferences.observeUiSettings() }
    .collectAsState(initial = uiPreferences.getUiSettings())
  var type by remember { mutableStateOf<CatalogType?>(null) }
  var favoritesOnly by remember { mutableStateOf(false) }
  var galleryItem by remember { mutableStateOf<CatalogDirectory?>(null) }
  var galleryMode by remember { mutableStateOf<KangGalleryMode?>(null) }
  var cellularPending by remember { mutableStateOf<NetworkConnection?>(null) }
  var showScanMenu by remember { mutableStateOf(false) }
  val visible = catalog.filter { (!favoritesOnly || it.favorite) && (type == null || it.type == type) }
  val favoriteMedia = remember(savedMedia, type) {
    savedMedia.sorted().mapNotNull { saved ->
      val reference = SmbMediaReference.fromUri(android.net.Uri.parse(saved)) ?: return@mapNotNull null
      val fileType = if (MediaKinds.isImage(reference.path)) CatalogType.IMAGES else CatalogType.VIDEOS
      if (type == null || type == fileType) saved to reference else null
    }
  }
  val favoriteImages = remember(favoriteMedia) {
    favoriteMedia.mapNotNull { (saved, ref) ->
      if (MediaKinds.isImage(ref.path.substringAfterLast('/'))) saved to KangImageItem(ref.connectionId, ref.path)
      else null
    }
  }
  val navHeight = LocalNavigationBarHeight.current

  Column(
    Modifier
      .fillMaxSize()
      .safeDrawingPadding()
      .padding(horizontal = 16.dp)
      .padding(top = 14.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("收藏", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
          "已归纳 ${catalog.size} 个目录 · 收藏 ${savedMedia.size} 个文件",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (servers.isNotEmpty()) {
        Box {
          Surface(
            onClick = {
              if (servers.size == 1) {
                val server = servers.first()
                if (scanCoordinator.isOnUnmeteredLocalNetwork()) scanCoordinator.start(server)
                else cellularPending = server
              } else {
                showScanMenu = true
              }
            },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.86f),
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
              Text(
                if (servers.size == 1) "扫描目录" else "选择扫描",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
          DropdownMenu(expanded = showScanMenu, onDismissRequest = { showScanMenu = false }) {
            servers.forEach { server ->
              DropdownMenuItem(
                text = { Text("扫描 ${server.name}") },
                leadingIcon = { Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp)) },
                onClick = {
                  showScanMenu = false
                  if (scanCoordinator.isOnUnmeteredLocalNetwork()) scanCoordinator.start(server)
                  else cellularPending = server
                },
              )
            }
          }
        }
      }
    }

    Row(
      Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(top = 12.dp, bottom = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
      )
      FilterChip(
        selected = !favoritesOnly && type == null,
        onClick = { favoritesOnly = false; type = null },
        label = { Text("全部") },
        shape = CircleShape,
        colors = chipColors,
      )
      FilterChip(
        selected = favoritesOnly,
        onClick = { favoritesOnly = !favoritesOnly },
        label = { Text("已收藏") },
        shape = CircleShape,
        colors = chipColors,
      )
      FilterChip(
        selected = type == CatalogType.IMAGES,
        onClick = { type = type.toggle(CatalogType.IMAGES) },
        label = { Text("纯图片") },
        shape = CircleShape,
        colors = chipColors,
      )
      FilterChip(
        selected = type == CatalogType.VIDEOS,
        onClick = { type = type.toggle(CatalogType.VIDEOS) },
        label = { Text("纯视频") },
        shape = CircleShape,
        colors = chipColors,
      )
      FilterChip(
        selected = type == CatalogType.MIXED,
        onClick = { type = type.toggle(CatalogType.MIXED) },
        label = { Text("混合") },
        shape = CircleShape,
        colors = chipColors,
      )
    }

    if (scanJob.status == ScanStatus.RUNNING || scanJob.status == ScanStatus.PAUSED) {
      Box(
        Modifier
          .fillMaxWidth()
          .padding(bottom = 10.dp)
          .kangGlass(shape = RoundedCornerShape(24.dp), emphasized = true),
      ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(Modifier.padding(end = 12.dp).size(24.dp), strokeWidth = 2.5.dp)
          Column(Modifier.weight(1f)) {
            Text(
              if (scanJob.status == ScanStatus.PAUSED) "扫描已暂停" else "正在扫描",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(scanJob.currentPath.ifBlank { "准备目录…" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("已访问 ${scanJob.visitedDirectories} 个目录 · 归纳 ${scanJob.discoveredDirectories} 个", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
          }
          IconButton(onClick = { if (scanJob.status == ScanStatus.PAUSED) scanner.resume() else scanner.pause() }) {
            Icon(if (scanJob.status == ScanStatus.PAUSED) Icons.Default.PlayArrow else Icons.Default.Pause, "暂停或继续")
          }
          IconButton(onClick = scanCoordinator::cancel) { Icon(Icons.Default.Cancel, "取消扫描") }
        }
      }
    }

    if (visible.isEmpty() && favoriteMedia.isEmpty()) {
      Box(Modifier.fillMaxSize().padding(bottom = navHeight), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Box(
            Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
          }
          Text(
            if (servers.isEmpty()) "请先在首页添加 Samba 服务器" else "点击右上角「扫描目录」开始归纳",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = navHeight + 20.dp),
      ) {
        if (favoriteMedia.isNotEmpty()) {
          item(key = "favorite-media") {
            Text(
              "已收藏的文件",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.padding(start = 6.dp, top = 4.dp),
            )
          }
          items(favoriteMedia, key = { (saved, _) -> saved }) { (saved, reference) ->
            val server = servers.firstOrNull { it.id == reference.connectionId }
            val name = reference.path.substringAfterLast('/')
            val image = MediaKinds.isImage(name)
            Box(Modifier.fillMaxWidth().kangGlass(RoundedCornerShape(22.dp))) {
              Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                when {
                  server == null -> Text("$name · 服务器不可用", Modifier.weight(1f))
                  image -> Row(
                    Modifier.weight(1f).clip(MaterialTheme.shapes.large)
                      .clickable(role = Role.Button) {
                        val idx = favoriteImages.indexOfFirst { it.first == saved }
                        if (idx >= 0 && favoriteImages.isNotEmpty()) {
                          backstack.openImageDeck(favoriteImages.map { it.second }, idx)
                        } else {
                          backstack.openRecentMedia(saved, context, "favorite")
                        }
                      }
                      .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    RemoteImage(server, reference.path, repository, 512,
                      Modifier.size(width = 96.dp, height = 60.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                      thumbnail = true,
                    )
                    Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                  }
                  else -> NetworkVideoCard(
                      file = NetworkFile(name, reference.path, -1L, false),
                      connection = server,
                      uiSettings = uiSettings,
                      onClick = { MediaUtils.playFile(saved, context, "favorite") },
                      modifier = Modifier.weight(1f),
                    )
                }
                IconButton(onClick = { shortsFavorites.set(shortsFavorites.get() - saved) }) {
                  Icon(Icons.Default.Favorite, if (image) "取消收藏图片" else "取消收藏视频", tint = MaterialTheme.colorScheme.primary)
                }
              }
            }
          }
        }
        items(visible, key = { it.id }) { item ->
          CatalogCard(
            item = item,
            connection = servers.firstOrNull { it.id == item.serverId },
            repository = repository,
            onOpen = {
              servers.firstOrNull { it.id == item.serverId }?.let { server ->
                if (item.type == CatalogType.IMAGES) {
                  galleryMode = null
                  galleryItem = item
                } else {
                  backstack.add(NetworkBrowserScreen(server.id, server.name, item.path))
                }
              }
            },
            onManga = if (item.imageCount > 0) ({
              galleryMode = KangGalleryMode.MANGA
              galleryItem = item
            }) else null,
            onGallery = if (item.type == CatalogType.MIXED) ({
              galleryMode = null
              galleryItem = item
            }) else null,
            onFavorite = { favorite -> scope.launch { database.catalogDao().setFavorite(item.id, favorite) } },
          )
        }
      }
    }
  }
  galleryItem?.let { item ->
    servers.firstOrNull { it.id == item.serverId }?.let { server ->
      KangImageGallery(
        connection = server,
        rootPath = item.path,
        repository = repository,
        onDismiss = {
          galleryItem = null
          galleryMode = null
        },
        initialMode = galleryMode,
      )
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
  connection: NetworkConnection?,
  repository: NetworkRepository,
  onOpen: () -> Unit,
  onManga: (() -> Unit)?,
  onGallery: (() -> Unit)?,
  onFavorite: (Boolean) -> Unit,
) {
  Card(
    modifier = Modifier.kangGlass(MaterialTheme.shapes.extraLarge)
      .clickable(enabled = item.availability == CatalogAvailability.AVAILABLE, onClick = onOpen),
    colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
    shape = MaterialTheme.shapes.extraLarge,
  ) {
    Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
      CatalogCover(item, connection, repository)
      Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
        Text(item.displayName, Modifier.basicMarquee(), maxLines = 1, style = MaterialTheme.typography.titleMedium)
        Text(item.path, Modifier.basicMarquee(), maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${item.imageCount} 张图片 · ${item.videoCount} 个视频")
      }
      if (onManga != null && item.availability == CatalogAvailability.AVAILABLE) {
        IconButton(onClick = onManga) {
          Icon(Icons.AutoMirrored.Filled.MenuBook, "漫画模式", tint = MaterialTheme.colorScheme.primary)
        }
      }
      if (onGallery != null && item.availability == CatalogAvailability.AVAILABLE) {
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

private val catalogCoverRequests = Semaphore(3)

@Composable
private fun CatalogCover(item: CatalogDirectory, connection: NetworkConnection?, repository: NetworkRepository) {
  val cache = koinInject<MemoryThumbnailLoader>()
  val thumbnails = koinInject<ThumbnailRepository>()
  val cacheKey = "catalog:${item.id}:${item.generation}"
  val cover by produceState<Bitmap?>(null, cacheKey, connection, item.availability) {
    value = null
    if (connection == null || item.availability != CatalogAvailability.AVAILABLE) return@produceState
    value = cache.get(cacheKey) ?: try {
      withContext(Dispatchers.IO) {
        catalogCoverRequests.withPermit {
          findCatalogCover(item, connection, repository, thumbnails)
        }
      }?.also { cache.put(cacheKey, it) }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (_: Exception) {
      null
    }
  }
  Box(
    Modifier.size(width = 112.dp, height = 96.dp).clip(MaterialTheme.shapes.medium)
      .background(MaterialTheme.colorScheme.secondaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    val bitmap = cover
    if (bitmap != null) {
      Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    } else {
      Icon(
        when {
          item.availability == CatalogAvailability.UNAVAILABLE -> Icons.Default.BrokenImage
          item.type == CatalogType.IMAGES -> Icons.Default.Image
          item.type == CatalogType.VIDEOS -> Icons.Default.Movie
          else -> Icons.Default.Folder
        },
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
      )
    }
  }
}

private suspend fun findCatalogCover(
  item: CatalogDirectory,
  connection: NetworkConnection,
  repository: NetworkRepository,
  thumbnails: ThumbnailRepository,
): Bitmap? {
  val pending = ArrayDeque(listOf(normalizeRemotePath(item.path)))
  val visited = mutableSetOf<String>()
  var image: NetworkFile? = null
  var attemptedVideos = 0
  while (pending.isNotEmpty()) {
    kotlin.coroutines.coroutineContext.ensureActive()
    val path = pending.removeFirst()
    if (!visited.add(path)) continue
    val entries = repository.listFiles(connection, path.ifBlank { "/" }).getOrNull() ?: continue
    val files = entries.filterNot { it.isDirectory }.sortedBy { it.name.lowercase() }
    if (image == null && item.imageCount > 0) image = files.firstOrNull { MediaKinds.isImage(it.name) }
    if (attemptedVideos < 2 && item.videoCount > 0) {
      for (video in files.filter { MediaKinds.isVideo(it.name) }.take(2 - attemptedVideos)) {
        attemptedVideos++
        thumbnails.getThumbnailViaProxy(video.path, video.name, video.size, connection, 512)?.let { return it }
      }
    }
    if ((item.videoCount == 0 || attemptedVideos >= minOf(item.videoCount, 2)) &&
      (image != null || item.imageCount == 0)
    ) break
    entries.asSequence().filter { it.isDirectory && !it.isHidden && it.name != "." && it.name != ".." }
      .sortedBy { it.name.lowercase() }.forEach { pending.addLast(normalizeRemotePath(it.path)) }
  }
  return image?.let { loadSmbImageBitmap(repository, connection, it.path, 512) }
}

private fun CatalogType?.toggle(target: CatalogType): CatalogType? = if (this == target) null else target

