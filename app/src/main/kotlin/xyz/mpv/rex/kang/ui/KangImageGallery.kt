package xyz.mpv.rex.kang.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.repository.NetworkRepository

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KangImageGallery(
  connection: NetworkConnection,
  rootPath: String,
  repository: NetworkRepository,
  onDismiss: () -> Unit,
) {
  var paths by remember(rootPath) { mutableStateOf<List<String>?>(null) }
  var selected by remember { mutableStateOf<Int?>(null) }
  LaunchedEffect(connection.id, rootPath) {
    paths = withContext(Dispatchers.IO) { collectImages(repository, connection, rootPath) }
  }
  Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
      val files = paths
      if (files == null) {
        CircularProgressIndicator(Modifier.align(Alignment.Center))
      } else if (files.isEmpty()) {
        Text("目录中没有支持的图片", Modifier.align(Alignment.Center))
      } else if (selected == null) {
        LazyVerticalGrid(
          columns = GridCells.Adaptive(128.dp),
          modifier = Modifier.fillMaxSize().padding(top = 64.dp, start = 8.dp, end = 8.dp),
        ) {
          itemsIndexed(files, key = { _, path -> path }) { index, path ->
            RemoteImage(connection, path, repository, 512, Modifier.padding(4.dp).clickable { selected = index })
          }
        }
      } else {
        val pager = rememberPagerState(initialPage = selected!!, pageCount = { files.size })
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
          var scale by remember(page) { mutableFloatStateOf(1f) }
          RemoteImage(
            connection,
            files[page],
            repository,
            2048,
            Modifier.fillMaxSize()
              .graphicsLayer(scaleX = scale, scaleY = scale)
              .pointerInput(page) { detectTransformGestures { _, _, zoom, _ -> scale = (scale * zoom).coerceIn(1f, 5f) } },
          )
        }
      }
      IconButton(onClick = { if (selected != null) selected = null else onDismiss() }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
        Icon(Icons.Default.Close, contentDescription = "关闭")
      }
    }
  }
}

@Composable
private fun RemoteImage(
  connection: NetworkConnection,
  path: String,
  repository: NetworkRepository,
  target: Int,
  modifier: Modifier,
) {
  val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, path, target) {
    value = withContext(Dispatchers.IO) {
      repository.openFile(connection, path).getOrNull()?.use { input ->
        val bytes = input.readBytes()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > target * 2 || bounds.outHeight / sample > target * 2) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
      }
    }
  }
  Box(modifier, contentAlignment = Alignment.Center) {
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
      ?: CircularProgressIndicator()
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
