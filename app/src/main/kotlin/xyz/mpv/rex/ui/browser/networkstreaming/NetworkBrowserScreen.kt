package xyz.mpv.rex.ui.browser.networkstreaming

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.KangLiquidButton
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.database.dao.NetworkConnectionDao
import xyz.mpv.rex.database.entities.PlaybackStateEntity
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.naturalPathComparator
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.server.KangPinnedFoldersStore
import xyz.mpv.rex.kang.ui.KangGalleryMode
import xyz.mpv.rex.kang.ui.KangImageGallery
import xyz.mpv.rex.kang.ui.RemoteImage
import xyz.mpv.rex.preferences.UiSettings
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.presentation.components.pullrefresh.PullRefreshBox
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.browser.cards.NetworkFolderCard
import xyz.mpv.rex.ui.browser.cards.NetworkVideoCard
import xyz.mpv.rex.ui.browser.components.BrowserTopBar
import xyz.mpv.rex.ui.browser.components.FastScrollbar
import xyz.mpv.rex.ui.browser.dialogs.NetworkSortDialog
import xyz.mpv.rex.ui.browser.states.EmptyState
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.storage.FileTypeUtils
import java.io.File

@Serializable
data class NetworkBrowserScreen(
  val connectionId: Long,
  val connectionName: String,
  val currentPath: String = "/",
) : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    xyz.mpv.rex.kang.catalog.ProvideActiveThumbnailPage(key = connectionId to currentPath) {
      xyz.mpv.rex.ui.theme.KangAmbientBackdropContainer {
        ContentBody()
      }
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun ContentBody() {
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val database = koinInject<MpvExDatabase>()
    val preferenceStore = koinInject<PreferenceStore>()

    val viewModel: NetworkBrowserViewModel =
      viewModel(
        key = "NetworkBrowser_${connectionId}_$currentPath",
        factory =
          NetworkBrowserViewModel.factory(
            context.applicationContext as android.app.Application,
            connectionId,
            currentPath,
          ),
      )

    val filesState = viewModel.items.collectAsState()
    val files = filesState.value
    var searchOpen by rememberSaveable(connectionId, currentPath) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(connectionId, currentPath) { mutableStateOf("") }

    val filteredFiles = remember(files, searchQuery) {
      val q = searchQuery.trim()
      if (q.isEmpty()) files else files.filter { it.name.contains(q, ignoreCase = true) }
    }
    val folders = remember(filteredFiles) { filteredFiles.filter { it.isDirectory } }
    val videos = remember(filteredFiles) {
      filteredFiles.filter { !it.isDirectory && FileTypeUtils.isMediaFile(File(it.name)) }
    }
    val images = remember(filteredFiles) {
      filteredFiles
        .filter { !it.isDirectory && MediaKinds.isImage(it.name) }
        .sortedWith { a, b -> naturalPathComparator.compare(a.path, b.path) }
    }

    val pinnedFolders by remember(preferenceStore) { KangPinnedFoldersStore.observe(preferenceStore) }
      .collectAsState(initial = emptyList())
    val isCurrentPinned = remember(pinnedFolders, connectionId, currentPath) {
      KangPinnedFoldersStore.isPinned(pinnedFolders, connectionId, currentPath)
    }
    val catalogDirs by remember(database) { database.catalogDao().observeAll() }
      .collectAsState(initial = emptyList())
    val normalizedPath = remember(currentPath) { normalizeRemotePath(currentPath) }
    val currentCatalogId = remember(connectionId, normalizedPath) {
      xyz.mpv.rex.kang.catalog.stableCatalogId(connectionId, normalizedPath)
    }
    val existingCatalogDir = remember(catalogDirs, currentCatalogId) {
      catalogDirs.firstOrNull { it.id == currentCatalogId }
    }
    val isCurrentFavorited = existingCatalogDir?.favorite == true
    val favoriteScope = androidx.compose.runtime.rememberCoroutineScope()

    var selectedImage by remember(connectionId, currentPath) { mutableStateOf<NetworkFile?>(null) }
    var galleryLaunchMode by remember(connectionId, currentPath) { mutableStateOf<KangGalleryMode?>(null) }
    val repository = koinInject<NetworkRepository>()
    val isLoading by viewModel.isLoading.collectAsState()
    val uiSettings by viewModel.uiSettings.collectAsState()
    val error by viewModel.error.collectAsState()

    val isRefreshing = remember { mutableStateOf(false) }
    val sortDialogOpen = rememberSaveable { mutableStateOf(false) }

    val topBarTitle = remember(normalizedPath, connectionName) {
      normalizedPath.trim('/').substringAfterLast('/').ifBlank { connectionName }
    }

    LaunchedEffect(connectionId, currentPath) {
      viewModel.loadData()
    }

    BackHandler {
      if (searchOpen) {
        searchOpen = false
        searchQuery = ""
      } else {
        backstack.navigateBack()
      }
    }

    Scaffold(
      containerColor = androidx.compose.ui.graphics.Color.Transparent,
      contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
      topBar = {
        BrowserTopBar(
          title = topBarTitle,
          isInSelectionMode = false,
          selectedCount = 0,
          totalCount = 0,
          onBackClick = { backstack.navigateBack() },
          onCancelSelection = {},
          onSortClick = { sortDialogOpen.value = true },
          onSearchClick = {
            searchOpen = !searchOpen
            if (!searchOpen) searchQuery = ""
          },
          onSettingsClick = {
            backstack.add(xyz.mpv.rex.kang.ui.KangSettingsRoute)
          },
          onDeleteClick = null,
          onRenameClick = null,
          isSingleSelection = false,
          onInfoClick = null,
          onPlayClick = null,
          onSelectAll = null,
          onInvertSelection = null,
          onDeselectAll = null,
        )
      },
    ) { padding ->
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(padding),
      ) {
        NetworkBreadcrumbBar(
          connectionName = connectionName,
          currentPath = normalizedPath,
          isPinned = isCurrentPinned,
          isFavorited = isCurrentFavorited,
          onNavigateToPath = { targetPath ->
            if (normalizeRemotePath(targetPath) == normalizedPath) return@NetworkBreadcrumbBar
            val targetNorm = normalizeRemotePath(targetPath)
            val existingIdx = backstack.indexOfLast { screen ->
              screen is NetworkBrowserScreen &&
                screen.connectionId == connectionId &&
                normalizeRemotePath(screen.currentPath) == targetNorm
            }
            if (existingIdx >= 0) {
              while (backstack.lastIndex > existingIdx) {
                backstack.removeAt(backstack.lastIndex)
              }
            } else {
              backstack.add(
                NetworkBrowserScreen(
                  connectionId = connectionId,
                  connectionName = connectionName,
                  currentPath = targetNorm.ifEmpty { "/" },
                ),
              )
            }
          },
          onToggleFavorite = {
            val nowFav = !isCurrentFavorited
            favoriteScope.launch(kotlinx.coroutines.Dispatchers.IO) {
              val existing = existingCatalogDir
              if (existing != null) {
                database.catalogDao().setFavorite(existing.id, nowFav)
              } else {
                val imgCount = images.size
                val vidCount = videos.size
                val catalogType = when {
                  imgCount > 0 && vidCount > 0 -> xyz.mpv.rex.kang.catalog.CatalogType.MIXED
                  imgCount > 0 -> xyz.mpv.rex.kang.catalog.CatalogType.IMAGES
                  else -> xyz.mpv.rex.kang.catalog.CatalogType.VIDEOS
                }
                val now = System.currentTimeMillis()
                database.catalogDao().upsertAll(
                  listOf(
                    xyz.mpv.rex.kang.catalog.CatalogDirectory(
                      id = currentCatalogId,
                      rootId = "manual:$connectionId",
                      serverId = connectionId,
                      path = normalizedPath,
                      displayName = topBarTitle,
                      type = catalogType,
                      imageCount = imgCount,
                      videoCount = vidCount,
                      favorite = nowFav,
                      availability = xyz.mpv.rex.kang.catalog.CatalogAvailability.AVAILABLE,
                      lastSuccessfulScan = now,
                      generation = now,
                    ),
                  ),
                )
              }
            }
            Toast.makeText(
              context,
              if (nowFav) "已收藏该目录" else "已取消收藏目录",
              Toast.LENGTH_SHORT,
            ).show()
          },
          onTogglePin = {
            val nowPinned = KangPinnedFoldersStore.toggle(
              prefs = preferenceStore,
              serverId = connectionId,
              serverName = connectionName,
              path = normalizedPath,
            )
            Toast.makeText(
              context,
              if (nowPinned) "已置顶到首页「快捷目录」" else "已取消首页置顶",
              Toast.LENGTH_SHORT,
            ).show()
          },
        )

        AnimatedVisibility(visible = searchOpen) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 6.dp)
              .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome),
          ) {
            OutlinedTextField(
              value = searchQuery,
              onValueChange = { searchQuery = it },
              placeholder = { Text("搜索当前目录的文件夹、视频或图片…") },
              leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
              trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                  IconButton(onClick = { searchQuery = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = "清空", modifier = Modifier.size(18.dp))
                  }
                }
              },
              singleLine = true,
              shape = CircleShape,
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
              ),
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }

        NetworkBrowserContent(
          folders = folders,
          videos = videos,
          images = images,
          connectionId = connectionId,
          connectionName = connectionName,
          isLoading = isLoading && files.isEmpty(),
          uiSettings = uiSettings,
          isRefreshing = isRefreshing,
          error = error,
          searchQuery = searchQuery.trim(),
          onRefresh = { viewModel.loadData() },
          onFolderClick = { folder ->
            backstack.add(
              NetworkBrowserScreen(
                connectionId = connectionId,
                connectionName = connectionName,
                currentPath = folder.path,
              ),
            )
          },
          onVideoClick = { video ->
            viewModel.playVideo(video)
          },
          onImageClick = {
            galleryLaunchMode = KangGalleryMode.SINGLE
            selectedImage = it
          },
          onMangaModeClick = {
            images.firstOrNull()?.let { first ->
              galleryLaunchMode = KangGalleryMode.MANGA
              selectedImage = first
            }
          },
          modifier = Modifier.weight(1f),
        )
      }
    }

    selectedImage?.let { image ->
      val server by androidx.compose.runtime.produceState<NetworkConnection?>(null, connectionId) {
        value = repository.getConnectionById(connectionId)
      }
      server?.let {
        KangImageGallery(
          connection = it,
          rootPath = normalizedPath,
          repository = repository,
          onDismiss = {
            selectedImage = null
            galleryLaunchMode = null
          },
          directoryImages = images.map(NetworkFile::path),
          initialImage = image.path,
          initialMode = galleryLaunchMode,
        )
      }
    }

    NetworkSortDialog(
      isOpen = sortDialogOpen.value,
      onDismiss = { sortDialogOpen.value = false },
    )
  }
}

