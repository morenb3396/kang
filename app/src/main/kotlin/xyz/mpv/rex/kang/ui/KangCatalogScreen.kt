package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.kang.catalog.CatalogAvailability
import xyz.mpv.rex.kang.catalog.CatalogDirectory
import xyz.mpv.rex.kang.catalog.CatalogType
import xyz.mpv.rex.kang.catalog.KangThumbnailPriority
import xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.ProvideActiveThumbnailPage
import xyz.mpv.rex.kang.catalog.ThumbnailTier
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.ui.browser.networkstreaming.NetworkBrowserScreen
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.utils.media.MediaUtils

private sealed interface FavoriteRowItem {
  val rowKey: String

  data class MediaFile(
    val savedUri: String,
    val reference: SmbMediaReference,
    val name: String,
    val parentPath: String,
    val isImage: Boolean,
  ) : FavoriteRowItem {
    override val rowKey: String get() = "file:$savedUri"
  }

  data class Directory(
    val item: CatalogDirectory,
  ) : FavoriteRowItem {
    override val rowKey: String get() = "dir:${item.id}"
  }
}

@Composable
fun KangCatalogScreen() {
  ProvideActiveThumbnailPage(key = "kang_favorites") {
    KangFavoritesScreenBody()
  }
}

@Composable
private fun KangFavoritesScreenBody() {
  val database = koinInject<MpvExDatabase>()
  val repository = koinInject<NetworkRepository>()
  val thumbCache = koinInject<MemoryThumbnailLoader>()
  val thumbnails = koinInject<ThumbnailRepository>()
  val backstack = LocalBackStack.current
  val catalog by database.catalogDao().observeAll().collectAsState(initial = emptyList())
  val servers by repository.getAllConnections().collectAsState(initial = emptyList())
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val preferenceStore = koinInject<PreferenceStore>()
  val shortsFavorites = remember(preferenceStore) { preferenceStore.shortsFavorites() }
  val savedMedia by shortsFavorites.collectAsState()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = rememberIsActiveThumbnailPage()

  var galleryItem by remember { mutableStateOf<CatalogDirectory?>(null) }
  var galleryMode by remember { mutableStateOf<KangGalleryMode?>(null) }

  val serverById = remember(servers) { servers.associateBy { it.id } }
  val favoriteDirs = remember(catalog) { catalog.filter { it.favorite } }
  val favoriteMedia = remember(savedMedia) {
    savedMedia.sorted().mapNotNull { saved ->
      val ref = SmbMediaReference.fromUri(android.net.Uri.parse(saved)) ?: return@mapNotNull null
      val cleanPath = normalizeRemotePath(ref.path)
      val name = cleanPath.substringAfterLast('/').ifBlank { cleanPath }
      val parent = cleanPath.substringBeforeLast('/', "")
      FavoriteRowItem.MediaFile(
        savedUri = saved,
        reference = ref,
        name = name,
        parentPath = parent,
        isImage = MediaKinds.isImage(name),
      )
    }
  }
  val favoriteImages = remember(favoriteMedia) {
    favoriteMedia.filter { it.isImage }.map { it.savedUri to KangImageItem(it.reference.connectionId, it.reference.path) }
  }
  val rows = remember(favoriteMedia, favoriteDirs) {
    buildList<FavoriteRowItem>(favoriteMedia.size + favoriteDirs.size) {
      addAll(favoriteMedia)
      favoriteDirs.forEach { add(FavoriteRowItem.Directory(it)) }
    }
  }

  val listState = rememberLazyListState()
  val navHeight = LocalNavigationBarHeight.current

  LaunchedEffect(Unit) {
    MainScreen.scrollToTopRequest.collect { tabId ->
      if (tabId == "favorites") {
        listState.animateScrollToItem(0)
      }
    }
  }

  // Viewport lookahead prefetch: pre-warms the next 4 favorited items below the fold at PREFETCH tier.
  LaunchedEffect(listState, rows, serverById, isPageActive) {
    if (!isPageActive || rows.isEmpty()) return@LaunchedEffect
    snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
      .collect { lastVisible ->
        delay(80L)
        for (lookahead in 1..4) {
          val row = rows.getOrNull(lastVisible + lookahead) ?: continue
          when (row) {
            is FavoriteRowItem.MediaFile -> {
              val conn = serverById[row.reference.connectionId] ?: continue
              if (row.isImage) {
                val key = "${conn.id}:320:0:${row.reference.path}"
                if (thumbCache.get(key) == null && thumbCache.getOrLoadFromDisk(key) == null) {
                  runCatching {
                    val bmp = loadSmbImageBitmap(
                      repository = repository,
                      connection = conn,
                      path = row.reference.path,
                      target = 320,
                      pageToken = pageToken,
                      tier = ThumbnailTier.PREFETCH,
                    )
                    thumbCache.putAndPersist(key, bmp)
                  }
                }
              } else if (thumbnails.getThumbnailViaProxyFromMemory(conn.id, row.reference.path, 320) == null) {
                runCatching {
                  thumbnails.getThumbnailViaProxy(
                    path = row.reference.path,
                    name = row.name,
                    size = -1L,
                    connection = conn,
                    dimension = 320,
                    pageToken = pageToken,
                    tier = ThumbnailTier.PREFETCH,
                  )
                }
              }
            }
            is FavoriteRowItem.Directory -> {
              val conn = serverById[row.item.serverId] ?: continue
              if (row.item.availability != CatalogAvailability.AVAILABLE) continue
              val cacheKey = "catalog:${row.item.id}:${row.item.generation}"
              if (thumbCache.get(cacheKey) == null && thumbCache.getOrLoadFromDisk(cacheKey) == null) {
                runCatching {
                  val loaded = KangThumbnailPriority.withForegroundLoad(pageToken, ThumbnailTier.PREFETCH) {
                    KangThumbnailPriority.catalogCoverPool.withPermit(pageToken, ThumbnailTier.PREFETCH) {
                      findCatalogCover(row.item, conn, repository, thumbnails, thumbCache, pageToken, ThumbnailTier.PREFETCH)
                    }
                  }
                  if (loaded != null) thumbCache.putAndPersist(cacheKey, loaded)
                }
              }
            }
          }
        }
      }
  }

  Column(
    Modifier
      .fillMaxSize()
      .safeDrawingPadding()
      .padding(horizontal = 14.dp)
      .padding(top = 12.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 2.dp, vertical = 4.dp),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "收藏",
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
      )
      if (rows.isNotEmpty()) {
        Text(
          text = "共 ${rows.size} 项",
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(bottom = 3.dp),
        )
      }
    }

    if (rows.isEmpty()) {
      Box(Modifier.fillMaxSize().padding(bottom = navHeight), contentAlignment = Alignment.Center) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.padding(horizontal = 28.dp),
        ) {
          Box(
            Modifier
              .size(52.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              Icons.Default.Favorite,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(24.dp),
            )
          }
          Text(
            text = "还没有收藏内容",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "在播放器、shorts、图片浏览或文件夹顶部点击爱心即可收藏",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = navHeight + 18.dp),
      ) {
        items(rows, key = { it.rowKey }) { row ->
          when (row) {
            is FavoriteRowItem.MediaFile -> {
              val server = serverById[row.reference.connectionId]
              CompactFavoriteMediaRow(
                item = row,
                server = server,
                repository = repository,
                onClick = {
                  if (server == null) return@CompactFavoriteMediaRow
                  if (row.isImage) {
                    val idx = favoriteImages.indexOfFirst { it.first == row.savedUri }
                    if (idx >= 0 && favoriteImages.isNotEmpty()) {
                      backstack.openImageDeck(favoriteImages.map { it.second }, idx)
                    } else {
                      backstack.openRecentMedia(row.savedUri, context, "favorite")
                    }
                  } else {
                    MediaUtils.playFile(row.savedUri, context, "favorite")
                  }
                },
                onRemoveFavorite = {
                  shortsFavorites.set(shortsFavorites.get() - row.savedUri)
                },
              )
            }

            is FavoriteRowItem.Directory -> {
              val item = row.item
              val server = serverById[item.serverId]
              CompactFavoriteDirectoryRow(
                item = item,
                connection = server,
                repository = repository,
                onOpen = {
                  server?.let { conn ->
                    if (item.type == CatalogType.IMAGES) {
                      galleryMode = null
                      galleryItem = item
                    } else {
                      backstack.add(NetworkBrowserScreen(conn.id, conn.name, item.path))
                    }
                  }
                },
                onManga = if (item.imageCount > 0 && item.availability == CatalogAvailability.AVAILABLE) ({
                  galleryMode = KangGalleryMode.MANGA
                  galleryItem = item
                }) else null,
                onRemoveFavorite = {
                  scope.launch { database.catalogDao().setFavorite(item.id, false) }
                },
              )
            }
          }
        }
      }
    }
  }

  galleryItem?.let { item ->
    serverById[item.serverId]?.let { server ->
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
}

@Composable
private fun CompactFavoriteMediaRow(
  item: FavoriteRowItem.MediaFile,
  server: NetworkConnection?,
  repository: NetworkRepository,
  onClick: () -> Unit,
  onRemoveFavorite: () -> Unit,
) {
  val subtitle = remember(server?.name, item.parentPath) {
    val host = server?.name ?: "服务器不可用"
    val folder = item.parentPath.substringAfterLast('/', "").ifBlank { item.parentPath }
    if (folder.isNotBlank()) "$host · $folder" else host
  }
  val shape = RoundedCornerShape(16.dp)

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .kangGlass(shape, tier = KangGlassTier.Card)
      .clip(shape)
      .kangJellyClickable(enabled = server != null, targetScale = 0.978f, onClick = onClick),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 8.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
      FavoriteMediaThumb(
        item = item,
        connection = server,
        repository = repository,
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(
          text = item.name,
          style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      IconButton(
        onClick = onRemoveFavorite,
        modifier = Modifier.size(36.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Favorite,
          contentDescription = if (item.isImage) "取消收藏图片" else "取消收藏视频",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}

@Composable
private fun FavoriteMediaThumb(
  item: FavoriteRowItem.MediaFile,
  connection: NetworkConnection?,
  repository: NetworkRepository,
) {
  val thumbModifier = Modifier
    .size(width = 78.dp, height = 56.dp)
    .clip(RoundedCornerShape(10.dp))
    .background(MaterialTheme.colorScheme.surfaceContainerHighest)

  Box(modifier = thumbModifier, contentAlignment = Alignment.Center) {
    if (connection == null) {
      Icon(
        imageVector = if (item.isImage) Icons.Default.Image else Icons.Default.Movie,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(22.dp),
      )
    } else if (item.isImage) {
      RemoteImage(
        connection = connection,
        path = item.reference.path,
        repository = repository,
        target = 320,
        modifier = Modifier.fillMaxSize(),
        thumbnail = true,
      )
    } else {
      CompactVideoThumb(
        connection = connection,
        path = item.reference.path,
        name = item.name,
        repository = repository,
      )
    }
    ThumbBadge(
      label = if (item.isImage) "图" else "视频",
      modifier = Modifier
        .align(Alignment.BottomStart)
        .padding(4.dp),
    )
  }
}

@Composable
private fun CompactVideoThumb(
  connection: NetworkConnection,
  path: String,
  name: String,
  repository: NetworkRepository,
) {
  val thumbnails = koinInject<ThumbnailRepository>()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = rememberIsActiveThumbnailPage()
  val connectionStatuses by repository.connectionStatuses.collectAsState()
  val isOnline = connectionStatuses[connection.id]?.isConnected == true
  var bitmap by remember(connection.id, path) {
    mutableStateOf(thumbnails.getThumbnailViaProxyFromMemory(connection.id, path, 320))
  }

  LaunchedEffect(connection.id, path, isOnline, isPageActive) {
    if (bitmap != null || !isPageActive) return@LaunchedEffect
    val loaded = thumbnails.getThumbnailViaProxy(
      path = path,
      name = name,
      size = -1L,
      connection = connection,
      dimension = 320,
      pageToken = pageToken,
    )
    if (loaded != null) {
      bitmap = loaded
    }
  }

  val frame = bitmap
  if (frame != null) {
    Image(
      bitmap = frame.asImageBitmap(),
      contentDescription = null,
      modifier = Modifier.fillMaxSize(),
      contentScale = ContentScale.Crop,
    )
  } else {
    Icon(
      imageVector = Icons.Default.PlayArrow,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
      modifier = Modifier.size(24.dp),
    )
  }
}

@Composable
private fun CompactFavoriteDirectoryRow(
  item: CatalogDirectory,
  connection: NetworkConnection?,
  repository: NetworkRepository,
  onOpen: () -> Unit,
  onManga: (() -> Unit)?,
  onRemoveFavorite: () -> Unit,
) {
  val metaLine = remember(item.imageCount, item.videoCount, item.path, connection?.name) {
    val countText = when {
      item.imageCount > 0 && item.videoCount > 0 -> "${item.imageCount}图 · ${item.videoCount}视频"
      item.imageCount > 0 -> "${item.imageCount}张图片"
      item.videoCount > 0 -> "${item.videoCount}个视频"
      else -> connection?.name ?: "目录"
    }
    val folderPath = item.path.ifBlank { "/" }
    "$countText · $folderPath"
  }
  val shape = RoundedCornerShape(16.dp)

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .kangGlass(shape, tier = KangGlassTier.Card)
      .clip(shape)
      .kangJellyClickable(
        enabled = item.availability == CatalogAvailability.AVAILABLE && connection != null,
        targetScale = 0.978f,
        onClick = onOpen,
      ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 8.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
      CatalogCover(item, connection, repository)
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(
          text = item.displayName,
          modifier = Modifier.basicMarquee(),
          style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = metaLine,
          style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (onManga != null) {
        Surface(
          onClick = onManga,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = "漫画模式", modifier = Modifier.size(13.dp))
            Text("漫画", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
          }
        }
      }
      IconButton(
        onClick = onRemoveFavorite,
        modifier = Modifier.size(36.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Favorite,
          contentDescription = "取消收藏目录",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}

@Composable
private fun ThumbBadge(
  label: String,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(4.dp))
      .background(Color.Black.copy(alpha = 0.56f))
      .padding(horizontal = 4.dp, vertical = 1.dp),
  ) {
    Text(
      text = label,
      color = Color.White,
      fontSize = 9.sp,
      lineHeight = 11.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}

@Composable
private fun CatalogCover(item: CatalogDirectory, connection: NetworkConnection?, repository: NetworkRepository) {
  val cache = koinInject<MemoryThumbnailLoader>()
  val thumbnails = koinInject<ThumbnailRepository>()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = rememberIsActiveThumbnailPage()
  val connectionStatuses by repository.connectionStatuses.collectAsState()
  val isOnline = connection?.id?.let { connectionStatuses[it]?.isConnected } == true
  val cacheKey = "catalog:${item.id}:${item.generation}"
  val cachedInitial = remember(cacheKey) { cache.get(cacheKey) }
  var cover by remember(cacheKey) { mutableStateOf(cachedInitial) }

  LaunchedEffect(cacheKey, connection?.id, item.availability, isOnline, isPageActive) {
    if (cover != null) return@LaunchedEffect
    cache.getOrLoadFromDisk(cacheKey)?.let {
      cover = it
      return@LaunchedEffect
    }
    if (!isPageActive) return@LaunchedEffect
    if (connection == null || item.availability != CatalogAvailability.AVAILABLE) return@LaunchedEffect
    var loaded: Bitmap? = null
    for (attempt in 0..1) {
      loaded = try {
        withContext(Dispatchers.IO) {
          KangThumbnailPriority.withForegroundLoad(pageToken, ThumbnailTier.VISIBLE) {
            KangThumbnailPriority.catalogCoverPool.withPermit(pageToken, ThumbnailTier.VISIBLE) {
              findCatalogCover(item, connection, repository, thumbnails, cache, pageToken, ThumbnailTier.VISIBLE)
            }
          }
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (_: Exception) {
        null
      }
      if (loaded != null) break
      if (attempt == 0) delay(300L)
    }
    if (loaded != null) {
      cache.putAndPersist(cacheKey, loaded)
      cover = loaded
    }
  }
  Box(
    Modifier
      .size(width = 78.dp, height = 56.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(MaterialTheme.colorScheme.secondaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    val bitmap = cover
    if (bitmap != null) {
      Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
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
        modifier = Modifier.size(22.dp),
      )
    }
    ThumbBadge(
      label = "目录",
      modifier = Modifier
        .align(Alignment.BottomStart)
        .padding(4.dp),
    )
  }
}

private suspend fun findCatalogCover(
  item: CatalogDirectory,
  connection: NetworkConnection,
  repository: NetworkRepository,
  thumbnails: ThumbnailRepository,
  cache: MemoryThumbnailLoader,
  pageToken: Long,
  tier: ThumbnailTier,
): Bitmap? {
  val folderKey = "${connection.id}|${normalizeRemotePath(item.path)}"

  // Fast path: reuse previously resolved cover file path to skip SMB directory BFS completely!
  cache.getResolvedCoverPath(folderKey)?.let { rememberedPath ->
    val decoded = if (MediaKinds.isImage(rememberedPath)) {
      runCatching {
        loadSmbImageBitmap(repository, connection, rememberedPath, 384, pageToken = pageToken, tier = tier)
      }.getOrNull()
    } else {
      thumbnails.getThumbnailViaProxy(
        path = rememberedPath,
        name = rememberedPath.substringAfterLast('/'),
        size = -1L,
        connection = connection,
        dimension = 384,
        pageToken = pageToken,
        tier = tier,
      )
    }
    if (decoded != null) return decoded
    cache.removeResolvedCoverPath(folderKey)
  }

  val pending = ArrayDeque(listOf(normalizeRemotePath(item.path)))
  val visited = mutableSetOf<String>()
  val candidateVideos = mutableListOf<NetworkFile>()
  val maxFoldersToInspect = 6

  // Pass 1: Prefer direct image covers first (EXIF fast path = ~8ms!).
  while (pending.isNotEmpty() && visited.size < maxFoldersToInspect) {
    kotlin.coroutines.coroutineContext.ensureActive()
    val path = pending.removeFirst()
    if (!visited.add(path)) continue
    val entries = repository.listFiles(connection, path.ifBlank { "/" }).getOrNull() ?: continue
    val files = entries.filterNot { it.isDirectory }.sortedBy { it.name.lowercase() }

    val images = files.filter { !it.isHidden && MediaKinds.isImage(it.name) }.take(3)
    for (image in images) {
      val decoded = runCatching {
        loadSmbImageBitmap(repository, connection, image.path, 384, pageToken = pageToken, tier = tier)
      }.getOrNull()
      if (decoded != null) {
        cache.putResolvedCoverPath(folderKey, image.path)
        return decoded
      }
    }

    if (candidateVideos.size < 2) {
      candidateVideos += files.filter { !it.isHidden && MediaKinds.isVideo(it.name) }.take(2 - candidateVideos.size)
    }

    if (item.imageCount == 0 && candidateVideos.isNotEmpty()) {
      for (video in candidateVideos) {
        thumbnails.getThumbnailViaProxy(
          video.path, video.name, video.size, connection, 384, pageToken = pageToken, tier = tier,
        )?.let {
          cache.putResolvedCoverPath(folderKey, video.path)
          return it
        }
      }
      candidateVideos.clear()
    }

    entries.asSequence()
      .filter { it.isDirectory && !it.isHidden && it.name != "." && it.name != ".." }
      .sortedBy { it.name.lowercase() }
      .forEach { pending.addLast(normalizeRemotePath(it.path)) }
  }

  // Pass 2: Fallback to video thumbnail if mixed directory images failed or weren't found near root.
  for (video in candidateVideos) {
    kotlin.coroutines.coroutineContext.ensureActive()
    thumbnails.getThumbnailViaProxy(
      video.path, video.name, video.size, connection, 384, pageToken = pageToken, tier = tier,
    )?.let {
      cache.putResolvedCoverPath(folderKey, video.path)
      return it
    }
  }
  return null
}
