package xyz.mpv.rex.kang.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.log2
import kotlin.random.Random
import xyz.mpv.rex.kang.player.AB_LOOP_A_COLOR
import xyz.mpv.rex.kang.player.AB_LOOP_ACTIVE_COLOR
import xyz.mpv.rex.kang.player.FineScrubPopupHud
import xyz.mpv.rex.kang.player.FineScrubSession
import xyz.mpv.rex.kang.player.FineScrubSnapshot
import xyz.mpv.rex.kang.player.KangAbLoopController
import xyz.mpv.rex.kang.player.KangAbLoopState
import xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore
import xyz.mpv.rex.kang.player.QUICK_MEMORY_ACTIVE_COLOR
import xyz.mpv.rex.kang.player.ShortsFraming
import xyz.mpv.rex.kang.recording.FlightRecording
import xyz.mpv.rex.kang.recording.WatchedVideo
import xyz.mpv.rex.kang.recording.mpvIsShowingMovingVideo
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.snapshotFlow
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import xyz.mpv.rex.kang.catalog.KangHiddenMediaStore
import xyz.mpv.rex.kang.catalog.KangVideoCoverFilter
import xyz.mpv.rex.kang.catalog.ProvideActiveThumbnailPage
import xyz.mpv.rex.kang.catalog.ShortsMedia
import xyz.mpv.rex.kang.catalog.ShortsIndex
import xyz.mpv.rex.kang.catalog.ShortsIndexRoot
import xyz.mpv.rex.kang.catalog.kangFilterVideoCovers
import xyz.mpv.rex.kang.catalog.kangHiddenFolders
import xyz.mpv.rex.kang.catalog.kangHiddenMedia
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.catalog.shortsRoots
import xyz.mpv.rex.kang.player.ShortsPlaybackSession
import xyz.mpv.rex.kang.player.ShortsPage
import xyz.mpv.rex.kang.player.balanceShortsByFolder
import xyz.mpv.rex.kang.player.mixShortsPages
import xyz.mpv.rex.ui.browser.cards.SmbVideoPreview
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import `is`.xyz.mpv.MPVLib
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.smbInitialPath
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.player.smbBufferOptions
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerStateManager
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import xyz.mpv.rex.ui.browser.shorts.ShortsPlayerHost
import xyz.mpv.rex.ui.player.MPVView
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import xyz.mpv.rex.ui.player.controls.components.PlayerLoadingIndicator
import xyz.mpv.rex.ui.player.controls.components.rememberPlayerLoadingState
import xyz.mpv.rex.ui.theme.KangGlassMode
import xyz.mpv.rex.ui.theme.LocalKangGlassMode
import xyz.mpv.rex.ui.theme.kangChromeColor
import xyz.mpv.rex.ui.theme.kangGlass

@Composable
internal fun KangShortsDirectorySettings(repository: NetworkRepository) {
  val servers by remember(repository) { repository.getAllConnections() }.collectAsState(emptyList())
  val prefs = koinInject<PreferenceStore>()
  var pickerServer by remember { mutableStateOf<NetworkConnection?>(null) }
  val smbServers = servers.filter { it.protocol == NetworkProtocol.SMB }
  Text("选择要刷图片和视频的文件夹。目录内容有变动时，可以在 shorts 手动刷新索引。")
  if (smbServers.isEmpty()) Text("请先在首页添加 SMB 服务器。")
  smbServers.forEach { server ->
    key(server.id) {
      val preference = remember(prefs, server.id) { prefs.shortsRoots(server.id) }
      val paths by preference.collectAsState()
      Text(server.name, style = MaterialTheme.typography.titleMedium)
      paths.sorted().forEach { path ->
        val displayPath = "/${path.trimStart('/')}"
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text(displayPath, Modifier.weight(1f))
          IconButton(onClick = { preference.set(paths - path) }) {
            Icon(Icons.Default.Close, contentDescription = "移除目录 $displayPath")
          }
        }
      }
      TextButton(onClick = { pickerServer = server }) { Text("选择文件夹") }
    }
  }
  pickerServer?.let { server ->
    ShortsDirectoryPicker(
      repository = repository,
      server = server,
      onDismiss = { pickerServer = null },
      onSelect = { path ->
        val preference = prefs.shortsRoots(server.id)
        preference.set(preference.get() + path.ifBlank { "/" })
        pickerServer = null
      },
    )
  }
}

@Composable
private fun ShortsDirectoryPicker(
  repository: NetworkRepository,
  server: NetworkConnection,
  onDismiss: () -> Unit,
  onSelect: (String) -> Unit,
) {
  var path by remember(server.id) { mutableStateOf(normalizeRemotePath(server.smbInitialPath)) }
  var folders by remember { mutableStateOf<List<NetworkFile>?>(null) }
  var failed by remember { mutableStateOf(false) }
  var retry by remember { mutableStateOf(0) }
  LaunchedEffect(path, retry) {
    folders = null
    failed = false
    val entries = withContext(Dispatchers.IO) { repository.listFiles(server, path.ifBlank { "/" }).getOrNull() }
    failed = entries == null
    folders = entries?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() }
  }
  xyz.mpv.rex.ui.theme.KangLiquidDialog(
    onDismissRequest = onDismiss,
    title = server.name,
    confirmLabel = "添加当前目录",
    confirmEnabled = folders != null,
    onConfirm = { onSelect(path) },
    dismissLabel = "取消",
    onDismissAction = onDismiss,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text("/$path", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
      if (path.isNotEmpty()) TextButton(onClick = { path = path.substringBeforeLast('/', "") }) { Text("上一级") }
      when {
        failed -> {
          Text("无法读取此目录。请检查网络或目录权限。")
          TextButton(onClick = { retry++ }) { Text("重试") }
        }
        folders == null -> CircularProgressIndicator()
        else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
          items(folders.orEmpty(), key = { it.path }) { folder ->
            ListItem(
              headlineContent = { Text(folder.name) },
              leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
              colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = Color.Transparent),
              modifier = Modifier.clickable { path = normalizeRemotePath(folder.path) },
            )
          }
        }
      }
    }
  }
}

private data class ShortsFeed(
  val loading: Boolean = true,
  val scanning: Boolean = false,
  val media: List<ShortsMedia> = emptyList(),
  val message: String? = null,
)

private enum class ShortsFilter(val label: String) {
  ALL("全部"), VIDEO("视频"), IMAGE("图片");

  fun includes(media: ShortsMedia) = this == ALL || media.isImage == (this == IMAGE)
}

