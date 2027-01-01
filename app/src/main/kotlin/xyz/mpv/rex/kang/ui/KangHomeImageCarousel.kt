package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.KangHiddenMediaStore
import xyz.mpv.rex.kang.catalog.KangVideoCoverFilter
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.ShortsIndex
import xyz.mpv.rex.kang.catalog.friendlySmbImageError
import xyz.mpv.rex.kang.catalog.kangFilterVideoCovers
import xyz.mpv.rex.kang.catalog.kangHiddenFolders
import xyz.mpv.rex.kang.catalog.kangHiddenMedia
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.recording.FlightRecording
import xyz.mpv.rex.kang.recording.WatchedVideo
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.recordKangBackdrop
import xyz.mpv.rex.ui.theme.rememberKangBackdrop
import kotlin.math.absoluteValue
import kotlin.random.Random

internal data class HomeBannerImage(
  val serverId: Long,
  val path: String,
  val name: String,
  val lastModified: Long = 0L,
) {
  val uri: String get() = SmbMediaReference(serverId, path).toUri().toString()
}

private const val HOME_BANNER_GROUP_SIZE = 5
private const val HOME_BANNER_HISTORY_LIMIT = 20
private const val SHUFFLE_COOLDOWN_MS = 350L

private data class HomeBannerDeckSnapshot(
  val items: List<HomeBannerImage>,
  val activeIndex: Int,
)

private fun isGeneratedThumbnailImage(name: String): Boolean {
  val base = name.substringBeforeLast('.', name)
  return base.endsWith("_thumb", ignoreCase = true) || base.endsWith("-thumb", ignoreCase = true)
}

@Stable
internal class HomeBannerState {
  var pool by mutableStateOf<List<HomeBannerImage>>(emptyList())
  var deck by mutableStateOf<List<HomeBannerImage>>(emptyList())
  var hasLoaded by mutableStateOf(false)
  var hasConfiguredDirs by mutableStateOf(false)
  var isScanning by mutableStateOf(false)
  var shuffleSeed by mutableIntStateOf(1)
  var lastSpinDirection by mutableIntStateOf(1)
  var savedPage by mutableIntStateOf(-1)
  var pendingRestoreIndex by mutableIntStateOf(-1)
  var historyCount by mutableIntStateOf(0)
  var activePageLoading by mutableStateOf(false)
  var lastShuffleAtMs by mutableLongStateOf(0L)
  var statusHint by mutableStateOf<String?>(null)
  var statusHintNonce by mutableIntStateOf(0)
  var onConfigureShortsDirs: () -> Unit = {}

  private val deckHistory = ArrayDeque<HomeBannerDeckSnapshot>()

  internal fun showHint(message: String) {
    statusHint = message
    statusHintNonce++
  }

  fun clearHint() {
    statusHint = null
  }

  /**
   * Shuffles to a fresh 5-image group with explicit cooldown & loading feedback so rapid clicks
   * never silently stall SMB loading without explaining why.
   */
  fun shuffle(
    currentIndex: Int = 0,
    nowMs: Long = SystemClock.elapsedRealtime(),
  ): Boolean {
    if (pool.size <= 1) {
      showHint(if (isScanning) "正在扫描服务器图片，请稍候" else "当前图库图片不足，暂无法换一组")
      return false
    }

    val elapsed = nowMs - lastShuffleAtMs
    if (lastShuffleAtMs > 0L && elapsed < SHUFFLE_COOLDOWN_MS) {
      showHint("点击太快啦，请稍等片刻再换一组")
      return false
    }

    if (deck.isNotEmpty()) {
      deckHistory.addLast(
        HomeBannerDeckSnapshot(
          items = deck.toList(),
          activeIndex = currentIndex.coerceIn(0, deck.lastIndex),
        ),
      )
      while (deckHistory.size > HOME_BANNER_HISTORY_LIMIT) {
        deckHistory.removeFirst()
      }
      historyCount = deckHistory.size
    }

    lastShuffleAtMs = nowMs
    lastSpinDirection = 1
    pendingRestoreIndex = -1
    shuffleSeed++
    savedPage = -1
    if (pool.size > HOME_BANNER_GROUP_SIZE) {
      val previousUris = deck.mapTo(HashSet()) { it.uri }
      val fresh = pool.filterNot { it.uri in previousUris }
      val candidates = if (fresh.size >= HOME_BANNER_GROUP_SIZE) fresh else pool
      deck = candidates.shuffled(Random(System.nanoTime() xor (shuffleSeed * 31_337L))).take(HOME_BANNER_GROUP_SIZE)
      clearHint()
    } else {
      val previousFirst = deck.firstOrNull()?.uri
      var shuffled = pool.shuffled(Random(System.nanoTime() xor (shuffleSeed * 31_337L)))
      if (shuffled.size > 1 && shuffled.first().uri == previousFirst) {
        shuffled = shuffled.drop(1) + shuffled.first()
      }
      deck = shuffled
      showHint("当前仅扫描到 ${pool.size} 张图片，已重新排序")
    }
    return true
  }

