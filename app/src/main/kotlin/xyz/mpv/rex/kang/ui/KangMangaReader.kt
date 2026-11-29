package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.theme.kangGlass
import kotlin.math.roundToInt

private const val MANGA_PAGE_DECODE_TARGET = 2560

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
  files: List<String>,
  initialPage: Int,
  repository: NetworkRepository,
  hudVisible: Boolean,
  zoomed: Boolean,
  onZoomChange: (Boolean) -> Unit,
  onToggleHud: () -> Unit,
  onPageChanged: (index: Int, path: String) -> Unit,
  onPageSettled: suspend (index: Int, path: String) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val safeInitial = initialPage.coerceIn(files.indices)
  val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitial)
  val pageCache = remember(connection.id) { MangaPageMemoryCache() }
  val aspectRatios = remember(connection.id) { mutableStateMapOf<String, Float>() }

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
  }

  // Report settled page to history & Flight Recording with a short debounce during fast flings.
  LaunchedEffect(currentIndex, listState.isScrollInProgress, files) {
    if (!listState.isScrollInProgress) {
      delay(220)
      files.getOrNull(currentIndex)?.let { path ->
        onPageSettled(currentIndex, path)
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
  var panX by remember { mutableFloatStateOf(0f) }
  val animatedZoom by animateFloatAsState(
    targetValue = if (zoomed) 2.0f else 1.0f,
    animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
    label = "mangaZoomScale",
  )
  LaunchedEffect(zoomed) {
    if (!zoomed) panX = 0f
  }

  val maxPanX = if (viewportSize.width > 0) (viewportSize.width * (animatedZoom - 1f) / 2f).coerceAtLeast(0f) else 0f
  val clampedPanX = panX.coerceIn(-maxPanX, maxPanX)

  var scrubbingPage by remember { mutableStateOf<Float?>(null) }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black)
      .clipToBounds()
      .onSizeChanged { viewportSize = it }
      .pointerInput(Unit) {
        detectTapGestures(
          onTap = { onToggleHud() },
          onDoubleTap = { tapOffset ->
            if (zoomed) {
              onZoomChange(false)
            } else {
              val centerX = viewportSize.width / 2f
              val desired = (centerX - tapOffset.x)
              val limit = (viewportSize.width * 0.5f).coerceAtLeast(0f)
              panX = desired.coerceIn(-limit, limit)
              onZoomChange(true)
            }
          },
        )
      }
      .then(
        if (zoomed) {
          Modifier.pointerInput(maxPanX) {
            detectHorizontalDragGestures { change, dragAmount ->
              change.consume()
              panX = (panX + dragAmount).coerceIn(-maxPanX, maxPanX)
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
          scaleX = animatedZoom
          scaleY = animatedZoom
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
              val target = (currentIndex - 1).coerceAtLeast(0)
              scope.launch { listState.animateScrollToItem(target) }
            },
          )
          Slider(
            value = scrubbingPage ?: currentIndex.toFloat(),
            onValueChange = { scrubbingPage = it },
            onValueChangeFinished = {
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
  val cached = remember(cacheKey, retry) { if (retry == 0) cache.get(cacheKey) else null }

  val result by produceState<Result<Bitmap>?>(cached?.let { Result.success(it) }, cacheKey, retry) {
    if (value != null) return@produceState
    if (retry == 0) {
      cache.get(cacheKey)?.let {
        value = Result.success(it)
        return@produceState
      }
    }
    try {
      val bitmap = loadSmbImageBitmap(repository, connection, path, MANGA_PAGE_DECODE_TARGET)
      cache.put(cacheKey, bitmap)
      onRatioMeasured(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1))
      value = Result.success(bitmap)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      value = Result.failure(e)
    }
  }

  val bitmap = result?.getOrNull()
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
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text("第 ${index + 1} 页加载失败", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyMedium)
          FilledTonalButton(onClick = { retry++ }, shape = CircleShape) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Text("重试", modifier = Modifier.padding(start = 6.dp))
          }
        }
      }
    }
  }
}