private class KangShortsViewModel(
  private val index: ShortsIndex,
  prefs: PreferenceStore,
) : ViewModel() {
  val feed = MutableStateFlow(ShortsFeed())
  val filter = MutableStateFlow(ShortsFilter.ALL)
  val favorites = prefs.shortsFavorites()
  val playbackSession = ShortsPlaybackSession()
  val mixedOrderSeed = Random.nextInt()
  private val refreshRequest = MutableStateFlow(0)

  init {
    viewModelScope.launch {
      var processedRequest = refreshRequest.value
      combine(index.roots(), refreshRequest, ::Pair).collectLatest { (roots, request) ->
        val refresh = request != processedRequest
        processedRequest = request
        try {
          updateFeed(roots, refresh)
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          android.util.Log.w("KangShorts", "Failed to update shorts index", error)
          feed.value = feed.value.copy(loading = false, scanning = false, message = "无法读取索引，请刷新重试。")
        }
      }
    }
  }

  fun refresh() {
    if (!feed.value.loading && !feed.value.scanning) refreshRequest.value++
  }

  private suspend fun updateFeed(roots: Set<ShortsIndexRoot>, refresh: Boolean) {
    val saved = withContext(Dispatchers.IO) { index.load(roots) }
    val indexed = saved.mapKeys { (entry, _) -> entry.root }.toMutableMap()
    val ready = saved.keys.filter { it.includesImages }.map { it.root }.toSet()
    val pending = if (refresh) roots else roots - ready
    publish(indexed.values.flatten(), scanning = pending.isNotEmpty(), message = null)
    var failed = false
    for (root in pending) {
      try {
        val result = withContext(Dispatchers.IO) { index.scan(root) }
        indexed[root] = result.media
        failed = failed || result.partial
        if (feed.value.media.isEmpty() && result.media.isNotEmpty()) {
          publish(indexed.values.flatten(), scanning = true, message = null)
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (_: Exception) {
        failed = true
      }
    }
    publish(
      indexed.values.flatten(),
      scanning = false,
      message = when {
        roots.isEmpty() -> "请先在设置中添加 shorts 目录。"
        failed -> "部分目录读取失败，已保留上次的索引。请检查连接后刷新。"
        else -> null
      },
    )
  }

  private fun publish(media: List<ShortsMedia>, scanning: Boolean, message: String?) {
    val byReference = media.associateBy { it.reference }.toMutableMap()
    val retained = feed.value.media.mapNotNull { byReference.remove(it.reference) }
    val newItems = byReference.values.toList()
    if (retained.isEmpty()) {
      val (newImages, newVideos) = newItems.partition { it.isImage }
      val balancedVideos = balanceShortsByFolder(newVideos, Random.Default)
      val balancedImages = balanceShortsByFolder(newImages, Random.Default)
      val combined = ArrayList<ShortsMedia>(balancedVideos.size + balancedImages.size)
      var vi = 0
      var ii = 0
      while (vi < balancedVideos.size || ii < balancedImages.size) {
        if (vi < balancedVideos.size) combined.add(balancedVideos[vi++])
        if (ii < balancedImages.size) combined.add(balancedImages[ii++])
      }
      feed.value = ShortsFeed(loading = false, scanning = scanning, media = combined, message = message)
      return
    }
    val firstUnseen = retained.indexOfFirst { it.reference == playbackSession.selected } + 1
    val (newImages, newVideos) = newItems.partition { it.isImage }
    val balancedAdditions = balanceShortsByFolder(newVideos, Random.Default) +
      balanceShortsByFolder(newImages, Random.Default)
    val span = (retained.size - firstUnseen + 1).coerceAtLeast(1)
    val additions = LinkedHashMap<Int, MutableList<ShortsMedia>>()
    balancedAdditions.forEachIndexed { index, item ->
      // Spread newly discovered balanced items evenly across the remaining unseen tail.
      val slot = firstUnseen + ((index.toLong() * span) / balancedAdditions.size.coerceAtLeast(1)).toInt().coerceIn(0, span - 1)
      additions.getOrPut(slot) { ArrayList() }.add(item)
    }
    val mixed = buildList {
      retained.forEachIndexed { position, entry ->
        addAll(additions[position].orEmpty())
        add(entry)
      }
      addAll(additions[retained.size].orEmpty())
    }
    feed.value = ShortsFeed(loading = false, scanning = scanning, media = mixed, message = message)
  }
}

@Composable
internal fun KangShortsScreen() {
  ProvideActiveThumbnailPage(key = "kang_shorts") {
    KangShortsScreenBody()
  }
}

@Composable
private fun KangShortsScreenBody() {
  val repository = koinInject<NetworkRepository>()
  val prefs = koinInject<PreferenceStore>()
  val index = koinInject<ShortsIndex>()
  val model = viewModel<KangShortsViewModel> { KangShortsViewModel(index, prefs) }
  val feed by model.feed.collectAsState()
  val filter by model.filter.collectAsState()
  val filterVideoCovers by remember(prefs) { prefs.kangFilterVideoCovers() }.collectAsState()
  val hiddenMedia by remember(prefs) { prefs.kangHiddenMedia() }.collectAsState()
  val hiddenFolders by remember(prefs) { prefs.kangHiddenFolders() }.collectAsState()
  val filteredMedia = remember(feed.media, filterVideoCovers, hiddenMedia, hiddenFolders) {
    val coverKeys = if (filterVideoCovers) {
      KangVideoCoverFilter.detectVideoCoverImageKeys(feed.media.map { it.serverId to it.file.path })
    } else {
      emptySet()
    }
    feed.media.filter { item ->
      val norm = normalizeRemotePath(item.file.path)
      (!item.isImage || (item.serverId to norm) !in coverKeys) &&
        !KangHiddenMediaStore.isHidden(item.serverId, item.file.path, hiddenMedia, hiddenFolders)
    }
  }
  val pages = remember(filteredMedia, filter) {
    if (filter == ShortsFilter.ALL) mixShortsPages(filteredMedia, Random(model.mixedOrderSeed))
    else filteredMedia.filter(filter::includes).map { ShortsPage(it) }
  }
  val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
  val miniPlayer by koinInject<MiniPlayerStateManager>().state.collectAsState()
  val active = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !miniPlayer.isPlaybackActive

  Column(
    Modifier
      .fillMaxSize()
      .background(Color.Black)
      .safeDrawingPadding()
      .padding(bottom = LocalNavigationBarHeight.current),
  ) {
    feed.message?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = Color.White) }
    if (feed.scanning && pages.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (pages.isEmpty()) {
      ShortsToolbar(filter, { model.filter.value = it }, model::refresh, enabled = !feed.loading && !feed.scanning)
      Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
          if (feed.loading || feed.scanning) {
            CircularProgressIndicator(color = Color.White)
            Text(if (feed.loading) "正在读取 shorts 索引…" else "正在查找指定目录中的图片和视频…", color = Color.White)
          } else {
            Text(
              when (filter) {
                ShortsFilter.ALL -> "暂时没有图片或视频"
                ShortsFilter.VIDEO -> "暂时没有视频"
                ShortsFilter.IMAGE -> "暂时没有图片"
              },
              color = Color.White,
            )
            Button(onClick = model::refresh) { Text("扫描并刷新") }
            TextButton(onClick = MainScreen::requestSettings) { Text("设置 shorts 目录") }
          }
        }
      }
    } else {
      key(filter) {
        ShortsPager(pages, repository, active, model, filter, refreshEnabled = !feed.scanning)
      }
    }
  }
}

