package xyz.mpv.rex.kang.ui

import xyz.mpv.rex.kang.recording.FlightClockOverlay
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import org.koin.compose.koinInject
import xyz.mpv.rex.repository.NetworkRepository

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KangImageGallery(
  connection: NetworkConnection,
  rootPath: String,
  repository: NetworkRepository,
  onDismiss: () -> Unit,
  directoryImages: List<String>? = null,
  initialImage: String? = null,
) {
  val history = koinInject<RecentlyPlayedRepository>()
  var scannedPaths by remember(connection.id, rootPath) { mutableStateOf<List<String>?>(null) }
  var loadFailed by remember(connection.id, rootPath) { mutableStateOf(false) }
  var selected by remember(initialImage) {
    mutableStateOf(directoryImages?.indexOf(initialImage)?.takeIf { it >= 0 })
  }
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
  Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
      val files = directoryImages ?: scannedPaths
      if (loadFailed) {
        Text("无法读取图片目录", Modifier.align(Alignment.Center))
      } else if (files == null) {
        CircularProgressIndicator(Modifier.align(Alignment.Center))
      } else if (files.isEmpty()) {
        Text("目录中没有支持的图片", Modifier.align(Alignment.Center))
      } else if (selected == null) {
        LazyVerticalGrid(
          columns = GridCells.Adaptive(128.dp),
          modifier = Modifier.fillMaxSize().padding(top = 64.dp, start = 8.dp, end = 8.dp),
        ) {
          itemsIndexed(files, key = { _, path -> path }) { index, path ->
            RemoteImage(connection, path, repository, 512, Modifier.padding(4.dp).aspectRatio(1f).clickable { selected = index })
          }
        }
      } else {
        val pager = rememberPagerState(initialPage = selected!!.coerceIn(files.indices), pageCount = { files.size })
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
          var scale by remember(page) { mutableFloatStateOf(1f) }
          val zoomState = rememberTransformableState { zoom, _, _ -> scale = (scale * zoom).coerceIn(1f, 5f) }
          RemoteImage(
            connection,
            files[page],
            repository,
            2048,
            Modifier.fillMaxSize()
              .transformable(zoomState, canPan = { false })
              .graphicsLayer(scaleX = scale, scaleY = scale),
            onDisplayed = if (page == pager.settledPage) {
              {
                val path = files[page]
                history.addRecentlyPlayed(
                  filePath = SmbMediaReference(connection.id, path).toUri().toString(),
                  fileName = path.substringAfterLast('/'),
                  launchSource = "smb_image",
                )
              }
            } else null,
          )
        }
      }
      IconButton(onClick = { if (selected != null && directoryImages == null) selected = null else onDismiss() }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
        Icon(Icons.Default.Close, contentDescription = "关闭")
      }
      FlightClockOverlay()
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
  val cache = org.koin.compose.koinInject<xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader>()
  val key = "${connection.id}:$target:$lastModified:$path"
  val result by produceState<Result<android.graphics.Bitmap>?>(null, key) {
    value = null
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
      bitmap != null -> Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(),
        contentScale = ContentScale.Fit)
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
  return result.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
}
