package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import xyz.mpv.rex.kang.catalog.KangHiddenMediaStore
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.filterDuplicateThumbnails
import xyz.mpv.rex.kang.catalog.friendlySmbImageError
import xyz.mpv.rex.kang.catalog.kangHiddenFolders
import xyz.mpv.rex.kang.catalog.kangHiddenMedia
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.catalog.naturalPathComparator
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.player.ShortsFraming
import xyz.mpv.rex.kang.recording.FlightClockOverlay
import xyz.mpv.rex.kang.recording.FlightRecording
import xyz.mpv.rex.kang.recording.WatchedVideo
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.recordKangBackdrop
import xyz.mpv.rex.ui.theme.rememberKangBackdrop
import kotlin.math.abs
import kotlin.math.absoluteValue
import kotlin.math.exp

enum class KangGalleryMode {
  GRID,
  SINGLE,
  MANGA,
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KangImageGallery(
  connection: NetworkConnection,
  rootPath: String,
  repository: NetworkRepository,
  onDismiss: () -> Unit,
  directoryImages: List<String>? = null,
  initialImage: String? = null,
  initialMode: KangGalleryMode? = null,
  useDialog: Boolean = true,
  preserveOrder: Boolean = false,
  itemConnections: Map<String, NetworkConnection>? = null,
  onPageSelected: ((Int) -> Unit)? = null,
) {
  val scope = rememberCoroutineScope()
  val appearProgress = remember { Animatable(0f) }
  var dismissing by remember { mutableStateOf(false) }
  val latestOnDismiss by rememberUpdatedState(onDismiss)

  LaunchedEffect(Unit) {
    appearProgress.animateTo(
      targetValue = 1f,
      animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
    )
  }

  val requestDismiss: () -> Unit = {
    if (!dismissing) {
      dismissing = true
      scope.launch {
        appearProgress.animateTo(
          targetValue = 0f,
          animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        )
        latestOnDismiss()
      }
    }
  }

  val content: @Composable () -> Unit = {
    xyz.mpv.rex.kang.catalog.ProvideActiveThumbnailPage(key = connection.id to rootPath) {
      KangImageGalleryContent(
        connection = connection,
        rootPath = rootPath,
        repository = repository,
        onDismiss = requestDismiss,
        appearProgress = appearProgress.value,
        directoryImages = directoryImages,
        initialImage = initialImage,
        initialMode = initialMode,
        preserveOrder = preserveOrder,
        itemConnections = itemConnections,
        onPageSelected = onPageSelected,
        showFlightOverlay = useDialog,
      )
    }
  }

  if (useDialog) {
    Dialog(
      onDismissRequest = requestDismiss,
      properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
      content()
    }
  } else {
    BackHandler(enabled = !dismissing, onBack = requestDismiss)
    content()
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KangImageGalleryContent(
  connection: NetworkConnection,
  rootPath: String,
  repository: NetworkRepository,
  onDismiss: () -> Unit,
  appearProgress: Float,
  directoryImages: List<String>?,
  initialImage: String?,
  initialMode: KangGalleryMode?,
  preserveOrder: Boolean,
  itemConnections: Map<String, NetworkConnection>?,
  onPageSelected: ((Int) -> Unit)?,
  showFlightOverlay: Boolean,
) {
  val history = koinInject<RecentlyPlayedRepository>()
  val flightRecording = koinInject<FlightRecording>()
  val prefs = koinInject<PreferenceStore>()
  val haptic = LocalHapticFeedback.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val favoritesPref = remember(prefs) { prefs.shortsFavorites() }
  val favorites by favoritesPref.collectAsState()
  val hiddenMedia by remember(prefs) { prefs.kangHiddenMedia() }.collectAsState()
  val hiddenFolders by remember(prefs) { prefs.kangHiddenFolders() }.collectAsState()
  var hiddenToast by remember { mutableStateOf<HiddenToastState?>(null) }
  var hiddenToastNonce by remember { mutableIntStateOf(0) }
  val shatterController = rememberTelegramShatterController()
  val galleryBackdrop = xyz.mpv.rex.ui.theme.rememberKangBackdrop()

  LaunchedEffect(hiddenToast?.nonce, hiddenToast?.folderHiddenKey) {
    val activeToast = hiddenToast ?: return@LaunchedEffect
    delay(3_400L)
    if (hiddenToast?.nonce == activeToast.nonce && hiddenToast?.folderHiddenKey == activeToast.folderHiddenKey) {
      hiddenToast = null
    }
  }

  val galleryFlightOwner = remember { Any() }
  DisposableEffect(Unit) {
    onDispose { flightRecording.reportPlayback(galleryFlightOwner, null) }
  }

  val normalizedDirectoryImages = remember(directoryImages, preserveOrder) {
    directoryImages?.let { list ->
      if (preserveOrder) list.distinct()
      else filterDuplicateThumbnails(list).sortedWith(naturalPathComparator)
    }
  }
  var scannedPaths by remember(connection.id, rootPath) { mutableStateOf<List<String>?>(null) }
  var loadFailed by remember(connection.id, rootPath) { mutableStateOf(false) }

  val rawFiles = normalizedDirectoryImages ?: scannedPaths
  val files = remember(rawFiles, hiddenMedia, hiddenFolders, itemConnections, connection.id) {
    rawFiles?.filterNot { path ->
      val connId = itemConnections?.get(path)?.id ?: connection.id
      KangHiddenMediaStore.isHidden(connId, path, hiddenMedia, hiddenFolders)
    }
  }

  var mode by remember(connection.id, rootPath, initialImage, initialMode) {
    mutableStateOf(
      initialMode ?: if (initialImage != null) KangGalleryMode.SINGLE else KangGalleryMode.GRID,
    )
  }
  var currentPageIndex by remember(connection.id, rootPath, initialImage) {
    mutableIntStateOf(
      normalizedDirectoryImages?.indexOf(initialImage)?.takeIf { it >= 0 } ?: 0,
    )
  }
  var hudVisible by remember(mode) { mutableStateOf(true) }
  var mangaZoomed by remember(mode) { mutableStateOf(false) }
  var resetZoomNonce by remember { mutableIntStateOf(0) }

  // Interactive vertical swipe-down-to-dismiss state for SINGLE mode.
  val dismissDragY = remember { Animatable(0f) }
  val dismissThresholdPx = with(density) { 120.dp.toPx() }

  LaunchedEffect(connection.id, rootPath) {
    if (directoryImages == null) {
      try {
        scannedPaths = withContext(Dispatchers.IO) { collectImages(repository, connection, rootPath) }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        loadFailed = true
      }
    }
  }

  LaunchedEffect(files, initialImage) {
    if (files != null && initialImage != null && currentPageIndex == 0) {
      val found = files.indexOf(initialImage)
      if (found > 0) currentPageIndex = found
    }
  }

  val dragProgress = (dismissDragY.value / (dismissThresholdPx * 2.8f)).coerceIn(0f, 1f)
  val backdropAlpha = (appearProgress * (1f - dragProgress * 0.68f)).coerceIn(0f, 1f)
  val enterScale = 0.91f + (appearProgress * 0.09f)
  val dragScale = 1f - (dragProgress * 0.20f)
  val combinedScale = enterScale * dragScale

  Box(
    Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = backdropAlpha)),
  ) {
    var activePath by remember { mutableStateOf<String?>(null) }
    var framing by remember { mutableStateOf(ShortsFraming()) }
    var transforming by remember { mutableStateOf(false) }

    val resolveConnection: (String) -> NetworkConnection = { path ->
      itemConnections?.get(path) ?: connection
    }

    TelegramShatterHost(
      controller = shatterController,
      modifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
          scaleX = combinedScale
          scaleY = combinedScale
          translationY = dismissDragY.value
          alpha = appearProgress
        }
        .recordKangBackdrop(galleryBackdrop),
    ) {
      if (loadFailed) {
        Text("无法读取图片目录", Modifier.align(Alignment.Center), color = Color.White)
      } else if (files == null) {
        CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
      } else if (files.isEmpty()) {
        Text("目录中没有支持的图片", Modifier.align(Alignment.Center), color = Color.White)
      } else {
        when (mode) {
          KangGalleryMode.GRID -> {
            activePath = null
            LazyVerticalGrid(
              columns = GridCells.Adaptive(128.dp),
              modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(top = 60.dp, start = 8.dp, end = 8.dp),
            ) {
              itemsIndexed(files, key = { _, path -> path }) { index, path ->
                RemoteImage(
                  resolveConnection(path),
                  path,
                  repository,
                  512,
                  Modifier
                    .padding(4.dp)
                    .aspectRatio(1f)
                    .clickable {
                      currentPageIndex = index
                      mode = KangGalleryMode.SINGLE
                    },
                  thumbnail = true,
                )
              }
            }
          }

          KangGalleryMode.SINGLE -> {
            val pager = rememberPagerState(
              initialPage = currentPageIndex.coerceIn(files.indices),
              pageCount = { files.size },
            )
            LaunchedEffect(pager.currentPage, files) {
              val idx = pager.currentPage.coerceIn(files.indices)
              if (currentPageIndex != idx) {
                framing = ShortsFraming()
              }
              currentPageIndex = idx
              activePath = files.getOrNull(idx)
              onPageSelected?.invoke(idx)
            }
            HorizontalPager(
              state = pager,
              userScrollEnabled = files.size > 1 && !framing.isZoomed && !transforming && dismissDragY.value == 0f,
              beyondViewportPageCount = 1,
              modifier = Modifier.fillMaxSize(),
            ) { page ->
              val pagePath = files[page]
              val pageConn = resolveConnection(pagePath)
              val isCurrent = page == pager.currentPage
              val pageOffset = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue
              val pageDepthScale = 1f - (pageOffset.coerceIn(0f, 1f) * 0.06f)
              val pageDepthAlpha = 1f - (pageOffset.coerceIn(0f, 1f) * 0.22f)

              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .graphicsLayer {
                    scaleX = pageDepthScale
                    scaleY = pageDepthScale
                    alpha = pageDepthAlpha
                  },
              ) {
                ZoomableRemoteImage(
                  connection = pageConn,
                  path = pagePath,
                  repository = repository,
                  viewing = isCurrent,
                  resetNonce = if (isCurrent) resetZoomNonce else 0,
                  onFramingChanged = { next -> if (isCurrent) framing = next },
                  onTransforming = { active -> if (isCurrent) transforming = active },
                  onSingleTap = { if (isCurrent) hudVisible = !hudVisible },
                  onVerticalDismissDrag = { deltaY ->
                    if (isCurrent) {
                      scope.launch {
                        dismissDragY.snapTo((dismissDragY.value + deltaY).coerceAtLeast(0f))
                      }
                    }
                  },
                  onVerticalDismissEnd = {
                    if (isCurrent) {
                      if (dismissDragY.value >= dismissThresholdPx) {
                        onDismiss()
                      } else {
                        scope.launch {
                          dismissDragY.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
                          )
                        }
                      }
                    }
                  },
                  onDisplayed = if (isCurrent) {
                    {
                      val uri = SmbMediaReference(pageConn.id, pagePath).toUri().toString()
                      val name = pagePath.substringAfterLast('/')
                      flightRecording.reportPlayback(galleryFlightOwner, WatchedVideo(uri, name))
                      history.addRecentlyPlayed(
                        filePath = uri,
                        fileName = name,
                        launchSource = "smb_image",
                      )
                    }
                  } else null,
                )
              }
            }
          }

          KangGalleryMode.MANGA -> {
            KangMangaReader(
              connection = connection,
              rootPath = rootPath,
              files = files,
              initialPage = currentPageIndex,
              repository = repository,
              hudVisible = hudVisible,
              zoomed = mangaZoomed,
              resetZoomNonce = resetZoomNonce,
              onZoomChange = { mangaZoomed = it },
              onToggleHud = { hudVisible = !hudVisible },
              onPageChanged = { idx, path ->
                currentPageIndex = idx
                activePath = path
                onPageSelected?.invoke(idx)
              },
              onPageSettled = { _, path ->
                val conn = resolveConnection(path)
                val uri = SmbMediaReference(conn.id, path).toUri().toString()
                val name = path.substringAfterLast('/')
                flightRecording.reportPlayback(galleryFlightOwner, WatchedVideo(uri, name))
                history.addRecentlyPlayed(
                  filePath = uri,
                  fileName = name,
                  launchSource = "smb_manga",
                )
              },
            )
          }
        }
      }
    }

    val showChrome = hudVisible && dismissDragY.value < 8f && appearProgress > 0.3f
    val canSwitchModes = (files?.size ?: 0) > 1 && itemConnections == null
    val isZoomedNow = (mode == KangGalleryMode.SINGLE && framing.isZoomed) ||
      (mode == KangGalleryMode.MANGA && mangaZoomed)

    AnimatedVisibility(
      visible = showChrome,
      enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { -it / 2 },
      exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 2 },
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth()
        .safeDrawingPadding()
        .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val headerText = when {
          activePath != null -> activePath!!.substringAfterLast('/')
          files != null && files.isNotEmpty() -> {
            val folderLabel = rootPath.trimEnd('/').substringAfterLast('/').ifBlank { "图片" }
            "$folderLabel · ${files.size} 张"
          }
          else -> null
        }
        if (headerText != null) {
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(CircleShape)
              .background(Color.Black.copy(alpha = 0.50f))
              .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
              .padding(horizontal = 13.dp, vertical = 8.dp),
          ) {
            Text(
              text = headerText,
              modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
              color = Color.White,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        } else {
          Box(Modifier.weight(1f))
        }

        AnimatedVisibility(visible = isZoomedNow, enter = fadeIn(), exit = fadeOut()) {
          Surface(
            onClick = {
              resetZoomNonce++
              framing = ShortsFraming()
              mangaZoomed = false
            },
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.56f),
            contentColor = Color.White,
          ) {
            Text(
              "还原",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            )
          }
        }

        if (canSwitchModes) {
          when (mode) {
            KangGalleryMode.GRID, KangGalleryMode.SINGLE -> {
              GalleryGlassPillButton(
                icon = Icons.AutoMirrored.Filled.MenuBook,
                label = "漫画",
                onClick = {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  framing = ShortsFraming()
                  mangaZoomed = false
                  hudVisible = true
                  mode = KangGalleryMode.MANGA
                },
              )
            }

            KangGalleryMode.MANGA -> {
              GalleryGlassPillButton(
                icon = Icons.Default.Photo,
                label = "单页",
                onClick = {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  mangaZoomed = false
                  mode = KangGalleryMode.SINGLE
                },
              )
              GalleryGlassCircleButton(
                icon = Icons.Default.GridView,
                contentDescription = "网格预览",
                onClick = {
                  haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  mangaZoomed = false
                  mode = KangGalleryMode.GRID
                },
              )
            }
          }
        }

        activePath?.let { path ->
          val activeConn = resolveConnection(path)
          val uri = remember(activeConn.id, path) { SmbMediaReference(activeConn.id, path).toUri().toString() }
          val isFav = uri in favorites
          val heartScale by animateFloatAsState(
            targetValue = if (isFav) 1.12f else 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            label = "galleryFavScale",
          )
          GalleryGlassCircleButton(
            icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            contentDescription = if (isFav) "取消收藏，长按不再出现" else "收藏图片，长按不再出现",
            tint = if (isFav) Color(0xFFFF4D6D) else Color.White,
            iconScale = heartScale,
            onClick = {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              val current = favoritesPref.get()
              favoritesPref.set(if (uri in current) current - uri else current + uri)
            },
            onLongClick = {
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              shatterController.shatter {
                val hiddenUri = KangHiddenMediaStore.hideMedia(prefs, activeConn.id, path)
                val folderPath = KangHiddenMediaStore.parentFolderPathOf(path)
                hiddenToast = HiddenToastState(
                  nonce = ++hiddenToastNonce,
                  serverId = activeConn.id,
                  filePath = path,
                  hiddenUri = hiddenUri,
                  folderPath = folderPath,
                )
              }
            },
          )
        }

        GalleryGlassCircleButton(
          icon = Icons.Default.Close,
          contentDescription = "关闭",
          onClick = {
            if (mode == KangGalleryMode.SINGLE && directoryImages == null && initialMode != KangGalleryMode.MANGA) {
              mode = KangGalleryMode.GRID
            } else {
              onDismiss()
            }
          },
        )
      }
    }

    // Bottom subtle page indicator in SINGLE mode when viewing multiple images (e.g., 随心划 5-card deck or 记录详情).
    AnimatedVisibility(
      visible = showChrome && mode == KangGalleryMode.SINGLE && (files?.size ?: 0) > 1,
      enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
      exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 },
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding()
        .padding(bottom = 16.dp),
    ) {
      val total = files?.size ?: 0
      Box(
        modifier = Modifier
          .clip(CircleShape)
          .background(Color.Black.copy(alpha = 0.50f))
          .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
          .padding(horizontal = 14.dp, vertical = 6.dp),
      ) {
        Text(
          text = "${(currentPageIndex + 1).coerceIn(1, total.coerceAtLeast(1))} / $total",
          color = Color.White.copy(alpha = 0.90f),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
        )
      }
    }

    androidx.compose.runtime.CompositionLocalProvider(
      xyz.mpv.rex.ui.theme.LocalKangLayerBackdrop provides galleryBackdrop.layer,
    ) {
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
        pillModifier = Modifier.navigationBarsPadding().padding(bottom = 58.dp),
      )

      if (showFlightOverlay) {
        FlightClockOverlay(showIdleTakeoff = true)
      }
    }
  }
}