@Composable
private fun ShortsToolbar(
  filter: ShortsFilter,
  onFilter: (ShortsFilter) -> Unit,
  onRefresh: () -> Unit,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  fileName: String? = null,
) {
  val overlay = fileName != null
  val glass = LocalKangGlassMode.current != KangGlassMode.Off
  val foreground = Color.White
  var menuOpen by remember { mutableStateOf(false) }

  if (!overlay) {
    Row(
      modifier = modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("shorts", Modifier.weight(1f), color = foreground, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
      Box {
        IconButton(onClick = { menuOpen = true }) {
          Icon(Icons.Default.FilterList, "筛选 shorts，当前${filter.label}", tint = foreground)
        }
        ShortsFilterMenu(menuOpen, filter, { menuOpen = false }, { menuOpen = false; onFilter(it) })
      }
      IconButton(onClick = onRefresh, enabled = enabled) {
        Icon(Icons.Default.Refresh, contentDescription = "刷新 shorts", tint = if (enabled) foreground else foreground.copy(alpha = 0.5f))
      }
    }
    return
  }

  // Dynamic Island-style liquid glass pill: stays cleanly collapsed by default on every swipe;
  // expands smoothly only when tapped or when the filter menu is open, then collapses back.
  var expandTrigger by remember { mutableIntStateOf(0) }
  var expanded by remember { mutableStateOf(false) }
  LaunchedEffect(fileName) {
    if (!menuOpen) expanded = false
  }
  LaunchedEffect(expandTrigger, menuOpen) {
    if (expandTrigger == 0 && !menuOpen) return@LaunchedEffect
    expanded = true
    if (!menuOpen) {
      delay(2_600)
      expanded = false
    }
  }

  val topPad by animateDpAsState(
    targetValue = if (expanded) 12.dp else 4.dp,
    animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
    label = "shortsPillTopPad",
  )
  val sidePad by animateDpAsState(
    targetValue = if (expanded) 14.dp else 34.dp,
    animationSpec = spring(dampingRatio = 0.78f, stiffness = 340f),
    label = "shortsPillSidePad",
  )
  val cornerRadius by animateDpAsState(
    targetValue = if (expanded) 22.dp else 20.dp,
    animationSpec = spring(dampingRatio = 0.8f, stiffness = 360f),
    label = "shortsPillCorner",
  )
  val pillShape = RoundedCornerShape(cornerRadius)
  val pillSurface = if (glass) {
    Modifier.kangGlass(pillShape, Color(0xFF14131D), darkSurface = true)
  } else {
    Modifier.clip(pillShape).background(Color.Black.copy(alpha = 0.72f))
  }

  Box(
    modifier = modifier
      .fillMaxWidth()
      .padding(start = sidePad, end = sidePad, top = topPad),
    contentAlignment = Alignment.TopCenter,
  ) {
    Box(
      modifier = Modifier
        .widthIn(max = if (expanded) 520.dp else 300.dp)
        .fillMaxWidth()
        .then(pillSurface)
        .animateContentSize(animationSpec = spring(dampingRatio = 0.80f, stiffness = 360f))
        .clickable { expandTrigger++ },
    ) {
      AnimatedContent(
        targetState = expanded,
        transitionSpec = {
          (fadeIn(tween(180)) + scaleIn(initialScale = 0.95f, animationSpec = tween(180))) togetherWith
            (fadeOut(tween(130)) + scaleOut(targetScale = 0.96f, animationSpec = tween(130)))
        },
        label = "shortsPillContent",
      ) { isExpanded ->
        if (isExpanded) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  "shorts",
                  color = foreground.copy(alpha = 0.78f),
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.SemiBold,
                )
                if (filter != ShortsFilter.ALL) {
                  Text(
                    "· ${filter.label}",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }
              ShortsPillActions(
                filter = filter,
                menuOpen = menuOpen,
                onMenuOpen = { menuOpen = true },
                onMenuDismiss = { menuOpen = false },
                onFilter = { menuOpen = false; onFilter(it) },
                onRefresh = onRefresh,
                enabled = enabled,
                foreground = foreground,
              )
            }
            Text(
              text = fileName,
              modifier = Modifier
                .fillMaxWidth()
                .padding(end = 6.dp)
                .basicMarquee(iterations = Int.MAX_VALUE),
              color = foreground,
              maxLines = 1,
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
          }
        } else {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(36.dp)
              .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = fileName,
              modifier = Modifier
                .weight(1f)
                .basicMarquee(iterations = Int.MAX_VALUE),
              color = foreground,
              maxLines = 1,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Medium,
            )
            ShortsPillActions(
              filter = filter,
              menuOpen = menuOpen,
              onMenuOpen = { menuOpen = true },
              onMenuDismiss = { menuOpen = false },
              onFilter = { menuOpen = false; onFilter(it) },
              onRefresh = onRefresh,
              enabled = enabled,
              foreground = foreground,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ShortsPillActions(
  filter: ShortsFilter,
  menuOpen: Boolean,
  onMenuOpen: () -> Unit,
  onMenuDismiss: () -> Unit,
  onFilter: (ShortsFilter) -> Unit,
  onRefresh: () -> Unit,
  enabled: Boolean,
  foreground: Color,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Box {
      Box(
        modifier = Modifier
          .size(28.dp)
          .clip(CircleShape)
          .clickable(onClick = onMenuOpen),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          Icons.Default.FilterList,
          contentDescription = "筛选 shorts，当前${filter.label}",
          tint = foreground.copy(alpha = 0.90f),
          modifier = Modifier.size(17.dp),
        )
      }
      ShortsFilterMenu(menuOpen, filter, onMenuDismiss, onFilter)
    }
    Box(
      modifier = Modifier
        .size(28.dp)
        .clip(CircleShape)
        .clickable(enabled = enabled, onClick = onRefresh),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        Icons.Default.Refresh,
        contentDescription = "刷新 shorts",
        tint = if (enabled) foreground.copy(alpha = 0.90f) else foreground.copy(alpha = 0.42f),
        modifier = Modifier.size(17.dp),
      )
    }
  }
}

@Composable
private fun ShortsFilterMenu(
  expanded: Boolean,
  filter: ShortsFilter,
  onDismiss: () -> Unit,
  onSelect: (ShortsFilter) -> Unit,
) {
  DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(20.dp),
    containerColor = kangChromeColor(MaterialTheme.colorScheme.surfaceContainerHigh),
  ) {
    ShortsFilter.entries.forEach { option ->
      DropdownMenuItem(
        text = { Text(option.label) },
        leadingIcon = { if (option == filter) Icon(Icons.Default.Check, "已选") },
        onClick = { onSelect(option) },
      )
    }
  }
}

