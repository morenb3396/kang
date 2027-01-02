package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import xyz.mpv.rex.preferences.preference.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.ui.player.Panels
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.VideoAspect
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import xyz.mpv.rex.ui.theme.controlColor
import xyz.mpv.rex.ui.theme.spacing
import dev.vivvvek.seeker.Segment

import androidx.compose.foundation.shape.RoundedCornerShape

@Composable
fun TopPlayerControlsPortrait(
  mediaTitle: String?,
  hideBackground: Boolean,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  viewModel: PlayerViewModel,
) {
  val appearancePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AppearancePreferences>()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val playlistModeEnabled = viewModel.hasPlaylistSupport()
  val clickEvent = LocalPlayerButtonsClickEvent.current

  val contentColor = when {
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.primary
      else MaterialTheme.colorScheme.onPrimaryContainer
    }
    else -> if (hideBackground) controlColor else MaterialTheme.colorScheme.onSurface
  }

  ControlsGroup(
    shape = RoundedCornerShape(16.dp),
    modifier = Modifier.width(IntrinsicSize.Max).height(42.dp),
  ) {
    ControlsButton(
      icon = Icons.AutoMirrored.Default.ArrowBack,
      onClick = onBackPress,
      modifier = Modifier.size(38.dp),
    )

    if (!hideBackground) {
      Box(
        modifier = Modifier
          .width(1.dp)
          .height(16.dp)
          .background(
            if (enableGlass) Color.White.copy(alpha = 0.18f)
            else if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
          )
      )
    }

    val titleInteractionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    Box(
      modifier =
        Modifier
          .fillMaxHeight()
          .clip(RoundedCornerShape(14.dp))
          .clickable(
            interactionSource = titleInteractionSource,
            indication = ripple(bounded = true),
            enabled = playlistModeEnabled,
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.Playlist)
            },
          )
          .padding(horizontal = 8.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          mediaTitle ?: "",
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.weight(1f, fill = false),
        )
        viewModel.getPlaylistInfo()?.let { playlistInfo ->
          Text(
            " • $playlistInfo",
            maxLines = 1,
            overflow = TextOverflow.Visible,
            style = MaterialTheme.typography.bodySmall,
            color = contentColor.copy(alpha = 0.75f),
          )
        }
      }
    }
  }
}

@Composable
fun TopRightPlayerControlsPortrait(
  onOpenSheet: (Sheets) -> Unit,
) {
  // Minimal portrait top-right: info-only SMB rate pill. All interactive actions moved to thumb-zone bottom bar.
  ControlsGroup(
    shape = RoundedCornerShape(16.dp),
  ) {
    SmbReadRate()
  }
}

@Composable
fun BottomPlayerControlsPortrait(
  buttons: List<PlayerButton>,
  chapters: List<Segment>,
  currentChapter: Int?,
  isSpeedNonOne: Boolean,
  currentZoom: Float,
  aspect: VideoAspect,
  mediaTitle: String?,
  hideBackground: Boolean,
  decoder: xyz.mpv.rex.ui.player.Decoder,
  playbackSpeed: Float,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  onOpenPanel: (Panels) -> Unit,
  viewModel: PlayerViewModel,
  activity: PlayerActivity,
  bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
  val scrollState = rememberScrollState()
  val clickEvent = LocalPlayerButtonsClickEvent.current
  val spacing = MaterialTheme.spacing
  val hasPlaylist = viewModel.hasPlaylistSupport()
  val canPrev = hasPlaylist && viewModel.hasPrevious()
  val canNext = hasPlaylist && viewModel.hasNext()
  val filteredButtons = remember(buttons) {
    buttons.filter { it != PlayerButton.LOCK_CONTROLS && it != PlayerButton.MORE_OPTIONS }
  }

  androidx.compose.runtime.LaunchedEffect(scrollState.isScrollInProgress) {
    if (scrollState.isScrollInProgress) {
      while (scrollState.isScrollInProgress) {
        clickEvent()
        kotlinx.coroutines.delay(1000)
      }
    }
  }

  // One-handed thumb-zone Liquid Glass dock: prev/next, multi-highlight, A-B loop, favorite, user tools & More.
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(bottom = bottomPadding)
      .height(50.dp)
      .horizontalScroll(scrollState),
    horizontalArrangement = Arrangement.Start,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Spacer(modifier = Modifier.width(spacing.medium))

    ControlsGroup(
      shape = RoundedCornerShape(18.dp),
    ) {
      if (hasPlaylist) {
        ControlsButton(
          icon = Icons.Default.SkipPrevious,
          onClick = {
            if (canPrev) {
              clickEvent()
              viewModel.playPrevious()
            }
          },
          color = if (canPrev) null else Color.White.copy(alpha = 0.32f),
          modifier = Modifier.size(40.dp),
        )
        ControlsButton(
          icon = Icons.Default.SkipNext,
          onClick = {
            if (canNext) {
              clickEvent()
              viewModel.playNext()
            }
          },
          color = if (canNext) null else Color.White.copy(alpha = 0.32f),
          modifier = Modifier.size(40.dp),
        )
      }

      xyz.mpv.rex.kang.player.PlayerQuickMemoryButton(
        buttonSize = 40.dp,
        onSeekToExact = { seconds -> viewModel.seekToExact(seconds) },
      )
      xyz.mpv.rex.kang.player.PlayerAbLoopButton(buttonSize = 40.dp)
      SmbFavoriteButton(buttonSize = 40.dp)

      filteredButtons.forEach { button ->
        RenderPlayerButton(
          button = button,
          chapters = chapters,
          currentChapter = currentChapter,
          isPortrait = true,
          isSpeedNonOne = isSpeedNonOne,
          currentZoom = currentZoom,
          aspect = aspect,
          mediaTitle = mediaTitle,
          hideBackground = hideBackground,
          onBackPress = onBackPress,
          onOpenSheet = onOpenSheet,
          onOpenPanel = onOpenPanel,
          viewModel = viewModel,
          activity = activity,
          decoder = decoder,
          playbackSpeed = playbackSpeed,
          buttonSize = 40.dp,
        )
      }

      ControlsButton(
        icon = Icons.Default.MoreVert,
        onClick = {
          clickEvent()
          onOpenSheet(Sheets.More)
        },
        modifier = Modifier.size(40.dp),
      )
    }

    Spacer(modifier = Modifier.width(spacing.medium))
  }
}
