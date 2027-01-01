package xyz.mpv.rex.kang.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import xyz.mpv.rex.kang.catalog.LocalThumbnailPageToken
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.kang.catalog.ShortsMedia
import xyz.mpv.rex.kang.catalog.loadSmbImageBitmap
import xyz.mpv.rex.kang.player.ShortsFraming
import xyz.mpv.rex.repository.NetworkRepository

@Composable
internal fun ShortsPhotoPage(
  media: ShortsMedia,
  repository: NetworkRepository,
  viewing: Boolean,
  framing: ShortsFraming,
  onTransform: ((ShortsFraming) -> ShortsFraming) -> Unit,
  onTransforming: (Boolean) -> Unit,
) {
  val cache = koinInject<MemoryThumbnailLoader>()
  val history = koinInject<RecentlyPlayedRepository>()
  val pageToken = LocalThumbnailPageToken.current
  val isPageActive = xyz.mpv.rex.kang.catalog.rememberIsActiveThumbnailPage()
  var retry by remember(media) { mutableIntStateOf(0) }
  val target = if (viewing) 2048 else 512
  val cacheKey = "${media.serverId}:$target:${media.file.lastModified}:${media.file.path}"
  var result by remember(cacheKey, retry) {
    mutableStateOf<Result<Bitmap>?>(if (!viewing) cache.get(cacheKey)?.let { Result.success(it) } else null)
  }
  LaunchedEffect(cacheKey, retry, isPageActive) {
    if (result?.isSuccess == true) return@LaunchedEffect
    if (!viewing) {
      cache.getOrLoadFromDisk(cacheKey)?.let {
        result = Result.success(it)
        return@LaunchedEffect
      }
    }
    if (!isPageActive) return@LaunchedEffect
    try {
      val server = repository.getConnectionById(media.serverId) ?: error("服务器不可用")
      val bitmap = loadSmbImageBitmap(repository, server, media.file.path, target, pageToken = pageToken)
      if (!viewing) cache.putAndPersist(cacheKey, bitmap)
      result = Result.success(bitmap)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      result = Result.failure(error)
    }
  }
  val bitmap = result?.getOrNull()
  LaunchedEffect(media.reference, viewing, bitmap) {
    if (viewing && bitmap != null) {
      history.addRecentlyPlayed(
        filePath = media.reference.toUri().toString(),
        fileName = media.file.name,
        fileSize = media.file.size.coerceAtLeast(0L),
        launchSource = "smb_image",
      )
    }
  }
  val latestFraming by rememberUpdatedState(framing)
  val latestTransform by rememberUpdatedState(onTransform)
  val latestTransforming by rememberUpdatedState(onTransforming)

  Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds(), contentAlignment = Alignment.Center) {
    when {
      bitmap != null -> {
        val aspect = bitmap.width.toFloat() / bitmap.height
        val gesture = if (viewing) Modifier.pointerInput(media.reference, aspect) {
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var event = awaitPointerEvent(PointerEventPass.Initial)
            while (!latestFraming.isZoomed && event.changes.count { it.pressed } == 1) {
              event = awaitPointerEvent(PointerEventPass.Initial)
            }
            if (event.changes.none { it.pressed }) return@awaitEachGesture

            val viewport = size
            latestTransforming(true)
            try {
              while (event.changes.any { it.pressed }) {
                val center = event.calculateCentroid(useCurrent = false)
                if (center != Offset.Unspecified) {
                  val zoom = event.calculateZoom()
                  val pan = event.calculatePan()
                  latestTransform { it.transform(viewport, aspect, center, zoom, pan) }
                }
                event.changes.forEach { it.consume() }
                event = awaitPointerEvent(PointerEventPass.Initial)
              }
              event.changes.forEach { it.consume() }
            } finally {
              latestTransforming(false)
            }
          }
        } else Modifier
        Box(Modifier.fillMaxSize().then(gesture)) {
          Image(
            bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize().graphicsLayer {
              if (viewing) {
                scaleX = framing.scale
                scaleY = framing.scale
                translationX = framing.panX * minOf(size.width, size.height * aspect) * framing.scale
                translationY = framing.panY * minOf(size.height, size.width / aspect) * framing.scale
              }
            },
            contentScale = ContentScale.Fit,
          )
        }
      }
      !viewing -> Icon(Icons.Default.Image, null, tint = Color.White.copy(alpha = 0.75f))
      result == null -> CircularProgressIndicator()
      else -> Button(onClick = { retry++ }) { Text("图片加载失败，重试") }
    }
  }
}