@Composable
private fun ShortsPager(
  feedPages: List<ShortsPage>,
  repository: NetworkRepository,
  active: Boolean,
  model: KangShortsViewModel,
  filter: ShortsFilter,
  refreshEnabled: Boolean,
) {
  fun indexOfSelection(): Int {
    val selected = model.playbackSession.selected ?: return 0
    if (filter == ShortsFilter.ALL) {
      val cycle = model.playbackSession.mixedCycle
      val exactPage = feedPages.indexOfFirst { it.cycle == cycle && it.media.reference == selected }
      if (exactPage >= 0) return exactPage
    }
    return feedPages.indexOfFirst { it.media.reference == selected }.coerceAtLeast(0)
  }

  fun selectPage(page: ShortsPage) {
    model.playbackSession.select(page.media.reference, page.cycle.takeIf { filter == ShortsFilter.ALL })
  }

  val initialPage = remember(feedPages) { indexOfSelection() }
  val pager = rememberPagerState(initialPage = initialPage) { feedPages.size }
  val favorites by model.favorites.collectAsState()
  val prefs = koinInject<PreferenceStore>()
  val haptic = LocalHapticFeedback.current
  var hiddenToast by remember { mutableStateOf<HiddenToastState?>(null) }
  var hiddenToastNonce by remember { mutableIntStateOf(0) }
  val shatterController = rememberTelegramShatterController()

  LaunchedEffect(hiddenToast?.nonce, hiddenToast?.folderHiddenKey) {
    val activeToast = hiddenToast ?: return@LaunchedEffect
    delay(3_400L)
    if (hiddenToast?.nonce == activeToast.nonce && hiddenToast?.folderHiddenKey == activeToast.folderHiddenKey) {
      hiddenToast = null
    }
  }

  val currentIndex = pager.settledPage.coerceIn(feedPages.indices)
  val current = feedPages[currentIndex].media
  val reference = current.reference
  val favoriteKey = remember(reference) { reference.toUri().toString() }
  val toggleFavorite: () -> Unit = {
    val saved = model.favorites.get()
    model.favorites.set(if (favoriteKey in saved) saved - favoriteKey else saved + favoriteKey)
  }
  val hideCurrentMedia: () -> Unit = {
    val target = current
    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    shatterController.shatter {
      val uri = KangHiddenMediaStore.hideMedia(prefs, target.serverId, target.file.path)
      val folderPath = KangHiddenMediaStore.parentFolderPathOf(target.file.path)
      hiddenToast = HiddenToastState(
        nonce = ++hiddenToastNonce,
        serverId = target.serverId,
        filePath = target.file.path,
        hiddenUri = uri,
        folderPath = folderPath,
      )
    }
  }
  val latestFeed by androidx.compose.runtime.rememberUpdatedState(feedPages)
  DisposableEffect(pager, model) {
    onDispose {
      latestFeed.getOrNull(pager.settledPage)?.let(::selectPage)
    }
  }
  LaunchedEffect(feedPages) {
    pager.scrollToPage(indexOfSelection())
    snapshotFlow { pager.settledPage }.collect { page ->
      feedPages.getOrNull(page)?.let(::selectPage)
    }
  }
  LaunchedEffect(currentIndex, feedPages, active) {
    if (!active) return@LaunchedEffect
    val upcoming = feedPages.getOrNull(currentIndex + 1)?.media ?: return@LaunchedEffect
    if (upcoming.isImage) return@LaunchedEffect
    val server = withContext(Dispatchers.IO) { repository.getConnectionById(upcoming.serverId) } ?: return@LaunchedEffect
    NetworkStreamingProxy.getInstance()?.prefetchRememberedSegmentForSmb(
      connection = server,
      filePath = upcoming.file.path,
      fileSize = upcoming.file.size,
    )
  }
  var photoFraming by remember(reference, active) { mutableStateOf(ShortsFraming()) }
  var photoTransforming by remember(reference, active) { mutableStateOf(false) }
  var headerHeight by remember { mutableIntStateOf(0) }
  val topControlPadding = with(LocalDensity.current) { headerHeight.toDp() } + 4.dp

  TelegramShatterHost(
    controller = shatterController,
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .clipToBounds(),
  ) {
    val pages: @Composable (Int?, Modifier, Boolean) -> Unit = { livePage, gestures, canScroll ->
      VerticalPager(
        state = pager,
        key = { index -> feedPages[index].key },
        modifier = Modifier.fillMaxSize().then(gestures),
        beyondViewportPageCount = 1,
        userScrollEnabled = canScroll,
      ) { page ->
        val entry = feedPages.getOrNull(page)?.media ?: return@VerticalPager
        val viewingPhoto = active && page == currentIndex && entry.isImage
        when {
          entry.isImage -> ShortsPhotoPage(
            entry, repository, viewingPhoto, photoFraming,
            onTransform = { transform -> if (viewingPhoto) photoFraming = transform(photoFraming) },
            onTransforming = { if (viewingPhoto) photoTransforming = it },
          )
          page != livePage -> SmbVideoPreview(entry.serverId, entry.file, Modifier.fillMaxSize())
        }
      }
    }
    if (active && !current.isImage) {
      ShortsVideoPlayer(
        video = current,
        repository = repository,
        playerOffset = { framePage -> framePage - pager.currentPage - pager.currentPageOffsetFraction },
        page = currentIndex,
        controlsVisible = !pager.isScrollInProgress,
        topControlPadding = topControlPadding,
        favorite = favoriteKey in favorites,
        onFavorite = toggleFavorite,
        onHideMedia = hideCurrentMedia,
        resumeSeconds = { model.playbackSession.positionFor(reference) },
        onPosition = { model.playbackSession.savePosition(reference, it) },
        pages = pages,
      )
    } else {
      pages(null, Modifier, !photoFraming.isZoomed && !photoTransforming)
      if (active && !pager.isScrollInProgress) {
        ShortsFavorite(
          favorite = favoriteKey in favorites,
          mediaLabel = "图片",
          onClick = toggleFavorite,
          onLongClick = hideCurrentMedia,
          modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
        )
        if (photoFraming.isZoomed) {
          androidx.compose.material3.FilledTonalButton(
            onClick = { photoFraming = ShortsFraming() },
            modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = topControlPadding),
          ) { Text("还原") }
        }
      }
    }
    ShortsToolbar(
      filter, { model.filter.value = it }, model::refresh, enabled = refreshEnabled,
      modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { headerHeight = it.height },
      fileName = current.file.name,
    )
    KangHiddenActionToastBar(
      state = hiddenToast,
      onHideFolder = { toast ->
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val key = KangHiddenMediaStore.hideFolder(prefs, toast.serverId, toast.folderPath)
        hiddenToast = toast.copy(nonce = ++hiddenToastNonce, folderHiddenKey = key)
      },
      onUndo = { toast ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        toast.folderHiddenKey?.let { KangHiddenMediaStore.unhideFolder(prefs, it) }
        KangHiddenMediaStore.unhideMedia(prefs, toast.hiddenUri)
        hiddenToast = null
      },
      onDismiss = { hiddenToast = null },
      pillAlignment = Alignment.BottomCenter,
      pillModifier = Modifier.padding(bottom = if (!current.isImage) 92.dp else 22.dp),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortsFavorite(
  favorite: Boolean,
  mediaLabel: String,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier,
) {
  val shape = MaterialTheme.shapes.extraLarge
  Box(
    modifier = modifier
      .size(48.dp)
      .kangGlass(shape, Color(0xFF14131D), darkSurface = true, emphasized = true)
      .clip(shape)
      .combinedClickable(
        role = androidx.compose.ui.semantics.Role.Button,
        onClick = onClick,
        onLongClick = onLongClick,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
      contentDescription = if (favorite) "取消收藏$mediaLabel，长按不再出现" else "收藏$mediaLabel，长按不再出现",
      tint = if (favorite) Color(0xFFFF4D6D) else Color.White,
    )
  }
}

@Composable
private fun ShortsVideoPlayer(
  video: ShortsMedia,
  repository: NetworkRepository,
  playerOffset: (Int) -> Float,
  page: Int,
  controlsVisible: Boolean,
  topControlPadding: Dp,
  favorite: Boolean,
  onFavorite: () -> Unit,
  onHideMedia: () -> Unit,
  resumeSeconds: () -> Double,
  onPosition: (Double) -> Unit,
  pages: @Composable (Int?, Modifier, Boolean) -> Unit,
) {
  var hostView by remember { mutableStateOf<MPVView?>(null) }
  var loaded by remember { mutableStateOf(false) }
  var paused by remember { mutableStateOf(false) }
  var framing by remember(video) { mutableStateOf(ShortsFraming()) }
  var transforming by remember(video) { mutableStateOf(false) }
  var scrubbing by remember(video) { mutableStateOf(false) }
  val prefs = koinInject<PreferenceStore>()
  val recording = koinInject<FlightRecording>()
  val playbackOwner = remember { Any() }
  val watched = remember(video) {
    WatchedVideo(SmbMediaReference(video.serverId, video.file.path).toUri().toString(), video.file.name)
  }
  val cleanVideoKey = remember(watched.uri) { KangVideoQuickMemoryStore.normalizeKey(watched.uri) }
  val highlights by remember(prefs, cleanVideoKey) {
    KangVideoQuickMemoryStore.observeHighlights(prefs, cleanVideoKey)
  }.collectAsState(initial = emptyList())
  val rawLoopState by KangAbLoopController.state.collectAsState()
  val activeAbLoop = if (rawLoopState.videoKey == cleanVideoKey) rawLoopState else KangAbLoopState(videoKey = cleanVideoKey)

  DisposableEffect(Unit) {
    onDispose {
      KangAbLoopController.clear(null)
    }
  }

  // Auto-pause Shorts playback immediately when a flight finishes
  LaunchedEffect(recording, hostView) {
    recording.finishedEvents.collect {
      if (hostView?.isExiting == false && MPVLifecycleLock.isNativeInitialized) {
        runCatching { MPVLib.setPropertyBoolean("pause", true) }
      }
    }
  }
  var showPlaybackButton by remember(video) { mutableStateOf(false) }
  var controlsInteraction by remember(video) { mutableStateOf(0) }
  var holdingSpeed by remember(video) { mutableStateOf(false) }
  var lockOnRelease by remember(video) { mutableStateOf(false) }
  var speedLocked by remember(video) { mutableStateOf(false) }
  LaunchedEffect(showPlaybackButton, controlsInteraction) {
    if (showPlaybackButton) {
      delay(3500)
      showPlaybackButton = false
    }
  }
  var startFailed by remember { mutableStateOf(false) }
  var playbackFailed by remember(video) { mutableStateOf(false) }
  var hostAttempt by remember { mutableStateOf(0) }
  var retry by remember { mutableStateOf(0) }
  var framePage by remember { mutableStateOf(page) }
  var position by remember(video) { mutableStateOf(0.0) }
  var duration by remember(video) { mutableStateOf(0.0) }
  var streamUrl by remember(video, hostView, retry) { mutableStateOf<String?>(null) }
  val latestPage by androidx.compose.runtime.rememberUpdatedState(page)
  val latestPositionCallback by androidx.compose.runtime.rememberUpdatedState(onPosition)
  var loadedVideo by remember { mutableStateOf<ShortsMedia?>(null) }
  key(hostAttempt) {
    ShortsPlayerHost(
      modifier = Modifier.fillMaxSize(),
      verticalPageOffset = { playerOffset(framePage) },
      onReady = { hostView = it; startFailed = false },
      onPlayerReadyChange = {},
      onPauseUpdate = { paused = it },
      onPlaybackError = {
        if (hostView == null) startFailed = true else playbackFailed = true
      },
    )
  }
  LaunchedEffect(video, hostView, retry) {
    val view = hostView ?: return@LaunchedEffect
    loaded = false
    playbackFailed = false
    framing = ShortsFraming()
    val scope = this
    val streamId = UUID.randomUUID().toString()
    var proxy: NetworkStreamingProxy? = null
    try {
      val server = withContext(Dispatchers.IO) { repository.getConnectionById(video.serverId) }
      val streamProxy = NetworkStreamingProxy.getInstance()
      if (server == null || streamProxy == null) {
        playbackFailed = true
        return@LaunchedEffect
      }
      proxy = streamProxy
      val url = streamProxy.registerStream(streamId, server, video.file.path, video.file.size, video.file.mimeType ?: "video/mp4")
      scope.ensureActive()
      if (view.isExiting) return@LaunchedEffect
      streamUrl = url
      val options = smbBufferOptions + listOf(
        "video-unscaled=no",
        "video-zoom=0",
        "video-pan-x=0",
        "video-pan-y=0",
        "panscan=0",
        "pause=no",
        "speed=1",
        "ab-loop-a=no",
        "ab-loop-b=no",
      ) + listOfNotNull(
        resumeSeconds().takeIf { it > 0 }?.let { "start=$it" },
      )
      view.playFileWithOptions(
        filePath = url,
        loadOptions = options.joinToString(","),
        beforeLoad = { issueLoad ->
          if (!scope.isActive || view.isExiting) false else {
            issueLoad()
            true
          }
        },
        onLoadFailure = { playbackFailed = true },
      )
      awaitCancellation()
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (error: Exception) {
      android.util.Log.w("KangShorts", "Failed to open shorts stream", error)
      playbackFailed = true
    } finally {
      proxy?.unregisterStream(streamId)
    }
  }

  LaunchedEffect(video, hostView, streamUrl) {
    val view = hostView ?: return@LaunchedEffect
    val url = streamUrl ?: return@LaunchedEffect
    snapshotFlow { framing }.collect { geometry ->
      if (!view.isExiting && MPVLifecycleLock.isNativeInitialized && MPVLib.getPropertyString("path") == url) {
        MPVLib.setPropertyDouble("video-zoom", log2(geometry.scale.toDouble()))
        MPVLib.setPropertyDouble("video-pan-x", geometry.panX.toDouble())
        MPVLib.setPropertyDouble("video-pan-y", geometry.panY.toDouble())
      }
    }
  }

  // Read the active file directly so missed notifications cannot freeze the scrubber.
  LaunchedEffect(video, hostView, streamUrl) {
    val view = hostView ?: return@LaunchedEffect
    val url = streamUrl ?: return@LaunchedEffect
    try {
      while (isActive && !view.isExiting) {
        var playing = false
        if (MPVLifecycleLock.isNativeInitialized && MPVLib.getPropertyString("path") == url) {
          val total = MPVLib.getPropertyDouble("duration")?.takeIf { it.isFinite() && it > 0.0 }
          val elapsed = MPVLib.getPropertyDouble("time-pos")?.takeIf { it.isFinite() && it >= 0.0 }
          if (elapsed != null) {
            framePage = latestPage
            loadedVideo = video
            loaded = true
            if (total != null) duration = total
            position = elapsed
            latestPositionCallback(elapsed)
            playing = !scrubbing && !playbackFailed && mpvIsShowingMovingVideo()
          }
        }
        recording.reportVideoPlayback(playbackOwner, watched.takeIf { playing }, (position * 1000).toLong())
        delay(250)
      }
    } finally {
      recording.reportVideoPlayback(playbackOwner, null)
    }
  }

  val showsLiveFrame = loaded && loadedVideo == video && !startFailed && !playbackFailed
  LaunchedEffect(streamUrl, duration) {
    val url = streamUrl
    if (!url.isNullOrBlank() && duration > 0.0) {
      NetworkStreamingProxy.getInstance()?.prefetchRememberedSegmentForUrl(url, duration)
    }
  }
  val history = koinInject<RecentlyPlayedRepository>()
  LaunchedEffect(video, showsLiveFrame) {
    if (showsLiveFrame) {
      history.addRecentlyPlayed(
        filePath = SmbMediaReference(video.serverId, video.file.path).toUri().toString(),
        fileName = video.file.name,
        duration = (duration * 1000).toLong(),
        fileSize = video.file.size.coerceAtLeast(0L),
        launchSource = "shorts",
      )
    }
  }
  val gestures = if (showsLiveFrame) Modifier.pointerInput(video, hostView) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false)
      val edgeWidth = minOf(64.dp.toPx(), size.width / 4f)
      val atEdge = down.position.x < edgeWidth || down.position.x >= size.width - edgeWidth
      val viewport = size
      suspend fun AwaitPointerEventScope.firstMotion(): PointerEvent {
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == down.id }
          if (event.changes.count { it.pressed } > 1 || change == null || !change.pressed ||
            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
          ) return event
        }
      }

      suspend fun AwaitPointerEventScope.transformFrom(first: PointerEvent) {
        val view = hostView?.takeUnless { it.isExiting } ?: return
        val aspect = view.getVideoOutAspect()?.toFloat() ?: return
        transforming = true
        showPlaybackButton = false
        try {
          var event = first
          while (event.changes.any { it.pressed }) {
            val fingers = event.changes.count { it.pressed }
            if (fingers > 1 || framing.isZoomed) {
              val center = event.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified }
              if (center != null) {
                framing = framing.transform(viewport, aspect, center, event.calculateZoom(), event.calculatePan())
              }
            }
            event.changes.forEach { it.consume() }
            event = awaitPointerEvent(PointerEventPass.Initial)
          }
          event.changes.forEach { it.consume() }
        } finally {
          transforming = false
        }
      }

      val motion = if (atEdge && !framing.isZoomed) {
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { firstMotion() }
      } else firstMotion()
      if (motion != null) {
        val change = motion.changes.firstOrNull { it.id == down.id }
        when {
          motion.changes.count { it.pressed } > 1 || (framing.isZoomed && change?.pressed == true) ->
            transformFrom(motion)
          change != null && !change.pressed &&
            (change.position - down.position).getDistance() <= viewConfiguration.touchSlop -> {
            showPlaybackButton = !showPlaybackButton
            controlsInteraction++
          }
        }
        return@awaitEachGesture
      }
      if (hostView?.isExiting != false) return@awaitEachGesture
      val wasLocked = speedLocked
      if (wasLocked) {
        speedLocked = false
        MPVLib.setPropertyDouble("speed", 1.0)
      } else {
        holdingSpeed = true
        MPVLib.setPropertyDouble("speed", 2.0)
      }
      showPlaybackButton = false
      var pinch: PointerEvent? = null
      try {
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          if (event.changes.count { it.pressed } > 1) {
            pinch = event
            break
          }
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          if (change.isConsumed) break
          lockOnRelease = !wasLocked && change.position.y - down.position.y >= 56.dp.toPx()
          change.consume()
          if (!change.pressed) {
            speedLocked = lockOnRelease
            break
          }
        }
      } finally {
        holdingSpeed = false
        lockOnRelease = false
        if (!speedLocked && hostView?.isExiting == false) MPVLib.setPropertyDouble("speed", 1.0)
      }
      pinch?.let { transformFrom(it) }
    }
  } else Modifier
  pages(framePage.takeIf { showsLiveFrame }, gestures, !framing.isZoomed && !transforming)
  if (!controlsVisible) return
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    when {
      startFailed -> Button(onClick = { startFailed = false; hostAttempt++ }) { Text("播放失败，重试") }
      playbackFailed -> Button(onClick = { retry++ }) { Text("播放失败，重试") }
      !showsLiveFrame -> CircularProgressIndicator()
      else -> {
        val buffering = rememberPlayerLoadingState(isNetworkStream = true)
        if (buffering.visible) PlayerLoadingIndicator(buffering)
        else AnimatedVisibility(showPlaybackButton, enter = fadeIn(), exit = fadeOut()) {
          IconButton(onClick = {
            if (hostView?.isExiting == false) MPVLib.setPropertyBoolean("pause", !paused)
            controlsInteraction++
          }) {
            val icon = if (paused) Icons.Default.PlayArrow else Icons.Default.Pause
            Surface(color = Color.Black.copy(alpha = 0.58f), shape = MaterialTheme.shapes.extraLarge, contentColor = Color.White) {
              Icon(icon, if (paused) "播放" else "暂停", Modifier.padding(12.dp))
            }
          }
        }
      }
    }

    Column(
      modifier = Modifier
        .align(Alignment.CenterEnd)
        .padding(end = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      ShortsFavorite(favorite, "视频", onFavorite, onHideMedia, Modifier)
      xyz.mpv.rex.kang.player.ShortsQuickMemoryButton(
        videoKey = watched.uri,
        currentPositionSeconds = { position },
        onJumpTo = { sec ->
          if (showsLiveFrame && hostView?.isExiting == false) {
            MPVLib.command("seek", sec.toString(), "absolute+exact")
            position = sec
            onPosition(sec)
          }
        },
      )
      xyz.mpv.rex.kang.player.ShortsAbLoopButton(
        videoKey = watched.uri,
        currentPositionSeconds = { position },
        durationSeconds = { duration },
      )
    }

    if (holdingSpeed || speedLocked) {
      Surface(
        modifier = Modifier.align(Alignment.TopCenter).padding(top = topControlPadding),
        shape = MaterialTheme.shapes.small,
        color = Color.Black.copy(alpha = 0.72f),
        contentColor = Color.White,
      ) {
        Text(
          when {
            speedLocked -> "2× 已锁定 · 长按侧边解除"
            lockOnRelease -> "松手锁定 2×"
            else -> "2× 快进 · 下滑锁定"
          },
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          style = MaterialTheme.typography.labelMedium,
        )
      }
    }

    if (framing.isZoomed) {
      androidx.compose.material3.FilledTonalButton(
        onClick = { framing = ShortsFraming() },
        modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = topControlPadding),
      ) { Text("还原") }
    }

    val folder = video.file.path.replace('\\', '/').trim('/').substringBeforeLast('/', "")
    val highlightSeconds = remember(highlights) { highlights.map { it.seconds } }
    ShortsTimeline(
      folder = "/$folder",
      position = position,
      duration = duration,
      highlights = highlightSeconds,
      abLoop = activeAbLoop,
      onSeek = { seconds, exact ->
        if (showsLiveFrame && hostView?.isExiting == false) {
          MPVLib.command("seek", seconds.toString(), if (exact) "absolute+exact" else "absolute+keyframes")
          position = seconds
          if (exact) onPosition(seconds)
        }
      },
      modifier = Modifier.align(Alignment.BottomCenter),
      enabled = showsLiveFrame,
      onScrub = { active ->
        scrubbing = active
        if (active) recording.reportPlayback(playbackOwner, null)
      },
    )
  }
}

