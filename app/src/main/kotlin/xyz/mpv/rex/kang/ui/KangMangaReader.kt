package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.kang.catalog.friendlySmbImageError
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.server.KangMangaProgressStore
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.theme.kangGlass
import kotlin.math.roundToInt

private const val MANGA_PAGE_DECODE_TARGET = 2560
private const val MANGA_MAX_ZOOM = 3.0f

/**
 * Bounded session-only in-memory bitmap LRU cache for continuous manga pages.
 * Never writes to disk and is evicted immediately when leaving Manga Mode.
 */
private class MangaPageMemoryCache {
  private val maxBytes = (Runtime.getRuntime().maxMemory() / 6L)
    .coerceIn(24L * 1024 * 1024, 96L * 1024 * 1024)
    .toInt()
  private val lru = object : LruCache<String, Bitmap>(maxBytes) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
  }

  fun get(key: String): Bitmap? = lru.get(key)
  fun put(key: String, bitmap: Bitmap) { lru.put(key, bitmap) }
  fun clear() = lru.evictAll()
}

@Composable
internal fun KangMangaReader(
  connection: NetworkConnection,
  rootPath: String,
  files: List<String>,
  initialPage: Int,
  repository: NetworkRepository,
  hudVisible: Boolean,
  zoomed: Boolean,
  resetZoomNonce: Int,
  onZoomChange: (Boolean) -> Unit,
  onToggleHud: () -> Unit,
  onPageChanged: (index: Int, path: String) -> Unit,
  onPageSettled: suspend (index: Int, path: String) -> Unit,
) {
  val prefs = koinInject<PreferenceStore>()
  val scope = rememberCoroutineScope()
  val safeInitial = initialPage.coerceIn(files.indices)
  val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitial)
  val pageCache = remember(connection.id) { MangaPageMemoryCache() }
  val aspectRatios = remember(connection.id) { mutableStateMapOf<String, Float>() }

  // Default to page 1 (or tapped page), and offer a non-blocking prompt if a previous reading page exists.
  val savedResumePage = remember(connection.id, rootPath, files.size) {
    KangMangaProgressStore.getSavedPage(prefs, connection.id, rootPath)
      ?.pageIndex
      ?.takeIf { it > 0 && it in files.indices && it != safeInitial }
  }
  var resumePromptVisible by remember(connection.id, rootPath, savedResumePage) {
    mutableStateOf(savedResumePage != null)
  }
  var allowProgressSave by remember(connection.id, rootPath, savedResumePage) {
    mutableStateOf(savedResumePage == null)
  }

  DisposableEffect(pageCache) {
    onDispose { pageCache.clear() }
  }

  val currentIndex by remember(files) {
    derivedStateOf {
      val layout = listState.layoutInfo
      val visible = layout.visibleItemsInfo
      if (visible.isEmpty()) {
        listState.firstVisibleItemIndex.coerceIn(files.indices)
      } else {
        // Pick the page covering the vertical midpoint of the viewport for accurate chapter tracking.
        val mid = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
        val centered = visible.firstOrNull { mid in it.offset..(it.offset + it.size) }
        (centered?.index ?: listState.firstVisibleItemIndex).coerceIn(files.indices)
      }
    }
  }

  LaunchedEffect(currentIndex, files) {
    files.getOrNull(currentIndex)?.let { path ->
      onPageChanged(currentIndex, path)
    }
    if (currentIndex > 0 && !allowProgressSave) {
      allowProgressSave = true
      resumePromptVisible = false
    }
  }

  // Report settled page to history, Flight Recording, and reading progress memory.
  LaunchedEffect(currentIndex, listState.isScrollInProgress, files, allowProgressSave) {
    if (!listState.isScrollInProgress) {
      delay(220)
      files.getOrNull(currentIndex)?.let { path ->
        onPageSettled(currentIndex, path)
        if (allowProgressSave) {
          KangMangaProgressStore.savePage(
            prefs = prefs,
            serverId = connection.id,
            rootPath = rootPath,
            pageIndex = currentIndex,
            totalPages = files.size,
          )
        }
      }
    }
  }

  // Prefetch the next 2 pages into the in-memory cache so continuous vertical scrolling stays instant.
  LaunchedEffect(currentIndex, files, connection.id) {
    val upcoming = listOf(currentIndex + 1, currentIndex + 2).filter { it in files.indices }
    for (idx in upcoming) {
      val path = files[idx]
      val key = "${connection.id}:manga:$path"
      if (pageCache.get(key) == null) {
        withContext(Dispatchers.IO) {
          try {
            val bitmap = loadSmbImageBitmap(repository, connection, path, MANGA_PAGE_DECODE_TARGET)
            pageCache.put(key, bitmap)
            aspectRatios[path] = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            // Item composable handles individual retry UI if a page fails.
          }
        }
      }
    }
  }

  var viewportSize by remember { mutableStateOf(IntSize.Zero) }
  val zoomAnim = remember { Animatable(1f) }
  var panX by remember { mutableFloatStateOf(0f) }

  fun clampPan(rawPanX: Float, scale: Float): Float {
    val maxPan = if (viewportSize.width > 0) (viewportSize.width * (scale - 1f) / 2f).coerceAtLeast(0f) else 0f
    return rawPanX.coerceIn(-maxPan, maxPan)
  }

  LaunchedEffect(resetZoomNonce) {
    if (resetZoomNonce > 0) {
      panX = 0f
      onZoomChange(false)
      zoomAnim.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium))
    }
  }

  LaunchedEffect(zoomed) {
    if (!zoomed && zoomAnim.value > 1.02f) {
      panX = 0f
      zoomAnim.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium))
    }
  }

  val currentScale = zoomAnim.value
  val isZoomedNow = currentScale > 1.02f
  val clampedPanX = clampPan(panX, currentScale)

  var scrubbingPage by remember { mutableStateOf<Float?>(null) }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .clipToBounds()
      .onSizeChanged { viewportSize = it }
      // 2-finger continuous pinch-to-zoom (1x..3x) without blocking 1-finger vertical LazyColumn scrolling.
      .pointerInput(viewportSize) {
        awaitEachGesture {
          awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          var pinchStarted = false
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressedCount = event.changes.count { it.pressed }
            if (pressedCount == 0) break
            if (pressedCount >= 2) {
              pinchStarted = true
              val zoomDelta = event.calculateZoom()
              val panDelta = event.calculatePan()
              val nextScale = (zoomAnim.value * zoomDelta).coerceIn(1f, MANGA_MAX_ZOOM)
              panX = clampPan(panX + panDelta.x, nextScale)
              scope.launch { zoomAnim.snapTo(nextScale) }
              onZoomChange(nextScale > 1.02f)
              event.changes.forEach { it.consume() }
            }
          }
          if (pinchStarted && zoomAnim.value < 1.04f) {
            panX = 0f
            onZoomChange(false)
            scope.launch {
              zoomAnim.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium))
            }
          }
        }
      }
      .pointerInput(viewportSize) {
        detectTapGestures(
          onTap = { onToggleHud() },
          onDoubleTap = { tapOffset ->
            if (zoomAnim.value > 1.05f) {
              panX = 0f
              onZoomChange(false)
              scope.launch {
                zoomAnim.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium))
              }
            } else {
              val targetScale = 2.0f
              val centerX = viewportSize.width / 2f
              panX = clampPan(centerX - tapOffset.x, targetScale)
              onZoomChange(true)
              scope.launch {
                zoomAnim.animateTo(targetScale, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium))
              }
            }
          },
        )
      }
      .then(
        if (isZoomedNow) {
          Modifier.pointerInput(viewportSize, currentScale) {
            detectHorizontalDragGestures { change, dragAmount ->
              change.consume()
              panX = clampPan(panX + dragAmount, zoomAnim.value)
            }
          }
        } else Modifier,
      ),
  ) {
    LazyColumn(
      state = listState,
      modifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
          scaleX = currentScale
          scaleY = currentScale
          translationX = clampedPanX
        },
      contentPadding = PaddingValues(vertical = 0.dp),
      verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
      itemsIndexed(
        items = files,
        key = { _, path -> path },
      ) { index, path ->
        MangaPageRow(
          index = index,
          path = path,
          connection = connection,
          repository = repository,
          cache = pageCache,
          rememberedRatio = aspectRatios[path],
          onRatioMeasured = { ratio -> aspectRatios[path] = ratio },
        )
      }
    }

    // Non-blocking Resume Reading prompt banner when saved reading progress exists.
    AnimatedVisibility(
      visible = resumePromptVisible && savedResumePage != null,
      enter = fadeIn() + slideInVertically { -it / 2 },
      exit = fadeOut() + slideOutVertically { -it / 2 },
      modifier = Modifier
        .align(Alignment.TopCenter)
        .safeDrawingPadding()
        .padding(top = 64.dp, start = 16.dp, end = 16.dp),
    ) {
      val targetPage = savedResumePage ?: 0
      Row(
        modifier = Modifier
          .kangGlass(CircleShape, Color(0xFF141418), darkSurface = true)
          .padding(start = 14.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Default.History,
          contentDescription = null,
          tint = Color.White.copy(alpha = 0.9f),
          modifier = Modifier.size(17.dp),
        )
        Text(
          text = "上次读到第 ${targetPage + 1} / ${files.size} 页",
          color = Color.White,
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.Medium,
        )
        Surface(
          onClick = {
            resumePromptVisible = false
            allowProgressSave = true
            scope.launch { listState.scrollToItem(targetPage) }
          },
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
          Text(
            text = "恢复位置",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
          )
        }
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button) {
              resumePromptVisible = false
              allowProgressSave = true
            },
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "忽略恢复",
            tint = Color.White.copy(alpha = 0.72f),
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }

    // Subtle unobtrusive progress micro-badge when immersive HUD is hidden.
    AnimatedVisibility(
      visible = !hudVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier
        .align(Alignment.BottomEnd)
        .navigationBarsPadding()
        .padding(end = 12.dp, bottom = 10.dp),
    ) {
      Box(
        modifier = Modifier
          .clip(CircleShape)
          .background(Color.Black.copy(alpha = 0.45f))
          .padding(horizontal = 10.dp, vertical = 4.dp),
      ) {
        Text(
          text = "${currentIndex + 1} / ${files.size}",
          color = Color.White.copy(alpha = 0.78f),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
        )
      }
    }

    // Bottom Liquid Glass page scrubber bar when HUD is shown.
    AnimatedVisibility(
      visible = hudVisible && files.size > 1,
      enter = fadeIn() + slideInVertically { it / 2 },
      exit = fadeOut() + slideOutVertically { it / 2 },
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding()
        .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
      val displayPage = (scrubbingPage?.roundToInt() ?: currentIndex).coerceIn(files.indices)
      val displayName = files.getOrNull(displayPage)?.substringAfterLast('/').orEmpty()
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .kangGlass(RoundedCornerShape(24.dp), Color(0xFF141418), darkSurface = true)
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "${displayPage + 1} / ${files.size}",
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = displayName,
            modifier = Modifier
              .weight(1f)
              .basicMarquee(iterations = Int.MAX_VALUE),
            color = Color.White.copy(alpha = 0.72f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          MangaStepButton(
            icon = Icons.Default.ChevronLeft,
            contentDescription = "上一页",
            enabled = currentIndex > 0,
            onClick = {
              allowProgressSave = true
              resumePromptVisible = false
              val target = (currentIndex - 1).coerceAtLeast(0)
              scope.launch { listState.animateScrollToItem(target) }
            },
          )
          Slider(
            value = scrubbingPage ?: currentIndex.toFloat(),
            onValueChange = { scrubbingPage = it },
            onValueChangeFinished = {
              allowProgressSave = true
              resumePromptVisible = false
              val target = (scrubbingPage?.roundToInt() ?: currentIndex).coerceIn(files.indices)
              scrubbingPage = null
              scope.launch { listState.scrollToItem(target) }
            },
            valueRange = 0f..(files.lastIndex.coerceAtLeast(1)).toFloat(),
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
              thumbColor = Color.White,
              activeTrackColor = MaterialTheme.colorScheme.primary,
              inactiveTrackColor = Color.White.copy(alpha = 0.24f),
            ),
          )
          MangaStepButton(
            icon = Icons.Default.ChevronRight,
            contentDescription = "下一页",
            enabled = currentIndex < files.lastIndex,
            onClick = {
              allowProgressSave = true
              resumePromptVisible = false
              val target = (currentIndex + 1).coerceAtMost(files.lastIndex)
              scope.launch { listState.animateScrollToItem(target) }
            },
          )
        }
      }
    }
  }
}

