package xyz.mpv.rex.ui.browser.cards

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken
import xyz.mpv.rex.repository.NetworkRepository

@Composable
internal fun SmbVideoPreview(serverId: Long, file: NetworkFile, modifier: Modifier = Modifier) {
  val servers = koinInject<NetworkRepository>()
  val thumbnails = koinInject<ThumbnailRepository>()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage()
  val bitmap by produceState<Bitmap?>(null, serverId, file, pageToken, isPageActive) {
    val cached = thumbnails.getThumbnailViaProxyFromMemory(serverId, file.path, 512)
    if (cached != null) {
      value = cached
    } else if (isPageActive) {
      value = servers.getConnectionById(serverId)?.let {
        thumbnails.getThumbnailViaProxy(file.path, file.name, file.size, it, 512, pageToken = pageToken)
      }
    }
  }
  Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
    val preview = bitmap
    if (preview != null) {
      Image(preview.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    } else {
      Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White.copy(alpha = 0.75f))
    }
  }
}