@Composable
private fun NetworkBreadcrumbBar(
  connectionName: String,
  currentPath: String,
  isPinned: Boolean,
  isFavorited: Boolean,
  onNavigateToPath: (String) -> Unit,
  onToggleFavorite: () -> Unit,
  onTogglePin: () -> Unit,
) {
  val segments = remember(currentPath) {
    currentPath.trim('/').split('/').filter { it.isNotBlank() }
  }
  val scrollState = rememberScrollState()
  LaunchedEffect(currentPath) {
    scrollState.animateScrollTo(scrollState.maxValue)
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier
        .weight(1f)
        .horizontalScroll(scrollState),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      BreadcrumbChip(
        label = connectionName.ifBlank { "根目录" },
        isCurrent = segments.isEmpty(),
        onClick = { onNavigateToPath("/") },
      )
      var runningPath = ""
      segments.forEachIndexed { index, segment ->
        Icon(
          imageVector = Icons.Default.ChevronRight,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
          modifier = Modifier.size(16.dp),
        )
        runningPath = "$runningPath/$segment"
        val target = runningPath
        BreadcrumbChip(
          label = segment,
          isCurrent = index == segments.lastIndex,
          onClick = { onNavigateToPath(target) },
        )
      }
    }

    Box(
      modifier = Modifier
        .kangGlass(
          shape = CircleShape,
          base = if (isFavorited) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
          emphasized = isFavorited,
          tier = KangGlassTier.Chrome,
        )
        .kangJellyClickable(targetScale = 0.92f, onClick = onToggleFavorite),
    ) {
      val favTint = if (isFavorited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
      Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Icon(
          imageVector = if (isFavorited) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
          contentDescription = if (isFavorited) "取消收藏目录" else "收藏当前目录",
          tint = favTint,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = if (isFavorited) "已收藏" else "收藏",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = favTint,
        )
      }
    }

    Box(
      modifier = Modifier
        .kangGlass(
          shape = CircleShape,
          base = if (isPinned) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
          emphasized = isPinned,
          tier = KangGlassTier.Chrome,
        )
        .kangJellyClickable(targetScale = 0.92f, onClick = onTogglePin),
    ) {
      val pinTint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
      Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Icon(
          imageVector = if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
          contentDescription = if (isPinned) "取消首页置顶" else "置顶到首页",
          tint = pinTint,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = if (isPinned) "已置顶" else "置顶",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = pinTint,
        )
      }
    }
  }
}