@Composable
private fun GalleryGlassPillButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .kangGlass(CircleShape, Color(0xFF141722), darkSurface = true, emphasized = true)
      .clip(CircleShape)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 11.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
    Text(
      label,
      color = Color.White,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.SemiBold,
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGlassCircleButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  tint: Color = Color.White,
  iconScale: Float = 1f,
  iconRotation: Float = 0f,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
) {
  Box(
    modifier = Modifier
      .size(38.dp)
      .kangGlass(CircleShape, Color(0xFF141722), darkSurface = true, emphasized = true)
      .clip(CircleShape)
      .combinedClickable(
        role = Role.Button,
        onClick = onClick,
        onLongClick = onLongClick,
      ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier
        .size(19.dp)
        .graphicsLayer {
          scaleX = iconScale
          scaleY = iconScale
          rotationZ = iconRotation
        },
    )
  }
}

@Composable
private fun ZoomableRemoteImage(
  connection: NetworkConnection,
  path: String,
  repository: NetworkRepository,
  viewing: Boolean,
  resetNonce: Int,
  onFramingChanged: (ShortsFraming) -> Unit,
  onTransforming: (Boolean) -> Unit,
  onSingleTap: () -> Unit,
  onVerticalDismissDrag: (Float) -> Unit,
  onVerticalDismissEnd: () -> Unit,
  onDisplayed: (suspend () -> Unit)?,
) {
  val scope = rememberCoroutineScope()
  val pageToken = xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken.current
  var retry by remember(connection.id, path) { mutableIntStateOf(0) }
  val key = "${connection.id}:full:$path:$retry"
  val result by produceState<Result<Bitmap>?>(null, key) {
    value = null
    try {
      // Decode up to 4096px (GPU texture safe max) so photos remain razor-sharp even when zoomed.
      val bitmap = loadSmbImageBitmap(repository, connection, path, target = 4096, pageToken = pageToken)
      value = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      value = Result.failure(e)
    }
  }
  val bitmap = result?.getOrNull()
  val error = result?.exceptionOrNull()
  LaunchedEffect(key, bitmap, onDisplayed != null) {
    if (bitmap != null) onDisplayed?.invoke()
  }

  // Animated scale & pan: snap 1:1 during active gestures, spring-animate on double-tap & reset.
  val animScale = remember(connection.id, path) { Animatable(1f) }
  val animPanX = remember(connection.id, path) { Animatable(0f) }
  val animPanY = remember(connection.id, path) { Animatable(0f) }
  var logicalFraming by remember(connection.id, path) { mutableStateOf(ShortsFraming()) }
  var animJob by remember(connection.id, path) { mutableStateOf<Job?>(null) }

  val latestOnFramingChanged by rememberUpdatedState(onFramingChanged)
  val latestOnTransforming by rememberUpdatedState(onTransforming)
  val latestOnSingleTap by rememberUpdatedState(onSingleTap)
  val latestOnVerticalDismissDrag by rememberUpdatedState(onVerticalDismissDrag)
  val latestOnVerticalDismissEnd by rememberUpdatedState(onVerticalDismissEnd)

  fun snapFraming(next: ShortsFraming) {
    animJob?.cancel()
    logicalFraming = next
    latestOnFramingChanged(next)
    scope.launch {
      animScale.snapTo(next.scale)
      animPanX.snapTo(next.panX)
      animPanY.snapTo(next.panY)
    }
  }

  fun animateFraming(target: ShortsFraming) {
    animJob?.cancel()
    logicalFraming = target
    latestOnFramingChanged(target)
    animJob = scope.launch {
      val spec = spring<Float>(dampingRatio = 0.84f, stiffness = 420f)
      launch { animScale.animateTo(target.scale, spec) }
      launch { animPanX.animateTo(target.panX, spec) }
      launch { animPanY.animateTo(target.panY, spec) }
    }
  }

  LaunchedEffect(viewing) {
    if (!viewing && logicalFraming.isZoomed) {
      snapFraming(ShortsFraming())
    }
  }

  LaunchedEffect(resetNonce) {
    if (resetNonce > 0 && logicalFraming.isZoomed) {
      animateFraming(ShortsFraming())
    }
  }

  Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
    when {
      bitmap != null -> {
        val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

        // Unified multi-gesture handler:
        // 1) 2-finger pinch + pan (immediate 1:1 tracking, elastic snapback if < 1x)
        // 2) Double-tap (smooth spring zoom 1x <-> 2.5x at tap point)
        // 3) Double-tap + hold + vertical drag (one-handed continuous zoom 1x..4x!)
        // 4) 1-finger pan when zoomed
        // 5) 1-finger swipe-down-to-dismiss when unzoomed
        // 6) Single-tap to toggle HUD
        val gestureModifier = if (viewing) {
          Modifier.pointerInput(connection.id, path, aspect) {
            var lastTapTime = 0L
            var lastTapPos = Offset.Zero
            var singleTapJob: Job? = null

            awaitEachGesture {
              val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
              val downTime = System.currentTimeMillis()
              val downPos = firstDown.position
              val viewport: IntSize = size
              val slop = viewConfiguration.touchSlop
              val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
              val doubleTapSlop = slop * 4f

              val isSecondTap = (downTime - lastTapTime) <= doubleTapTimeout &&
                (downPos - lastTapPos).getDistance() <= doubleTapSlop
              if (isSecondTap) {
                singleTapJob?.cancel()
                singleTapJob = null
              }

              var moved = false
              var totalDrag = Offset.Zero
              var modePinch = false
              var modeZoomPan = false
              var modeOneHandZoom = false
              var modeVerticalDismiss = false
              var oneHandStartFraming = logicalFraming
              var oneHandDragY = 0f

              try {
                while (true) {
                  val event = awaitPointerEvent(PointerEventPass.Initial)
                  val pressedChanges = event.changes.filter { it.pressed }
                  val pointerCount = pressedChanges.size
                  if (pointerCount == 0) break

                  if (pointerCount >= 2) {
                    if (!modePinch) {
                      modePinch = true
                      modeVerticalDismiss = false
                      modeOneHandZoom = false
                      moved = true
                      singleTapJob?.cancel()
                      latestOnTransforming(true)
                    }
                    val center = event.calculateCentroid(useCurrent = false)
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    if (center != Offset.Unspecified) {
                      val next = logicalFraming.transform(viewport, aspect, center, zoom, pan)
                      snapFraming(next)
                    }
                    event.changes.forEach { it.consume() }
                    continue
                  }

                  // Single pointer active
                  val pan = event.calculatePan()
                  totalDrag += pan
                  val dist = totalDrag.getDistance()

                  if (modePinch) {
                    // One finger lifted after pinch: continue panning smoothly if zoomed.
                    if (logicalFraming.isZoomed && pan != Offset.Zero) {
                      val center = pressedChanges.first().position
                      snapFraming(logicalFraming.transform(viewport, aspect, center, 1f, pan))
                    }
                    event.changes.forEach { it.consume() }
                    continue
                  }

                  if (isSecondTap && !modeOneHandZoom && dist > slop) {
                    // Double-tap + drag: one-handed vertical slide-to-zoom!
                    modeOneHandZoom = true
                    moved = true
                    oneHandStartFraming = logicalFraming
                    oneHandDragY = 0f
                    latestOnTransforming(true)
                  }

                  if (modeOneHandZoom) {
                    oneHandDragY += pan.y
                    // Slide down to zoom in, slide up to zoom out (smooth exponential feel).
                    val factor = exp((oneHandDragY / (viewport.height * 0.28f).coerceAtLeast(180f)).toDouble()).toFloat()
                    val targetScale = (oneHandStartFraming.scale * factor).coerceIn(1f, 4f)
                    val relZoom = targetScale / logicalFraming.scale.coerceAtLeast(1f)
                    val next = logicalFraming.transform(viewport, aspect, downPos, relZoom, Offset.Zero)
                    snapFraming(next)
                    event.changes.forEach { it.consume() }
                    continue
                  }

                  if (logicalFraming.isZoomed) {
                    if (!modeZoomPan && dist > slop) {
                      modeZoomPan = true
                      moved = true
                      singleTapJob?.cancel()
                      latestOnTransforming(true)
                    }
                    if (modeZoomPan) {
                      val center = pressedChanges.first().position
                      snapFraming(logicalFraming.transform(viewport, aspect, center, 1f, pan))
                      event.changes.forEach { it.consume() }
                    }
                  } else {
                    // Unzoomed 1-finger drag: downward vertical swipe dismisses, horizontal swipe goes to HorizontalPager!
                    if (!modeVerticalDismiss && !moved && dist > slop) {
                      moved = true
                      if (totalDrag.y > 0f && abs(totalDrag.y) > abs(totalDrag.x) * 1.35f) {
                        modeVerticalDismiss = true
                        singleTapJob?.cancel()
                        latestOnTransforming(true)
                        latestOnVerticalDismissDrag(totalDrag.y)
                        event.changes.forEach { it.consume() }
                      }
                    } else if (modeVerticalDismiss) {
                      latestOnVerticalDismissDrag(pan.y)
                      event.changes.forEach { it.consume() }
                    }
                  }
                }

                // Pointer(s) lifted
                if (modeVerticalDismiss) {
                  latestOnVerticalDismissEnd()
                } else if (!moved && !modePinch && !modeZoomPan && !modeOneHandZoom) {
                  if (isSecondTap) {
                    // Pure double-tap: smooth spring zoom toggle at tap coordinates!
                    lastTapTime = 0L
                    val target = if (logicalFraming.isZoomed) {
                      ShortsFraming()
                    } else {
                      logicalFraming.transform(viewport, aspect, downPos, 2.5f, Offset.Zero)
                    }
                    animateFraming(target)
                  } else {
                    lastTapTime = System.currentTimeMillis()
                    lastTapPos = downPos
                    singleTapJob?.cancel()
                    singleTapJob = scope.launch {
                      delay(doubleTapTimeout)
                      latestOnSingleTap()
                    }
                  }
                } else if ((modePinch || modeOneHandZoom) && logicalFraming.scale < 1.03f) {
                  animateFraming(ShortsFraming())
                }
              } finally {
                if (modePinch || modeZoomPan || modeOneHandZoom || modeVerticalDismiss) {
                  latestOnTransforming(false)
                }
              }
            }
          }
        } else Modifier

        Box(Modifier.fillMaxSize().then(gestureModifier)) {
          Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
              .fillMaxSize()
              .graphicsLayer {
                if (viewing) {
                  val s = animScale.value
                  scaleX = s
                  scaleY = s
                  translationX = animPanX.value * minOf(size.width, size.height * aspect) * s
                  translationY = animPanY.value * minOf(size.height, size.width / aspect) * s
                }
              },
          )
        }
      }
      result == null -> CircularProgressIndicator(color = Color.White)
      else -> Column(
        modifier = Modifier.padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          text = friendlySmbImageError(error),
          color = Color.White.copy(alpha = 0.88f),
          textAlign = TextAlign.Center,
          style = MaterialTheme.typography.bodyMedium,
        )
        FilledTonalButton(onClick = { retry++ }, shape = CircleShape) {
          Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
          Text("重试", modifier = Modifier.padding(start = 6.dp))
        }
      }
    }
  }
}

