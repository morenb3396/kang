package xyz.mpv.rex.ui.player.controls.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import `is`.xyz.mpv.Utils
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.player.ResumePromptData
import xyz.mpv.rex.ui.theme.KangLiquidDialog

@Composable
fun ResumePlaybackPromptDialog(
  promptData: ResumePromptData,
  onConfirmResume: (Int) -> Unit,
  onRestart: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val prettyPos = Utils.prettyTime(promptData.position)
  val message = if (promptData.duration > 0) {
    stringResource(
      R.string.player_resume_prompt_message_with_duration,
      prettyPos,
      Utils.prettyTime(promptData.duration),
    )
  } else {
    stringResource(R.string.player_resume_prompt_message, prettyPos)
  }

  KangLiquidDialog(
    onDismissRequest = onDismiss,
    title = stringResource(R.string.player_resume_prompt_title),
    modifier = modifier,
    confirmLabel = stringResource(R.string.player_resume_action_resume),
    onConfirm = { onConfirmResume(promptData.position) },
    dismissLabel = stringResource(R.string.player_resume_action_start_over),
    onDismissAction = onRestart,
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
