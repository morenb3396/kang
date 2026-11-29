package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import xyz.mpv.rex.domain.network.smbInitialPath
import xyz.mpv.rex.domain.network.smbShareName
import xyz.mpv.rex.kang.catalog.CatalogAvailability
import xyz.mpv.rex.kang.catalog.CatalogScanner
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.ScanStatus
import xyz.mpv.rex.kang.catalog.ShortsIndex
import xyz.mpv.rex.kang.catalog.ShortsIndexRoot
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.recording.FlightRecording
import xyz.mpv.rex.kang.recording.WatchedVideo
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.theme.kangGlass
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

/**
 * Process-scoped scan coordinator for Home image indexing so scanning continues cleanly
 * even if the user scrolls or switches tabs, without jumping away to Shorts.
 */
private object HomeImageScanRunner {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var activeJob: Job? = null
  private val _scanning = MutableStateFlow(false)
  val scanning = _scanning.asStateFlow()

  fun start(shortsIndex: ShortsIndex, connections: List<NetworkConnection>) {
    if (_scanning.value) return
    val smbServers = connections.filter { it.protocol == NetworkProtocol.SMB }
    if (smbServers.isEmpty()) return
    _scanning.value = true
    activeJob = scope.launch {
      try {
        val configuredRoots = shortsIndex.roots().first()
        val targets = if (configuredRoots.isNotEmpty()) {
          configuredRoots.toList()
        } else {
          smbServers.map { server ->
            ShortsIndexRoot(
              serverId = server.id,
              path = normalizeRemotePath(server.smbInitialPath),
              share = "${server.host.lowercase()}:${server.port}/${server.smbShareName}",
            )
          }
        }
        for (root in targets) {
          try {
            shortsIndex.scan(root)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            // Continue scanning remaining roots if one server is temporarily unreachable.
          }
        }
      } finally {
        _scanning.value = false
      }
    }
  }
}

private const val HOME_BANNER_GROUP_SIZE = 5

private fun isGeneratedThumbnailImage(name: String): Boolean {
  val base = name.substringBeforeLast('.', name)
  return base.endsWith("_thumb", ignoreCase = true) || base.endsWith("-thumb", ignoreCase = true)
}

@Stable
internal class HomeBannerState {
  var pool by mutableStateOf<List<HomeBannerImage>>(emptyList())
  var deck by mutableStateOf<List<HomeBannerImage>>(emptyList())
  var hasLoaded by mutableStateOf(false)
  var isScanning by mutableStateOf(false)
  var shuffleSeed by mutableIntStateOf(1)
  var savedPage by mutableIntStateOf(-1)
  var onStartScan: () -> Unit = {}

  fun shuffle() {
    shuffleSeed++
    savedPage = -1
    if (pool.size > HOME_BANNER_GROUP_SIZE) {
      val previousUris = deck.mapTo(HashSet()) { it.uri }
      val fresh = pool.filterNot { it.uri in previousUris }
      val candidates = if (fresh.size >= HOME_BANNER_GROUP_SIZE) fresh else pool
      deck = candidates.shuffled(Random(System.nanoTime() xor (shuffleSeed * 31_337L))).take(HOME_BANNER_GROUP_SIZE)
    } else if (pool.size > 1) {
      deck = pool.shuffled(Random(System.nanoTime() xor (shuffleSeed * 31_337L)))
    }
  }
}

private object HomeBannerSession {
  val state = HomeBannerState()
}

/**
 * Backed by [HomeBannerSession] so navigating to the full-screen image viewer or switching tabs
 * and returning keeps the exact same 5-image group and page without auto-refreshing.
 */