@Composable
internal fun RemoteImage(
  connection: NetworkConnection,
  path: String,
  repository: NetworkRepository,
  target: Int,
  modifier: Modifier,
  lastModified: Long = 0,
  thumbnail: Boolean = false,
  onDisplayed: (suspend () -> Unit)? = null,
) {
  val cache = koinInject<MemoryThumbnailLoader>()
  val pageToken = xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken.current
  val isPageActive = xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage()
  val connectionStatuses by repository.connectionStatuses.collectAsState()
  val isOnline = connectionStatuses[connection.id]?.isConnected == true
  val key = "${connection.id}:$target:$lastModified:$path"
  var result by remember(key, thumbnail) {
    mutableStateOf<Result<Bitmap>?>(if (thumbnail) cache.get(key)?.let { Result.success(it) } else null)
  }
  LaunchedEffect(key, thumbnail, isOnline, isPageActive) {
    if (result?.isSuccess == true) return@LaunchedEffect
    if (thumbnail) {
      cache.getOrLoadFromDisk(key)?.let {
        result = Result.success(it)
        return@LaunchedEffect
      }
    }
    if (!isPageActive) return@LaunchedEffect
    result = null
    try {
      val bitmap = loadSmbImageBitmap(repository, connection, path, target, pageToken = pageToken)
      if (thumbnail) cache.putAndPersist(key, bitmap)
      result = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      result = Result.failure(e)
    }
  }
  val bitmap = result?.getOrNull()
  LaunchedEffect(key, bitmap, onDisplayed != null) {
    if (bitmap != null) onDisplayed?.invoke()
  }
  Box(modifier, contentAlignment = Alignment.Center) {
    when {
      bitmap != null -> Image(
        bitmap.asImageBitmap(),
        null,
        Modifier.fillMaxSize(),
        contentScale = ContentScale.Fit,
      )
      thumbnail -> Icon(Icons.Default.Image, contentDescription = null)
      result == null -> CircularProgressIndicator()
      else -> Text("无法加载图片")
    }
  }
}

private suspend fun collectImages(
  repository: NetworkRepository,
  connection: NetworkConnection,
  root: String,
): List<String> {
  val result = mutableListOf<String>()
  suspend fun visit(path: String) {
    repository.listFiles(connection, path).getOrThrow().forEach { entry ->
      when {
        entry.isDirectory && !entry.isHidden -> visit(entry.path)
        !entry.isDirectory && MediaKinds.isImage(entry.name) -> result += entry.path
      }
    }
  }
  visit(root)
  return filterDuplicateThumbnails(result).sortedWith(naturalPathComparator)
}
