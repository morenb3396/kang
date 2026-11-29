package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.filterDuplicateThumbnails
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
) {
  val history = koinInject<RecentlyPlayedRepository>()
  val flightRecording = koinInject<FlightRecording>()
  val prefs = koinInject<PreferenceStore>()
  val haptic = LocalHapticFeedback.current
  val favoritesPref = remember(prefs) { prefs.shortsFavorites() }
  val favorites by favoritesPref.collectAsState()

  val galleryFlightOwner = remember { Any() }
  DisposableEffect(Unit) {
    onDispose { flightRecording.reportPlayback(galleryFlightOwner, null) }
  }

  val normalizedDirectoryImages = remember(directoryImages) {
    directoryImages?.let { filterDuplicateThumbnails(it).sortedWith(naturalPathComparator) }
  }
  var scannedPaths by remember(connection.id, rootPath) { mutableStateOf<List<String>?>(null) }
  var loadFailed by remember(connection.id, rootPath) { mutableStateOf(false) }

  val files = normalizedDirectoryImages ?: scannedPaths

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
  var mangaHudVisible by remember(mode) { mutableStateOf(true) }
  var mangaZoomed by remember(mode) { mutableStateOf(false) }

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

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
  ) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      var activePath by remember { mutableStateOf<String?>(null) }
      var framing by remember { mutableStateOf(ShortsFraming()) }
      var transforming by remember { mutableStateOf(false) }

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
                  connection,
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
            LaunchedEffect(pager.settledPage, files) {
              framing = ShortsFraming()
              currentPageIndex = pager.settledPage.coerceIn(files.indices)
              activePath = files.getOrNull(currentPageIndex)
            }
            HorizontalPager(
              state = pager,
              userScrollEnabled = files.size > 1 && !framing.isZoomed && !transforming,
              beyondViewportPageCount = 1,
              modifier = Modifier.fillMaxSize(),
            ) { page ->
              val pagePath = files[page]
              val isCurrent = page == pager.settledPage
              ZoomableRemoteImage(
                connection = connection,
                path = pagePath,
                repository = repository,
                viewing = isCurrent,
                framing = if (isCurrent) framing else ShortsFraming(),
                onTransform = { transform -> if (isCurrent) framing = transform(framing) },
                onTransforming = { if (isCurrent) transforming = it },
                onDisplayed = if (isCurrent) {
                  {
                    val uri = SmbMediaReference(connection.id, pagePath).toUri().toString()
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

          KangGalleryMode.MANGA -> {
            KangMangaReader(
              connection = connection,
              files = files,
              initialPage = currentPageIndex,
              repository = repository,
              hudVisible = mangaHudVisible,
              zoomed = mangaZoomed,
              onZoomChange = { mangaZoomed = it },
              onToggleHud = { mangaHudVisible = !mangaHudVisible },
              onPageChanged = { idx, path ->
                currentPageIndex = idx
                activePath = path
              },
              onPageSettled = { _, path ->
                val uri = SmbMediaReference(connection.id, path).toUri().toString()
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

      val showTopBar = mode != KangGalleryMode.MANGA || mangaHudVisible
      val canSwitchModes = (files?.size ?: 0) > 1
      val isZoomedNow = (mode == KangGalleryMode.SINGLE && framing.isZoomed) ||
        (mode == KangGalleryMode.MANGA && mangaZoomed)

      AnimatedVisibility(
        visible = showTopBar,
        enter = fadeIn() + slideInVertically { -it / 2 },
        exit = fadeOut() + slideOutVertically { -it / 2 },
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
                    mangaHudVisible = true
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
            val uri = remember(connection.id, path) { SmbMediaReference(connection.id, path).toUri().toString() }
            val isFav = uri in favorites
            val heartScale by animateFloatAsState(
              targetValue = if (isFav) 1.12f else 1f,
              animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
              label = "galleryFavScale",
            )
            GalleryGlassCircleButton(
              icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
              contentDescription = if (isFav) "取消收藏" else "收藏图片",
              tint = if (isFav) Color(0xFFFF4D6D) else Color.White,
              iconScale = heartScale,
              onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val current = favoritesPref.get()
                favoritesPref.set(if (uri in current) current - uri else current + uri)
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

      FlightClockOverlay()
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
      .clip(CircleShape)
      .background(Color.Black.copy(alpha = 0.50f))
      .border(0.8.dp, Color.White.copy(alpha = 0.24f), CircleShape)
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

@Composable
private fun GalleryGlassCircleButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  tint: Color = Color.White,
  iconScale: Float = 1f,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(36.dp)
      .clip(CircleShape)
      .background(Color.Black.copy(alpha = 0.50f))
      .border(0.8.dp, Color.White.copy(alpha = 0.24f), CircleShape)
      .clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier
        .size(19.dp)
        .graphicsLayer { scaleX = iconScale; scaleY = iconScale },
    )
  }
}

@Composable
private fun ZoomableRemoteImage(
  connection: NetworkConnection,
  path: String,
  repository: NetworkRepository,
  viewing: Boolean,
  framing: ShortsFraming,
  onTransform: ((ShortsFraming) -> ShortsFraming) -> Unit,
  onTransforming: (Boolean) -> Unit,
  onDisplayed: (suspend () -> Unit)?,
) {
  var retry by remember(connection.id, path) { mutableIntStateOf(0) }
  val key = "${connection.id}:full:$path:$retry"
  val result by produceState<Result<Bitmap>?>(null, key) {
    value = null
    try {
      // Decode up to 4096px (GPU texture safe max) so photos remain razor-sharp even when zoomed.
      val bitmap = loadSmbImageBitmap(repository, connection, path, target = 4096)
      value = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      value = Result.failure(e)
    }
  }
  val bitmap = result?.getOrNull()
  LaunchedEffect(key, bitmap, onDisplayed != null) {
    if (bitmap != null) onDisplayed?.invoke()
  }

  val latestFraming by rememberUpdatedState(framing)
  val latestTransform by rememberUpdatedState(onTransform)
  val latestTransforming by rememberUpdatedState(onTransforming)

  Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
    when {
      bitmap != null -> {
        val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        val doubleTapModifier = if (viewing) {
          Modifier.pointerInput(connection.id, path, aspect) {
            detectTapGestures(
              onDoubleTap = { tapOffset ->
                val viewport = size
                latestTransform { current ->
                  if (current.isZoomed) ShortsFraming()
                  else current.transform(viewport, aspect, tapOffset, 2.5f, Offset.Zero)
                }
              },
            )
          }
        } else Modifier

        val pinchPanModifier = if (viewing) {
          Modifier.pointerInput(connection.id, path, aspect) {
            awaitEachGesture {
              awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
              var event = awaitPointerEvent(PointerEventPass.Initial)
              while (!latestFraming.isZoomed && event.changes.count { it.pressed } == 1) {
                event = awaitPointerEvent(PointerEventPass.Initial)
              }
              if (event.changes.none { it.pressed }) return@awaitEachGesture

              val viewport = size
              val slop = viewConfiguration.touchSlop
              var panAccum = Offset.Zero
              var startedTransform = event.changes.count { it.pressed } > 1
              if (startedTransform) latestTransforming(true)
              try {
                while (event.changes.any { it.pressed }) {
                  val pointerCount = event.changes.count { it.pressed }
                  val center = event.calculateCentroid(useCurrent = false)
                  val zoom = event.calculateZoom()
                  val pan = event.calculatePan()
                  if (!startedTransform) {
                    panAccum += pan
                    if (pointerCount > 1 || panAccum.getDistance() > slop) {
                      startedTransform = true
                      latestTransforming(true)
                    }
                  }
                  if (startedTransform && center != Offset.Unspecified) {
                    latestTransform { it.transform(viewport, aspect, center, zoom, pan) }
                    event.changes.forEach { it.consume() }
                  }
                  event = awaitPointerEvent(PointerEventPass.Initial)
                }
                if (startedTransform) {
                  event.changes.forEach { it.consume() }
                }
              } finally {
                if (startedTransform) latestTransforming(false)
              }
            }
          }
        } else Modifier

        Box(Modifier.fillMaxSize().then(doubleTapModifier).then(pinchPanModifier)) {
          Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
              .fillMaxSize()
              .graphicsLayer {
                if (viewing) {
                  scaleX = framing.scale
                  scaleY = framing.scale
                  translationX = framing.panX * minOf(size.width, size.height * aspect) * framing.scale
                  translationY = framing.panY * minOf(size.height, size.width / aspect) * framing.scale
                }
              },
          )
        }
      }
      result == null -> CircularProgressIndicator(color = Color.White)
      else -> Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text("无法加载图片", color = Color.White.copy(alpha = 0.85f))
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
  val key = "${connection.id}:$target:$lastModified:$path"
  val cached = remember(key, thumbnail) { if (thumbnail) cache.get(key) else null }
  val result by produceState<Result<Bitmap>?>(cached?.let { Result.success(it) }, key) {
    if (value != null) return@produceState
    if (thumbnail) {
      cache.get(key)?.let {
        value = Result.success(it)
        return@produceState
      }
    }
    try {
      val bitmap = loadSmbImageBitmap(repository, connection, path, target)
      if (thumbnail) cache.put(key, bitmap)
      value = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      value = Result.failure(e)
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