  /**
   * Restores the previously shown image group and active photo index when the user long-presses
   * the shuffle button.
   */
  fun restorePreviousDeck(): Boolean {
    if (deckHistory.isEmpty()) {
      showHint("还没有上一组图片可找回")
      return false
    }
    val previous = deckHistory.removeLast()
    historyCount = deckHistory.size
    if (previous.items.isEmpty()) {
      showHint("上一组图片已失效")
      return false
    }
    lastSpinDirection = -1
    deck = previous.items
    pendingRestoreIndex = previous.activeIndex.coerceIn(0, previous.items.lastIndex)
    savedPage = -1
    shuffleSeed++
    showHint(
      if (deckHistory.isNotEmpty()) "已找回上一组（还可回退 ${deckHistory.size} 组）" else "已找回上一组图片",
    )
    return true
  }
}

private object HomeBannerSession {
  val state = HomeBannerState()
}

/**
 * Backed by [HomeBannerSession] so navigating to the full-screen image viewer or switching tabs
 * and returning keeps the exact same 5-image group and page without auto-refreshing.
 *
 * Shares the exact same directory configuration & index as Shorts — never scans servers on its own.
 */
@Composable
internal fun rememberHomeBannerState(
  connections: List<NetworkConnection>,
  onNeedServer: () -> Unit,
): HomeBannerState {
  val database = koinInject<MpvExDatabase>()
  val repository = koinInject<NetworkRepository>()
  val shortsIndex = koinInject<ShortsIndex>()
  val prefs = koinInject<PreferenceStore>()
  val state = HomeBannerSession.state

  val indexedMedia by remember(database) { database.shortsIndexDao().observeAllMedia() }
    .collectAsState(initial = null)
  val configuredRoots by remember(shortsIndex) { shortsIndex.roots() }
    .collectAsState(initial = emptySet())
  val observedConnections by remember(repository) { repository.getAllConnections() }
    .collectAsState(initial = null)
  val filterVideoCovers by remember(prefs) { prefs.kangFilterVideoCovers() }.collectAsState()
  val hiddenMedia by remember(prefs) { prefs.kangHiddenMedia() }.collectAsState()
  val hiddenFolders by remember(prefs) { prefs.kangHiddenFolders() }.collectAsState()

  state.isScanning = false
  state.hasConfiguredDirs = configuredRoots.isNotEmpty()
  state.onConfigureShortsDirs = {
    val activeConnections = observedConnections ?: connections
    if (activeConnections.none { it.protocol == NetworkProtocol.SMB }) {
      onNeedServer()
    } else {
      MainScreen.requestShorts()
    }
  }

  LaunchedEffect(indexedMedia, observedConnections, configuredRoots, filterVideoCovers, hiddenMedia, hiddenFolders) {
    val currentMedia = indexedMedia ?: return@LaunchedEffect
    val currentConnections = observedConnections ?: return@LaunchedEffect
    val connectionMap = currentConnections.associateBy { it.id }
    val builtPool = withContext(Dispatchers.IO) {
      if (configuredRoots.isEmpty()) return@withContext emptyList()
      val inServers = currentMedia.filter { it.serverId in connectionMap }
      val coverKeys = if (filterVideoCovers) {
        KangVideoCoverFilter.detectVideoCoverImageKeys(inServers.map { it.serverId to it.path })
      } else {
        emptySet()
      }
      val rawPool = inServers.asSequence()
        .filter { MediaKinds.isImage(it.name) }
        .filterNot { (it.serverId to normalizeRemotePath(it.path)) in coverKeys }
        .filterNot { KangHiddenMediaStore.isHidden(it.serverId, it.path, hiddenMedia, hiddenFolders) }
        .distinctBy { it.serverId to it.path }
        .map { HomeBannerImage(it.serverId, it.path, it.name, it.lastModified) }
        .toList()
      // Prefer full-resolution originals over export-generated *_thumb.* files when originals exist.
      val originals = rawPool.filterNot { isGeneratedThumbnailImage(it.name) }
      if (originals.isNotEmpty()) originals else rawPool
    }
    state.pool = builtPool
    val validCurrent = state.deck.filter { item -> builtPool.any { it.uri == item.uri } }
    if (validCurrent.isEmpty() || (validCurrent.size < HOME_BANNER_GROUP_SIZE && builtPool.size > validCurrent.size)) {
      state.deck = if (builtPool.size <= HOME_BANNER_GROUP_SIZE) {
        builtPool.shuffled(Random(state.shuffleSeed * 31_337L + builtPool.size))
      } else {
        builtPool.shuffled(Random(System.nanoTime() xor (state.shuffleSeed * 31_337L))).take(HOME_BANNER_GROUP_SIZE)
      }
      state.savedPage = -1
    } else if (validCurrent.size != state.deck.size) {
      state.deck = validCurrent
    }
    state.hasLoaded = true
  }

  return state
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun KangHomeImageCarousel(
  state: HomeBannerState,
  connections: List<NetworkConnection>,
  onOpenDeck: (items: List<KangImageItem>, initialIndex: Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val repository = koinInject<NetworkRepository>()
  val recording = koinInject<FlightRecording>()
  val prefs = koinInject<PreferenceStore>()
  val favoritesPref = remember(prefs) { prefs.shortsFavorites() }
  val favorites by favoritesPref.collectAsState()
  val haptic = LocalHapticFeedback.current
  val flightClock by recording.clock.collectAsState()
  val connectionMap = remember(connections) { connections.associateBy { it.id } }
  var hiddenToast by remember { mutableStateOf<HiddenToastState?>(null) }
  var hiddenToastNonce by remember { mutableIntStateOf(0) }
  val shatterController = rememberTelegramShatterController()
  val carouselBackdrop = xyz.mpv.rex.ui.theme.rememberKangBackdrop()

  LaunchedEffect(hiddenToast?.nonce, hiddenToast?.folderHiddenKey) {
    val active = hiddenToast ?: return@LaunchedEffect
    delay(3_400L)
    if (hiddenToast?.nonce == active.nonce && hiddenToast?.folderHiddenKey == active.folderHiddenKey) {
      hiddenToast = null
    }
  }

  val bannerFlightOwner = remember { Any() }
  DisposableEffect(Unit) {
    onDispose {
      recording.reportPlayback(bannerFlightOwner, null)
    }
  }

  // Auto-dismiss transient shuffle/loading feedback hint cleanly.
  LaunchedEffect(state.statusHintNonce) {
    if (state.statusHint != null) {
      delay(2_200L)
      state.clearHint()
    }
  }

  val deck = state.deck
  val bannerShape = RoundedCornerShape(28.dp)

  if (!state.hasLoaded) {
    // Keep stable height during the initial database read to avoid any layout jump.
    Box(
      modifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 6.dp)
        .height(214.dp)
        .kangGlass(shape = bannerShape, emphasized = true),
      contentAlignment = Alignment.Center,
    ) {
      CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.2.dp)
    }
    return
  }

  if (deck.isEmpty()) {
    LaunchedEffect(flightClock) {
      recording.reportPlayback(bannerFlightOwner, null)
    }
    Box(
      modifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 6.dp)
        .kangGlass(shape = bannerShape),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Box(
          modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            Icons.Default.PhotoLibrary,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(22.dp),
          )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            "随心划",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            if (state.hasConfiguredDirs) "当前 Shorts 目录中暂无图片，可在 Shorts 调整目录"
            else "与 Shorts 共用目录，前往选择后自动展示图片",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
          )
        }
        Surface(
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            state.onConfigureShortsDirs()
          },
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
          Text(
            if (state.hasConfiguredDirs) "去 Shorts" else "去设置",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
          )
        }
      }
    }
    return
  }

  val initialPage = remember(deck.size, state.shuffleSeed) {
    if (state.savedPage >= 0) {
      state.savedPage
    } else {
      val mid = Int.MAX_VALUE / 2
      mid - (mid % deck.size)
    }
  }
  val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { Int.MAX_VALUE })
  LaunchedEffect(state.shuffleSeed, deck.size) {
    if (state.savedPage < 0 && deck.isNotEmpty()) {
      val mid = Int.MAX_VALUE / 2
      val base = mid - (mid % deck.size)
      val restoreOffset = state.pendingRestoreIndex.takeIf { it in deck.indices } ?: 0
      val target = base + restoreOffset
      state.pendingRestoreIndex = -1
      pagerState.scrollToPage(target)
      state.savedPage = target
    }
  }
  LaunchedEffect(pagerState.settledPage) {
    state.savedPage = pagerState.settledPage
  }

  val currentIndex = Math.floorMod(pagerState.currentPage, deck.size)
  val currentImage = deck[currentIndex]

  LaunchedEffect(currentImage.uri, flightClock != null) {
    if (flightClock != null) {
      recording.reportPlayback(
        owner = bannerFlightOwner,
        media = WatchedVideo(currentImage.uri, currentImage.name),
        positionMs = null,
      )
    } else {
      recording.reportPlayback(bannerFlightOwner, null)
    }
  }

  Box(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 6.dp)
      .height(214.dp)
      .kangGlass(shape = bannerShape, emphasized = true),
  ) {
    TelegramShatterHost(
      controller = shatterController,
      modifier = Modifier
        .fillMaxSize()
        .clip(bannerShape)
        .recordKangBackdrop(carouselBackdrop),
    ) {
      HorizontalPager(
        state = pagerState,
        key = { page -> "${state.shuffleSeed}:$page" },
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
      ) { page ->
        val deckIdx = Math.floorMod(page, deck.size)
        val item = deck[deckIdx]
        val connection = connectionMap[item.serverId]
        val isActivePage = page == pagerState.currentPage
        val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
        val scale = 1f - (pageOffset.coerceIn(0f, 1f) * 0.06f)
        val alpha = 1f - (pageOffset.coerceIn(0f, 1f) * 0.22f)

        Box(
          modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
              scaleX = scale
              scaleY = scale
              this.alpha = alpha
            }
            .combinedClickable(
              role = Role.Button,
              onClick = {
                val viewerItems = deck.map { KangImageItem(it.serverId, it.path) }
                onOpenDeck(viewerItems, deckIdx)
              },
              onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (state.shuffle(currentIndex = deckIdx)) {
                  state.showHint("已刷新随心划图片")
                }
              },
            ),
        ) {
          if (connection != null) {
            BannerImageCanvas(
              connection = connection,
              image = item,
              repository = repository,
              isActivePage = isActivePage,
              onLoadingChanged = { loading ->
                if (isActivePage) state.activePageLoading = loading
              },
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            Column(
              modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              Icon(Icons.Default.BrokenImage, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
              Text(
                "所属服务器未连接或已移除",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
              )
            }
          }
        }
      }
    }

    val shuffleSpin = remember { Animatable(0f) }
    var lastAnimatedSeed by remember { mutableIntStateOf(state.shuffleSeed) }
    LaunchedEffect(state.shuffleSeed) {
      if (state.shuffleSeed != lastAnimatedSeed) {
        lastAnimatedSeed = state.shuffleSeed
        val dir = if (state.lastSpinDirection >= 0) 1f else -1f
        val startAngle = shuffleSpin.value % 360f
        shuffleSpin.snapTo(startAngle)
        val targetAngle = if (dir > 0f) {
          if (startAngle >= 0f) 360f else 0f
        } else {
          if (startAngle <= 0f) -360f else 0f
        }
        shuffleSpin.animateTo(
          targetValue = targetAngle,
          animationSpec = spring(dampingRatio = 0.78f, stiffness = 240f),
        )
        shuffleSpin.snapTo(0f)
      }
    }

    val isCurrentFavorite = currentImage.uri in favorites
    val favScale by animateFloatAsState(
      targetValue = if (isCurrentFavorite) 1.14f else 1f,
      animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
      label = "bannerFavScale",
    )

    androidx.compose.runtime.CompositionLocalProvider(
      xyz.mpv.rex.ui.theme.LocalKangLayerBackdrop provides carouselBackdrop.layer,
    ) {
      Row(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        BannerGlassIconButton(
          icon = if (isCurrentFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
          contentDescription = if (isCurrentFavorite) "取消收藏，长按不再出现" else "收藏图片，长按不再出现",
          iconTint = if (isCurrentFavorite) Color(0xFFFF4D6D) else Color.White,
          iconScale = favScale,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val existing = favoritesPref.get()
            val targetUri = currentImage.uri
            favoritesPref.set(if (targetUri in existing) existing - targetUri else existing + targetUri)
          },
          onLongClick = {
            val target = currentImage
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            shatterController.shatter {
              val uri = KangHiddenMediaStore.hideMedia(prefs, target.serverId, target.path)
              val folderPath = KangHiddenMediaStore.parentFolderPathOf(target.path)
              hiddenToast = HiddenToastState(
                nonce = ++hiddenToastNonce,
                serverId = target.serverId,
                filePath = target.path,
                hiddenUri = uri,
                folderPath = folderPath,
              )
            }
          },
        )
        BannerGlassIconButton(
          icon = Icons.Default.Shuffle,
          contentDescription = "点击随机换一组，长按找回上一组",
          iconRotation = shuffleSpin.value,
          showDotBadge = state.historyCount > 0,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            state.shuffle(currentIndex = currentIndex)
          },
          onLongClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            state.restorePreviousDeck()
          },
        )
      }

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
        pillModifier = Modifier.padding(bottom = 38.dp),
      )
    }

    Box(
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .background(
          Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)),
          ),
        )
        .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          text = currentImage.name,
          modifier = Modifier
            .weight(1f)
            .basicMarquee(),
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Medium,
          color = Color.White,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val dotCount = deck.size.coerceAtMost(HOME_BANNER_GROUP_SIZE)
          val activeDot = Math.floorMod(pagerState.currentPage, dotCount)
          repeat(dotCount) { dot ->
            val selected = dot == activeDot
            val dotWidth by animateDpAsState(
              targetValue = if (selected) 14.dp else 5.dp,
              animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
              label = "bannerDotWidth",
            )
            val dotColor by animateColorAsState(
              targetValue = if (selected) Color.White else Color.White.copy(alpha = 0.42f),
              animationSpec = tween(160),
              label = "bannerDotColor",
            )
            Box(
              modifier = Modifier
                .width(dotWidth)
                .height(5.dp)
                .background(dotColor, CircleShape),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BannerGlassIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  enabled: Boolean = true,
  iconTint: Color = Color.White,
  iconRotation: Float = 0f,
  iconScale: Float = 1f,
  showDotBadge: Boolean = false,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
) {
  Box(
    modifier = Modifier
      .size(36.dp)
      .kangGlass(CircleShape, Color(0xFF141722), darkSurface = true, emphasized = true)
      .clip(CircleShape)
      .then(
        if (onLongClick != null) {
          Modifier.combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
          )
        } else {
          Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        },
      ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = iconTint.copy(alpha = if (enabled) 1f else 0.5f),
      modifier = Modifier
        .size(17.dp)
        .graphicsLayer {
          rotationZ = iconRotation
          scaleX = iconScale
          scaleY = iconScale
        },
    )
    if (showDotBadge) {
      Box(
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(top = 5.dp, end = 5.dp)
          .size(5.dp)
          .background(MaterialTheme.colorScheme.primary, CircleShape),
      )
    }
  }
}