@Composable
private fun BreadcrumbChip(
  label: String,
  isCurrent: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .kangGlass(
        shape = CircleShape,
        base = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        emphasized = isCurrent,
        tier = KangGlassTier.Chrome,
      )
      .then(
        if (!isCurrent) Modifier.kangJellyClickable(targetScale = 0.93f, onClick = onClick) else Modifier,
      ),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
      color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
    )
  }
}

@Composable
private fun NetworkBrowserContent(
  folders: List<NetworkFile>,
  videos: List<NetworkFile>,
  images: List<NetworkFile>,
  connectionId: Long,
  connectionName: String,
  isLoading: Boolean,
  uiSettings: UiSettings,
  isRefreshing: MutableState<Boolean>,
  error: String?,
  searchQuery: String,
  onRefresh: suspend () -> Unit,
  onFolderClick: (NetworkFile) -> Unit,
  onVideoClick: (NetworkFile) -> Unit,
  onImageClick: (NetworkFile) -> Unit,
  onMangaModeClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val repository = koinInject<NetworkRepository>()
  var connection by remember { mutableStateOf<NetworkConnection?>(null) }

  LaunchedEffect(connectionId) {
    connection = repository.getConnectionById(connectionId)
  }

  when {
    isLoading -> {
      Box(
        modifier = modifier
          .fillMaxSize()
          .padding(bottom = 64.dp),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(
            modifier = Modifier.size(44.dp),
            color = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = "正在连接并加载目录…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    error != null -> {
      val retryScope = androidx.compose.runtime.rememberCoroutineScope()
      Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          EmptyState(
            icon = Icons.Filled.Folder,
            title = "无法读取文件夹",
            message = error,
          )
          FilledTonalButton(
            onClick = { retryScope.launch { onRefresh() } },
            shape = CircleShape,
          ) {
            Text("重试连接")
          }
        }
      }
    }

    folders.isEmpty() && videos.isEmpty() && images.isEmpty() -> {
      Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        EmptyState(
          icon = Icons.Filled.Folder,
          title = if (searchQuery.isNotEmpty()) "未找到匹配项" else "没有可浏览的文件",
          message = if (searchQuery.isNotEmpty()) "当前目录中没有包含「$searchQuery」的文件或文件夹" else "此目录中没有受支持的媒体或子文件夹",
        )
      }
    }

    else -> {
      val networkListState = remember { LazyListState() }
      val thumbCache = koinInject<xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader>()
      val thumbnailRepository = koinInject<xyz.mpv.rex.domain.thumbnail.ThumbnailRepository>()
      val pageToken = xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken.current
      val isPageActive = xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage()

      // Lookahead viewport prefetcher: concentrates spare bandwidth on the next 4 upcoming media items
      // just below the viewport (lower priority than visible items) so scrolling reveals ready covers.
      LaunchedEffect(networkListState, connection, videos, images, isPageActive, uiSettings.showNetworkThumbnails) {
        val conn = connection ?: return@LaunchedEffect
        if (!isPageActive) return@LaunchedEffect
        val folderSectionCount = if (folders.isNotEmpty()) folders.size + 1 else 0
        val videoHeaderOffset = folderSectionCount + if (videos.isNotEmpty()) 1 else 0
        val imageHeaderOffset = videoHeaderOffset + videos.size + if (images.isNotEmpty()) 1 else 0
        androidx.compose.runtime.snapshotFlow {
          networkListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }.collect { lastVisible ->
          kotlinx.coroutines.delay(90L)
          for (lookahead in 1..4) {
            val targetIdx = lastVisible + lookahead
            if (images.isNotEmpty() && targetIdx >= imageHeaderOffset) {
              val imgIdx = targetIdx - imageHeaderOffset
              val img = images.getOrNull(imgIdx) ?: continue
              val key = "${conn.id}:320:${img.lastModified}:${img.path}"
              if (thumbCache.get(key) == null && thumbCache.getOrLoadFromDisk(key) == null) {
                runCatching {
                  val bmp = xyz.mpv.rex.kang.catalog.loadSmbImageBitmap(
                    repository = repository,
                    connection = conn,
                    path = img.path,
                    target = 320,
                    pageToken = pageToken,
                    tier = xyz.mpv.rex.kang.catalog.ThumbnailTier.PREFETCH,
                  )
                  thumbCache.putAndPersist(key, bmp)
                }
              }
            } else if (uiSettings.showNetworkThumbnails && videos.isNotEmpty() && targetIdx >= videoHeaderOffset && targetIdx < videoHeaderOffset + videos.size) {
              val vid = videos.getOrNull(targetIdx - videoHeaderOffset) ?: continue
              if (thumbnailRepository.getThumbnailViaProxyFromMemory(conn.id, vid.path, 400) == null) {
                runCatching {
                  thumbnailRepository.getThumbnailViaProxy(
                    path = vid.path,
                    name = vid.name,
                    size = vid.size,
                    connection = conn,
                    dimension = 400,
                    pageToken = pageToken,
                    tier = xyz.mpv.rex.kang.catalog.ThumbnailTier.PREFETCH,
                  )
                }
              }
            }
          }
        }
      }

      val isAtTop by remember {
        derivedStateOf {
          networkListState.firstVisibleItemIndex == 0 && networkListState.firstVisibleItemScrollOffset == 0
        }
      }
      val hasEnoughItems = (folders.size + videos.size + images.size) > 20
      val scrollbarAlpha by animateFloatAsState(
        targetValue = if (isAtTop || !hasEnoughItems) 0f else 1f,
        animationSpec = tween(durationMillis = 200),
        label = "scrollbarAlpha",
      )

      PullRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        listState = networkListState,
        modifier = modifier.fillMaxSize(),
      ) {
        val navigationBarHeight = xyz.mpv.rex.ui.browser.LocalNavigationBarHeight.current
        Box(modifier = Modifier.fillMaxSize()) {
          LazyColumn(
            state = networkListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
              start = 8.dp,
              end = 8.dp,
              top = 4.dp,
              bottom = navigationBarHeight + 12.dp,
            ),
          ) {
            if (folders.isNotEmpty()) {
              item {
                Text(
                  text = "文件夹 (${folders.size})",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                )
              }
              items(
                items = folders,
                key = { it.path },
              ) { folder ->
                NetworkFolderCard(
                  file = folder,
                  onClick = { onFolderClick(folder) },
                  modifier = Modifier,
                )
              }
            }

            if (videos.isNotEmpty()) {
              item {
                Text(
                  text = "视频 (${videos.size})",
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                )
              }
              items(
                items = videos,
                key = { it.path },
              ) { video ->
                connection?.let { conn ->
                  NetworkVideoCard(
                    file = video,
                    connection = conn,
                    uiSettings = uiSettings,
                    onClick = { onVideoClick(video) },
                    modifier = Modifier,
                  )
                }
              }
            }

            if (images.isNotEmpty()) {
              item {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    "图片 (${images.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                  )
                  KangLiquidButton(
                    onClick = onMangaModeClick,
                    tint = MaterialTheme.colorScheme.primary,
                    height = 36.dp,
                  ) {
                    Icon(
                      Icons.AutoMirrored.Filled.MenuBook,
                      contentDescription = null,
                      tint = Color.White,
                      modifier = Modifier.size(16.dp),
                    )
                    Text(
                      "漫画模式",
                      style = MaterialTheme.typography.labelLarge,
                      fontWeight = FontWeight.SemiBold,
                      color = Color.White,
                    )
                  }
                }
              }
              items(images, key = { it.path }) { image ->
                val imgShape = RoundedCornerShape(20.dp)
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .kangGlass(imgShape, tier = KangGlassTier.Card)
                    .clip(imgShape)
                    .kangJellyClickable(targetScale = 0.978f) { onImageClick(image) },
                ) {
                  ListItem(
                    headlineContent = { Text(image.name, Modifier.basicMarquee(), maxLines = 1) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = {
                      val server = connection
                      if (server != null) {
                        RemoteImage(
                          connection = server,
                          path = image.path,
                          repository = repository,
                          target = 320,
                          modifier = Modifier.size(96.dp).clip(RoundedCornerShape(14.dp)),
                          lastModified = image.lastModified,
                          thumbnail = true,
                        )
                      } else {
                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(96.dp))
                      }
                    },
                  )
                }
              }
            }
          }

          FastScrollbar(
            listState = networkListState,
            modifier = Modifier
              .align(Alignment.CenterEnd)
              .fillMaxHeight()
              .padding(top = 8.dp, bottom = navigationBarHeight),
            thumbColor = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }
  }
}