@Composable
internal fun rememberHomeBannerState(
  connections: List<NetworkConnection>,
  onNeedServer: () -> Unit,
): HomeBannerState {
  val database = koinInject<MpvExDatabase>()
  val repository = koinInject<NetworkRepository>()
  val shortsIndex = koinInject<ShortsIndex>()
  val catalogScanner = koinInject<CatalogScanner>()
  val state = HomeBannerSession.state

  val indexedMedia by remember(database) { database.shortsIndexDao().observeAllMedia() }
    .collectAsState(initial = null)
  val observedConnections by remember(repository) { repository.getAllConnections() }
    .collectAsState(initial = null)
  val catalogDirs by remember(database) { database.catalogDao().observeAll() }
    .collectAsState(initial = emptyList())
  val homeScanning by HomeImageScanRunner.scanning.collectAsState()
  val catalogJob by catalogScanner.job.collectAsState()

  state.isScanning = homeScanning || catalogJob.status == ScanStatus.RUNNING
  state.onStartScan = {
    val activeConnections = observedConnections ?: connections
    if (activeConnections.none { it.protocol == NetworkProtocol.SMB }) {
      onNeedServer()
    } else {
      HomeImageScanRunner.start(shortsIndex, activeConnections)
    }
  }

  LaunchedEffect(indexedMedia, observedConnections, catalogDirs) {
    val currentMedia = indexedMedia ?: return@LaunchedEffect
    val currentConnections = observedConnections ?: return@LaunchedEffect
    val connectionMap = currentConnections.associateBy { it.id }
    val builtPool = withContext(Dispatchers.IO) {
      val fromIndex = currentMedia.asSequence()
        .filter { MediaKinds.isImage(it.name) && it.serverId in connectionMap }
        .distinctBy { it.serverId to it.path }
        .map { HomeBannerImage(it.serverId, it.path, it.name, it.lastModified) }
        .toList()
      val rawPool = if (fromIndex.isNotEmpty()) {
        fromIndex
      } else {
        val collected = linkedMapOf<Pair<Long, String>, HomeBannerImage>()
        val imageDirs = catalogDirs
          .filter { it.availability == CatalogAvailability.AVAILABLE && it.imageCount > 0 && it.serverId in connectionMap }
          .take(8)
        for (dir in imageDirs) {
          val conn = connectionMap[dir.serverId] ?: continue
          val entries = repository.listFiles(conn, dir.path.ifBlank { "/" }).getOrNull().orEmpty()
          for (entry in entries) {
            if (!entry.isDirectory && MediaKinds.isImage(entry.name)) {
              val normalized = normalizeRemotePath(entry.path)
              collected[dir.serverId to normalized] = HomeBannerImage(dir.serverId, normalized, entry.name, entry.lastModified)
              if (collected.size >= 120) break
            }
          }
          if (collected.size >= 120) break
        }
        collected.values.toList()
      }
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
  onOpenImage: (serverId: Long, path: String) -> Unit,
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

  val bannerFlightOwner = remember { Any() }
  DisposableEffect(Unit) {
    onDispose {
      recording.reportPlayback(bannerFlightOwner, null)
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
            "图库橱窗",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            if (state.isScanning) "正在扫描服务器中的图片，完成后自动展示…"
            else "扫描服务器图片后，可在此无限滑动浏览",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
          )
        }
        Surface(
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            state.onStartScan()
          },
          enabled = !state.isScanning,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (state.isScanning) 0.52f else 0.88f),
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
          Text(
            if (state.isScanning) "扫描中" else "扫描",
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
      val target = mid - (mid % deck.size)
      pagerState.scrollToPage(target)
      state.savedPage = target
    }
  }
  LaunchedEffect(pagerState.settledPage) {
    state.savedPage = pagerState.settledPage
  }

  val currentIndex = Math.floorMod(pagerState.settledPage, deck.size)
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
    HorizontalPager(
      state = pagerState,
      beyondViewportPageCount = 1,
      modifier = Modifier
        .fillMaxSize()
        .clip(bannerShape),
    ) { page ->
      val item = deck[Math.floorMod(page, deck.size)]
      val connection = connectionMap[item.serverId]
      val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
      val scale = 1f - (pageOffset.coerceIn(0f, 1f) * 0.04f)
      val alpha = 1f - (pageOffset.coerceIn(0f, 1f) * 0.18f)

      Box(
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer {
            scaleX = scale
            scaleY = scale
            this.alpha = alpha
          }
          .clickable(role = Role.Button) {
            onOpenImage(item.serverId, item.path)
          },
      ) {
        if (connection != null) {
          BannerImageCanvas(
            connection = connection,
            image = item,
            repository = repository,
            modifier = Modifier.fillMaxSize(),
          )
        } else {
          Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.BrokenImage, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    }

    val shuffleSpin = remember { Animatable(0f) }
    LaunchedEffect(state.shuffleSeed) {
      if (state.shuffleSeed > 1) {
        shuffleSpin.snapTo(0f)
        shuffleSpin.animateTo(180f, animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium))
        shuffleSpin.snapTo(0f)
      }
    }

    Row(
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier
          .clip(CircleShape)
          .background(Color.Black.copy(alpha = 0.42f))
          .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
          .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (flightClock != null) {
          Box(
            Modifier
              .size(7.dp)
              .background(MaterialTheme.colorScheme.primary, CircleShape),
          )
        }
        Text(
          text = if (flightClock != null) "随心划 · 计入起飞" else "随心划",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
          color = Color.White,
        )
      }

      val isCurrentFavorite = currentImage.uri in favorites
      val favScale by animateFloatAsState(
        targetValue = if (isCurrentFavorite) 1.14f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "bannerFavScale",
      )

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BannerGlassIconButton(
          icon = if (isCurrentFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
          contentDescription = if (isCurrentFavorite) "取消收藏" else "收藏图片",
          iconTint = if (isCurrentFavorite) Color(0xFFFF4D6D) else Color.White,
          iconScale = favScale,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val existing = favoritesPref.get()
            val targetUri = currentImage.uri
            favoritesPref.set(if (targetUri in existing) existing - targetUri else existing + targetUri)
          },
        )
        BannerGlassIconButton(
          icon = Icons.Default.Shuffle,
          contentDescription = "随机换一组",
          iconRotation = shuffleSpin.value,
          onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            state.shuffle()
          },
        )
      }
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

@Composable
private fun BannerGlassIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  enabled: Boolean = true,
  iconTint: Color = Color.White,
  iconRotation: Float = 0f,
  iconScale: Float = 1f,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(34.dp)
      .clip(CircleShape)
      .background(Color.Black.copy(alpha = if (enabled) 0.42f else 0.24f))
      .border(0.8.dp, Color.White.copy(alpha = if (enabled) 0.24f else 0.12f), CircleShape)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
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
  }
}

@Composable
private fun BannerImageCanvas(
  connection: NetworkConnection,
  image: HomeBannerImage,
  repository: NetworkRepository,
  modifier: Modifier = Modifier,
) {
  val cache = koinInject<MemoryThumbnailLoader>()
  val key = "banner:${connection.id}:1024:${image.lastModified}:${image.path}"
  // Synchronous cache read prevents any 1-frame spinner flicker when scrolling back to the top.
  val cached = remember(key) { cache.get(key) }
  val result by produceState<Result<Bitmap>?>(cached?.let { Result.success(it) }, key) {
    if (value != null) return@produceState
    cache.get(key)?.let {
      value = Result.success(it)
      return@produceState
    }
    try {
      val bitmap = loadSmbImageBitmap(repository, connection, image.path, 1024)
      cache.put(key, bitmap)
      value = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      value = Result.failure(e)
    }
  }
  val bitmap = result?.getOrNull()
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
      else -> Icon(
        Icons.Default.BrokenImage,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