@Composable
private fun BannerImageCanvas(
  connection: NetworkConnection,
  image: HomeBannerImage,
  repository: NetworkRepository,
  isActivePage: Boolean,
  onLoadingChanged: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val cache = koinInject<MemoryThumbnailLoader>()
  val pageToken = xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken.current
  val isScreenActive = xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage()
  var retry by remember(connection.id, image.path) { mutableIntStateOf(0) }
  val key = "banner:${connection.id}:1024:${image.lastModified}:${image.path}"
  // Bind state directly to (key, retry) so changing deck/page IMMEDIATELY clears any previous image's bitmap,
  // while synchronously reading the in-memory cache to avoid spinner flicker on scroll return.
  var result by remember(key, retry) {
    mutableStateOf<Result<Bitmap>?>(if (retry == 0) cache.get(key)?.let { Result.success(it) } else null)
  }
  LaunchedEffect(key, retry, isActivePage, isScreenActive) {
    if (result?.isSuccess == true) return@LaunchedEffect
    if (retry == 0) {
      cache.getOrLoadFromDisk(key)?.let {
        result = Result.success(it)
        return@LaunchedEffect
      }
    }
    if (!isScreenActive) return@LaunchedEffect
    // Slight stagger for off-screen neighbor pages so rapid shuffling doesn't saturate SMB permits.
    if (!isActivePage) {
      delay(160L)
    }
    result = null
    try {
      val tier = if (isActivePage) {
        xyz.mpv.rex.kang.catalog.ThumbnailTier.VISIBLE
      } else {
        xyz.mpv.rex.kang.catalog.ThumbnailTier.PREFETCH
      }
      val bitmap = loadSmbImageBitmap(repository, connection, image.path, 1024, pageToken = pageToken, tier = tier)
      cache.putAndPersist(key, bitmap)
      result = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      result = Result.failure(e)
    }
  }
  val bitmap = result?.getOrNull()
  val error = result?.exceptionOrNull()

  LaunchedEffect(isActivePage, result == null) {
    if (isActivePage) {
      onLoadingChanged(result == null)
    }
  }

  Box(
    modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)),
    contentAlignment = Alignment.Center,
  ) {
    when {
      bitmap != null -> {
        val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
        Image(
          bitmap = imageBitmap,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .fillMaxSize()
            .then(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(20.dp) else Modifier),
          alpha = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 0.72f else 0.35f,
        )
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.24f)))
        Image(
          bitmap = imageBitmap,
          contentDescription = image.name,
          contentScale = ContentScale.Fit,
          modifier = Modifier.fillMaxSize(),
        )
      }
      result == null -> CircularProgressIndicator(
        modifier = Modifier.size(26.dp),
        strokeWidth = 2.4.dp,
      )
      else -> Column(
        modifier = Modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          Icons.Default.BrokenImage,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(24.dp),
        )
        Text(
          text = friendlySmbImageError(error),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Surface(
          onClick = { retry++ },
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
            Text("重试", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}
