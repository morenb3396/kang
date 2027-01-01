package xyz.mpv.rex.ui.browser.cards

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken
import xyz.mpv.rex.preferences.UiSettings
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.utils.media.MediaFormatter
import org.koin.compose.koinInject
import kotlin.math.roundToInt

@Composable
fun NetworkVideoCard(
  file: NetworkFile,
  connection: NetworkConnection,
  uiSettings: UiSettings,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  isSelected: Boolean = false,
) {
  val thumbnailRepository = koinInject<ThumbnailRepository>()
  val networkRepository = koinInject<NetworkRepository>()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage()
  val connectionStatuses by networkRepository.connectionStatuses.collectAsState()
  val isOnline = connectionStatuses[connection.id]?.isConnected == true
  val targetThumbnailSize = 144.dp
  val thumbWidthPx = with(LocalDensity.current) { targetThumbnailSize.toPx().roundToInt() }
  var thumbnail by remember(connection.id, file.path, file.lastModified, thumbWidthPx) {
    mutableStateOf(thumbnailRepository.getThumbnailViaProxyFromMemory(connection.id, file.path, thumbWidthPx))
  }

  if (uiSettings.showNetworkThumbnails) {
    LaunchedEffect(connection.id, file.path, file.lastModified, thumbWidthPx, isOnline, isPageActive) {
      if (thumbnail == null && isPageActive) {
        val loaded = thumbnailRepository.getThumbnailViaProxy(
          path = file.path,
          name = file.name,
          size = file.size,
          connection = connection,
          dimension = thumbWidthPx,
          pageToken = pageToken,
        )
        if (loaded != null) {
          thumbnail = loaded
        }
      }
    }
  }

  val maxLines = if (uiSettings.unlimitedNameLines) Int.MAX_VALUE else 2
  val cover = thumbnail.takeIf { uiSettings.showNetworkThumbnails }

  BaseMediaCard(
    title = file.name,
    modifier = modifier,
    thumbnailSize = targetThumbnailSize,
    thumbnail = cover?.asImageBitmap(),
    thumbnailAspectRatio = 1f,
    thumbnailIcon = if (cover == null) {
      {
        Icon(
          Icons.Filled.PlayArrow,
          contentDescription = null,
          modifier = Modifier.size(48.dp),
          tint = MaterialTheme.colorScheme.secondary,
        )
      }
    } else null,
    onClick = onClick,
    onLongClick = onLongClick,
    isSelected = isSelected,
    maxTitleLines = maxLines,
    chipsContent = {
      if (uiSettings.showSizeChip && file.size > 0) {
        MediaMetadataChip(text = MediaFormatter.formatFileSize(file.size))
      }
      if (file.lastModified > 0) {
        MediaMetadataChip(text = MediaFormatter.formatDate(file.lastModified))
      }
    }
  )
}
