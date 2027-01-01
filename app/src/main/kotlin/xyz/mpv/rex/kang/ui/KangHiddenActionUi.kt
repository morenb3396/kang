package xyz.mpv.rex.kang.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mpv.rex.ui.theme.kangGlass

internal data class HiddenToastState(
  val nonce: Int,
  val serverId: Long,
  val filePath: String,
  val hiddenUri: String,
  val folderPath: String,
  val folderHiddenKey: String? = null,
) {
  val folderDisplayName: String
    get() = folderPath.substringAfterLast('/').ifBlank { "根目录" }
}

/**
 * Ultra-compact, text-free floating Liquid Glass dual-button pill shown after Telegram-style
 * particle dismissal ("不再出现"). Contains ONLY 「屏蔽文件夹」 + 「撤销」, and tapping any
 * blank space outside dismisses it immediately.
 */
@Composable
internal fun KangHiddenActionToastBar(
  state: HiddenToastState?,
  onHideFolder: (HiddenToastState) -> Unit,
  onUndo: (HiddenToastState) -> Unit,
  onDismiss: () -> Unit,
  pillAlignment: Alignment = Alignment.BottomCenter,
  pillModifier: Modifier = Modifier,
) {
  if (state == null) return

  // Full-size transparent tap catcher: clicking anywhere outside the compact pill closes it at once.
  Box(
    modifier = Modifier
      .fillMaxSize()
      .pointerInput(state.nonce) {
        detectTapGestures(onTap = { onDismiss() })
      },
  ) {
    AnimatedVisibility(
      visible = true,
      enter = fadeIn(tween(150)) + scaleIn(
        initialScale = 0.86f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
      ),
      exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.88f, animationSpec = tween(140)),
      modifier = Modifier
        .align(pillAlignment)
        .then(pillModifier),
    ) {
      val showFolderBtn = state.folderHiddenKey == null && state.folderPath.isNotBlank()
      Row(
        modifier = Modifier
          .kangGlass(CircleShape, Color(0xFF141722), darkSurface = true, emphasized = true)
          .pointerInput(Unit) { detectTapGestures(onTap = {}) } // Swallow taps inside the pill
          .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (showFolderBtn) {
          Row(
            modifier = Modifier
              .clip(CircleShape)
              .background(Color(0xFFFF4D6D).copy(alpha = 0.22f))
              .clickable { onHideFolder(state) }
              .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              Icons.Default.FolderOff,
              contentDescription = "屏蔽文件夹",
              tint = Color(0xFFFFB3C1),
              modifier = Modifier.size(13.dp),
            )
            Text(
              text = "屏蔽文件夹",
              color = Color(0xFFFFD6DE),
              fontSize = 11.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
            )
          }
          Box(
            modifier = Modifier
              .width(1.dp)
              .height(14.dp)
              .background(Color.White.copy(alpha = 0.16f)),
          )
        }
        Row(
          modifier = Modifier
            .clip(CircleShape)
            .clickable { onUndo(state) }
            .padding(horizontal = 10.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Icon(
            Icons.AutoMirrored.Filled.Undo,
            contentDescription = "撤销",
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(13.dp),
          )
          Text(
            text = "撤销",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }
  }
}
