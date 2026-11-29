package xyz.mpv.rex.kang.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.navigation3.runtime.NavBackStack
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.media.MediaUtils

internal fun NavBackStack<Screen>.openRecentMedia(path: String, context: Context, source: String) {
  val reference = SmbMediaReference.fromUri(Uri.parse(path))
  if (reference != null && MediaKinds.isImage(reference.path)) {
    add(KangImageHistoryRoute(reference.connectionId, reference.path))
  } else {
    MediaUtils.playFile(path, context, source)
  }
}

@Serializable
internal data class KangImageHistoryRoute(val serverId: Long, val path: String) : Screen {
  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val repository = koinInject<NetworkRepository>()
    val resolved by produceState<Result<NetworkConnection>?>(null, serverId) {
      value = repository.getConnectionById(serverId)?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("找不到服务器"))
    }
    val server = resolved?.getOrNull()
    if (server != null) {
      KangImageGallery(
        connection = server,
        rootPath = path.substringBeforeLast('/', ""),
        repository = repository,
        directoryImages = listOf(path),
        initialImage = path,
        onDismiss = { backstack.navigateBack() },
      )
    } else {
      AlertDialog(
        onDismissRequest = { backstack.navigateBack() },
        title = { Text(if (resolved == null) "正在打开图片" else "服务器不可用") },
        text = { if (resolved == null) CircularProgressIndicator() },
        confirmButton = { TextButton(onClick = { backstack.navigateBack() }) { Text("返回") } },
      )
    }
  }
}