@Composable
private fun MangaStepButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(32.dp)
      .clip(CircleShape)
      .background(Color.White.copy(alpha = if (enabled) 0.12f else 0.04f))
      .border(0.6.dp, Color.White.copy(alpha = if (enabled) 0.20f else 0.08f), CircleShape)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = Color.White.copy(alpha = if (enabled) 0.95f else 0.35f),
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
private fun MangaPageRow(
  index: Int,
  path: String,
  connection: NetworkConnection,
  repository: NetworkRepository,
  cache: MangaPageMemoryCache,
  rememberedRatio: Float?,
  onRatioMeasured: (Float) -> Unit,
) {
  var retry by remember(connection.id, path) { mutableIntStateOf(0) }
  val cacheKey = "${connection.id}:manga:$path"
  var result by remember(cacheKey, retry) {
    mutableStateOf<Result<Bitmap>?>(if (retry == 0) cache.get(cacheKey)?.let { Result.success(it) } else null)
  }

  LaunchedEffect(cacheKey, retry) {
    if (result?.isSuccess == true) return@LaunchedEffect
    if (retry == 0) {
      cache.get(cacheKey)?.let {
        result = Result.success(it)
        return@LaunchedEffect
      }
    }
    result = null
    try {
      val bitmap = loadSmbImageBitmap(repository, connection, path, MANGA_PAGE_DECODE_TARGET)
      cache.put(cacheKey, bitmap)
      onRatioMeasured(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1))
      result = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      result = Result.failure(e)
    }
  }

  val bitmap = result?.getOrNull()
  val error = result?.exceptionOrNull()
  if (bitmap != null) {
    val ratio = (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)).coerceIn(0.12f, 6f)
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    Image(
      bitmap = imageBitmap,
      contentDescription = "第 ${index + 1} 页",
      contentScale = ContentScale.FillWidth,
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(ratio),
    )
  } else {
    val placeholderModifier = if (rememberedRatio != null) {
      Modifier
        .fillMaxWidth()
        .aspectRatio(rememberedRatio.coerceIn(0.25f, 3f))
    } else {
      Modifier
        .fillMaxWidth()
        .height(420.dp)
    }
    Box(
      modifier = placeholderModifier.background(Color(0xFF0B0B0F)),
      contentAlignment = Alignment.Center,
    ) {
      if (result == null) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "${index + 1}",
            color = Color.White.copy(alpha = 0.34f),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
          )
          CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            strokeWidth = 2.dp,
            color = Color.White.copy(alpha = 0.55f),
          )
        }
      } else {
        Column(
          modifier = Modifier.padding(horizontal = 24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            "第 ${index + 1} 页 · ${friendlySmbImageError(error)}",
            color = Color.White.copy(alpha = 0.80f),
            style = MaterialTheme.typography.bodySmall,
          )
          FilledTonalButton(onClick = { retry++ }, shape = CircleShape) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Text("重试", modifier = Modifier.padding(start = 6.dp))
          }
        }
      }
    }
  }
}
