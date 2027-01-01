package xyz.mpv.rex.kang.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.navigation3.runtime.NavBackStack
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.theme.KangLiquidDialog
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.media.MediaUtils

@Serializable
internal data class KangImageItem(
  val serverId: Long,
  val path: String,
)

internal fun NavBackStack<Screen>.openRecentMedia(path: String, context: Context, source: String) {
  val reference = SmbMediaReference.fromUri(Uri.parse(path))
  if (reference != null && MediaKinds.isImage(reference.path)) {
    add(KangImageHistoryRoute(reference.connectionId, reference.path))
  } else {
    MediaUtils.playFile(path, context, source)
  }
}

internal fun NavBackStack<Screen>.openImageDeck(
  items: List<KangImageItem>,
  initialIndex: Int,
) {
  if (items.isEmpty()) return
  val safeIndex = initialIndex.coerceIn(items.indices)
  val target = items[safeIndex]
  add(
    KangImageHistoryRoute(
      serverId = target.serverId,
      path = target.path,
      items = items,
    ),
  )
}

@Serializable
internal data class KangImageHistoryRoute(
  val serverId: Long,
  val path: String,
  val items: List<KangImageItem> = emptyList(),
) : Screen {
  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val repository = koinInject<NetworkRepository>()
    val effectiveItems = items.ifEmpty { listOf(KangImageItem(serverId, path)) }

    val resolved by produceState<Result<Map<Long, NetworkConnection>>?>(null, serverId, items) {
      val serverIds = effectiveItems.mapTo(linkedSetOf()) { it.serverId }
      val found = linkedMapOf<Long, NetworkConnection>()
      for (id in serverIds) {
        repository.getConnectionById(id)?.let { found[id] = it }
      }
      value = if (found[serverId] != null) {
        Result.success(found)
      } else {
        Result.failure(IllegalStateException("找不到服务器"))
      }
    }

    val serverMap = resolved?.getOrNull()
    val primaryServer = serverMap?.get(serverId)

    if (primaryServer != null) {
      val validItems = effectiveItems.filter { it.serverId in serverMap }
      val distinctPaths = validItems.map { it.path }.distinct()
      val multiServer = validItems.map { it.serverId }.distinct().size > 1
      val perPathConnections = if (multiServer) {
        validItems.associate { it.path to serverMap.getValue(it.serverId) }
      } else {
        null
      }

      KangImageGallery(
        connection = primaryServer,
        rootPath = path.substringBeforeLast('/', ""),
        repository = repository,
        directoryImages = distinctPaths.ifEmpty { listOf(path) },
        initialImage = path,
        useDialog = false,
        preserveOrder = true,
        itemConnections = perPathConnections,
        onDismiss = { backstack.navigateBack() },
      )
    } else if (resolved == null) {
      Box(
        modifier = Modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator(color = Color.White)
      }
    } else {
      KangLiquidDialog(
        onDismissRequest = { backstack.navigateBack() },
        title = "服务器不可用",
        confirmLabel = "返回",
        onConfirm = { backstack.navigateBack() },
        dismissLabel = null,
        onDismissAction = null,
      ) {
        Text("找不到该图片所属的 SMB 服务器，可能已被删除。")
      }
    }
  }
}