@Composable
private fun ShortsTimeline(
  folder: String,
  position: Double,
  duration: Double,
  highlights: List<Double> = emptyList(),
  abLoop: KangAbLoopState = KangAbLoopState(),
  onSeek: (Double, Boolean) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean,
  onScrub: (Boolean) -> Unit,
) {
  var dragValue by remember(folder, duration) { mutableStateOf<Float?>(null) }
  var fineSnapshot by remember(folder, duration) { mutableStateOf<FineScrubSnapshot?>(null) }
  val scrubSession = remember(folder, duration) { FineScrubSession() }
  val density = LocalDensity.current.density
  val haptic = LocalHapticFeedback.current
  val latestSeek by androidx.compose.runtime.rememberUpdatedState(onSeek)
  val latestScrub by androidx.compose.runtime.rememberUpdatedState(onScrub)
  val latestPosition by androidx.compose.runtime.rememberUpdatedState(position)
  val latestDuration by androidx.compose.runtime.rememberUpdatedState(duration)
  val latestEnabled by androidx.compose.runtime.rememberUpdatedState(enabled)
  val latestHighlights by androidx.compose.runtime.rememberUpdatedState(highlights)

  DisposableEffect(Unit) {
    onDispose {
      if (dragValue != null) latestScrub(false)
    }
  }
  LaunchedEffect(dragValue != null, enabled) {
    if (!enabled) return@LaunchedEffect
    var lastPreview: Float? = null
    while (true) {
      val target = dragValue ?: break
      val fineMode = fineSnapshot?.tier?.isFine == true
      if (target != lastPreview) {
        latestSeek(target.toDouble(), fineMode)
        lastPreview = target
      }
      delay(if (fineMode) 140 else 180)
    }
  }
  val end = duration.takeIf { it > 0.0 }?.toFloat() ?: 1f
  val shown = dragValue ?: position.toFloat().coerceIn(0f, end)
  val isScrubbing = dragValue != null
  val activeTrackColor = if (fineSnapshot?.tier?.isFine == true) {
    Color(0xFF64B5F6)
  } else {
    MaterialTheme.colorScheme.primary
  }
  val trackHeightDp by animateDpAsState(
    targetValue = if (isScrubbing) 5.dp else 3.5.dp,
    animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
    label = "shortsTrackHeight",
  )
  val thumbRadiusDp by animateDpAsState(
    targetValue = if (isScrubbing) 8.dp else 5.5.dp,
    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    label = "shortsThumbRadius",
  )

  Column(
    modifier.fillMaxWidth()
      .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
      .padding(horizontal = 12.dp, vertical = 4.dp),
  ) {
    Surface(
      modifier = Modifier.widthIn(max = 180.dp),
      shape = MaterialTheme.shapes.small,
      color = Color.Black.copy(alpha = 0.72f),
      contentColor = Color.White,
    ) {
      Text(
        "来自 $folder",
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).basicMarquee(),
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
      )
    }
    Row(
      Modifier.fillMaxWidth().padding(top = 2.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        timeLabel(shown.toDouble()),
        color = Color.White,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
      )
      Text(
        timeLabel(duration),
        color = Color.White,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(34.dp)
        .pointerInput(folder, duration) {
          detectTapGestures(
            onTap = { offset ->
              val total = latestDuration.toFloat()
              if (!latestEnabled || total <= 0f || size.width <= 0) return@detectTapGestures
              val rawTarget = ((offset.x / size.width.toFloat()).coerceIn(0f, 1f) * total).toDouble()
              val snapToleranceSec = (10f * density / size.width.toFloat()) * total
              val snapped = latestHighlights
                .minByOrNull { kotlin.math.abs(it - rawTarget) }
                ?.takeIf { kotlin.math.abs(it - rawTarget) <= snapToleranceSec }
                ?: rawTarget
              latestSeek(snapped, true)
            },
          )
        }
        .pointerInput(folder, duration) {
          detectDragGestures(
            onDragStart = { startOffset ->
              val total = latestDuration.toFloat()
              if (!latestEnabled || total <= 0f || size.width <= 0) return@detectDragGestures
              latestScrub(true)
              val snap = scrubSession.begin(
                currentPlaybackSeconds = latestPosition.toFloat(),
                durationSeconds = total,
                pointerX = startOffset.x,
                pointerY = startOffset.y,
                trackWidthPx = size.width.toFloat(),
                useRelativeSeeking = false,
              )
              dragValue = snap.positionSeconds
              fineSnapshot = snap
            },
            onDragEnd = {
              val finalPos = dragValue
              scrubSession.finish()
              dragValue = null
              fineSnapshot = null
              if (finalPos != null) latestSeek(finalPos.toDouble(), true)
              latestScrub(false)
            },
            onDragCancel = {
              val finalPos = dragValue
              scrubSession.finish()
              dragValue = null
              fineSnapshot = null
              if (finalPos != null) latestSeek(finalPos.toDouble(), true)
              latestScrub(false)
            },
          ) { change, dragAmount ->
            if (!scrubSession.isActive) return@detectDragGestures
            change.consume()
            val (snap, tierChanged) = scrubSession.update(
              dragDeltaX = dragAmount.x,
              pointerY = change.position.y,
              trackWidthPx = size.width.toFloat(),
              density = density,
              durationSeconds = latestDuration.toFloat(),
            )
            if (tierChanged) {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            dragValue = snap.positionSeconds
            fineSnapshot = snap
          }
        },
      contentAlignment = Alignment.Center,
    ) {
      FineScrubPopupHud(snapshot = fineSnapshot, verticalOffsetDp = 104.dp)

      Canvas(modifier = Modifier.fillMaxWidth().height(28.dp)) {
        val centerY = size.height / 2f
        val strokePx = trackHeightDp.toPx()
        val thumbPx = thumbRadiusDp.toPx()
        val usableWidth = (size.width - thumbPx * 2f).coerceAtLeast(1f)
        val fraction = if (duration > 0.0) (shown / end).coerceIn(0f, 1f) else 0f
        val thumbX = thumbPx + usableWidth * fraction

        drawLine(
          color = Color.White.copy(alpha = 0.36f),
          start = Offset(thumbPx, centerY),
          end = Offset(size.width - thumbPx, centerY),
          strokeWidth = strokePx,
          cap = StrokeCap.Round,
        )
        drawLine(
          color = activeTrackColor,
          start = Offset(thumbPx, centerY),
          end = Offset(thumbX, centerY),
          strokeWidth = strokePx,
          cap = StrokeCap.Round,
        )
        // A-B Loop band & pins
        if ((abLoop.aSeconds != null || abLoop.bSeconds != null) && duration > 0.0) {
          val loopColor = if (abLoop.isLooping) AB_LOOP_ACTIVE_COLOR else AB_LOOP_A_COLOR
          val aX = abLoop.aSeconds?.let { thumbPx + usableWidth * (it / duration).toFloat().coerceIn(0f, 1f) }
          val bX = abLoop.bSeconds?.let { thumbPx + usableWidth * (it / duration).toFloat().coerceIn(0f, 1f) }
          if (aX != null && bX != null) {
            val loX = minOf(aX, bX)
            val hiX = maxOf(aX, bX)
            drawRect(
              color = loopColor.copy(alpha = 0.34f),
              topLeft = Offset(loX, centerY - strokePx * 1.4f),
              size = Size((hiX - loX).coerceAtLeast(2f), strokePx * 2.8f),
            )
          }
          val pinHalf = strokePx * 1.6f
          if (aX != null) {
            drawLine(
              color = loopColor,
              start = Offset(aX, centerY - pinHalf),
              end = Offset(aX, centerY + pinHalf),
              strokeWidth = 2.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
          if (bX != null) {
            drawLine(
              color = loopColor,
              start = Offset(bX, centerY - pinHalf),
              end = Offset(bX, centerY + pinHalf),
              strokeWidth = 2.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
        }
        // Golden multi-highlight ticks
        if (highlights.isNotEmpty() && duration > 0.0) {
          val tickHalf = strokePx * 1.55f
          highlights.forEach { sec ->
            val hx = thumbPx + usableWidth * (sec / duration).toFloat().coerceIn(0f, 1f)
            drawLine(
              color = QUICK_MEMORY_ACTIVE_COLOR,
              start = Offset(hx, centerY - tickHalf),
              end = Offset(hx, centerY + tickHalf),
              strokeWidth = 2.dp.toPx(),
              cap = StrokeCap.Round,
            )
            drawCircle(
              color = QUICK_MEMORY_ACTIVE_COLOR.copy(alpha = 0.38f),
              radius = 4.dp.toPx(),
              center = Offset(hx, centerY),
            )
            drawCircle(
              color = Color.White,
              radius = 1.6.dp.toPx(),
              center = Offset(hx, centerY),
            )
          }
        }
        if (isScrubbing) {
          drawCircle(
            color = activeTrackColor.copy(alpha = 0.28f),
            radius = thumbPx * 1.6f,
            center = Offset(thumbX, centerY),
          )
        }
        drawCircle(
          color = Color.White,
          radius = thumbPx,
          center = Offset(thumbX, centerY),
        )
      }
    }
  }
}

private fun timeLabel(seconds: Double): String {
  val whole = seconds.toLong().coerceAtLeast(0L)
  val second = (whole % 60).toString().padStart(2, '0')
  val minute = whole / 60
  return if (minute >= 60) {
    "${minute / 60}:${(minute % 60).toString().padStart(2, '0')}:$second"
  } else {
    "$minute:$second"
  }
}
