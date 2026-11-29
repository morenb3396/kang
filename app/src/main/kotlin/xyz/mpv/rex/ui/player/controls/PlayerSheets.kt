package xyz.mpv.rex.ui.player.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.Decoder
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.controls.components.sheets.AspectRatioSheet
import xyz.mpv.rex.ui.player.controls.components.sheets.DecodersSheet
import xyz.mpv.rex.ui.player.controls.components.sheets.MoreSheet
import xyz.mpv.rex.ui.player.controls.components.sheets.PlaybackSpeedSheet
import xyz.mpv.rex.ui.player.controls.components.sheets.PlaylistSheet
import xyz.mpv.rex.ui.player.controls.components.sheets.VideoQualitySheet
import kotlinx.collections.immutable.toImmutableList
import org.koin.compose.koinInject
import androidx.compose.runtime.collectAsState as composeCollectAsState
import androidx.compose.runtime.setValue

@Composable
fun PlayerSheets(
  sheetShown: Sheets,
  viewModel: xyz.mpv.rex.ui.player.PlayerViewModel,
  // Decoders sheet
  decoder: Decoder,
  onUpdateDecoder: (Decoder) -> Unit,
  // Speed sheet
  speed: Float,
  speedPresets: List<Float>,
  speedCyclePresets: List<Float> = emptyList(),
  onSpeedChange: (Float) -> Unit,
  onAddSpeedPreset: (Float) -> Unit,
  onRemoveSpeedPreset: (Float) -> Unit,
  onToggleSpeedCyclePreset: (Float) -> Unit = {},
  onResetSpeedPresets: () -> Unit,
  onMakeDefaultSpeed: (Float) -> Unit,
  onResetDefaultSpeed: () -> Unit,
  // More sheet
  onShowSheet: (Sheets) -> Unit,
  onDismissRequest: () -> Unit,
) {
  when (sheetShown) {
    Sheets.None -> {}
    Sheets.Decoders -> {
      DecodersSheet(
        selectedDecoder = decoder,
        onSelect = onUpdateDecoder,
        onDismissRequest,
      )
    }

    Sheets.More -> {
      MoreSheet(
        onDismissRequest = onDismissRequest,
        viewModel = viewModel,
        onShowSheet = onShowSheet,
      )
    }

    Sheets.PlaybackSpeed -> {
      PlaybackSpeedSheet(
        speed,
        onSpeedChange = onSpeedChange,
        speedPresets = speedPresets,
        speedCyclePresets = speedCyclePresets,
        onAddSpeedPreset = onAddSpeedPreset,
        onRemoveSpeedPreset = onRemoveSpeedPreset,
        onToggleSpeedCyclePreset = onToggleSpeedCyclePreset,
        onResetPresets = onResetSpeedPresets,
        onMakeDefault = onMakeDefaultSpeed,
        onResetDefault = onResetDefaultSpeed,
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.AspectRatios -> {
      val playerPreferences = koinInject<xyz.mpv.rex.preferences.PlayerPreferences>()
      val customRatiosSet by playerPreferences.customAspectRatios.collectAsState()
      val currentRatio by viewModel.currentAspectRatio.composeCollectAsState()
      val videoZoom by viewModel.videoZoom.composeCollectAsState()
      val videoPanX by viewModel.videoPanX.composeCollectAsState()
      val videoPanY by viewModel.videoPanY.composeCollectAsState()
      val advancedZoomEnabled by viewModel.advancedZoomEnabled.composeCollectAsState()
      val videoScaleX by viewModel.videoScaleX.composeCollectAsState()
      val videoScaleY by viewModel.videoScaleY.composeCollectAsState()
      val customRatios =
        customRatiosSet.mapNotNull { str ->
          val parts = str.split("|")
          if (parts.size == 2) {
            xyz.mpv.rex.ui.player.controls.components.sheets.AspectRatio(
              label = parts[0],
              ratio = parts[1].toDoubleOrNull() ?: return@mapNotNull null,
              isCustom = true,
            )
          } else {
            null
          }
        }

      AspectRatioSheet(
        currentRatio = currentRatio,
        customRatios = customRatios,
        videoZoom = videoZoom,
        videoPanX = videoPanX,
        videoPanY = videoPanY,
        onZoomChange = { zoom ->
          viewModel.setVideoZoom(zoom)
          playerPreferences.defaultVideoZoom.set(zoom)
        },
        onPanXChange = { panX ->
          viewModel.setVideoPan(panX, viewModel.videoPanY.value)
          playerPreferences.defaultVideoPanX.set(panX)
        },
        onPanYChange = { panY ->
          viewModel.setVideoPan(viewModel.videoPanX.value, panY)
          playerPreferences.defaultVideoPanY.set(panY)
        },
        advancedZoomEnabled = advancedZoomEnabled,
        videoScaleX = videoScaleX,
        videoScaleY = videoScaleY,
        onAdvancedZoomToggle = { enabled ->
          viewModel.setAdvancedZoomEnabled(enabled)
          playerPreferences.advancedZoomEnabled.set(enabled)
          if (!enabled) {
            playerPreferences.defaultVideoScaleX.set(1f)
            playerPreferences.defaultVideoScaleY.set(1f)
          }
        },
        onScaleXChange = { scale ->
          viewModel.setVideoScaleX(scale)
          playerPreferences.defaultVideoScaleX.set(scale)
        },
        onScaleYChange = { scale ->
          viewModel.setVideoScaleY(scale)
          playerPreferences.defaultVideoScaleY.set(scale)
        },
        onResetAdvancedZoom = {
          viewModel.resetAdvancedZoom()
          playerPreferences.defaultVideoScaleX.set(1f)
          playerPreferences.defaultVideoScaleY.set(1f)
        },
        onSelectRatio = { ratio ->
          if (ratio < 0) {
            // Default selected - apply Fit mode
            viewModel.changeVideoAspect(xyz.mpv.rex.ui.player.VideoAspect.Fit)
          } else {
            // Custom ratio selected
            viewModel.setCustomAspectRatio(ratio)
          }
        },
        onAddCustomRatio = { label, ratio ->
          playerPreferences.customAspectRatios.set(customRatiosSet + "$label|$ratio")
          viewModel.setCustomAspectRatio(ratio)
        },
        onDeleteCustomRatio = { ratio ->
          val toRemove = "${ratio.label}|${ratio.ratio}"
          playerPreferences.customAspectRatios.set(customRatiosSet - toRemove)
          // If the deleted ratio is currently active, reset to default (Fit)
          if (kotlin.math.abs(currentRatio - ratio.ratio) < 0.01) {
            viewModel.changeVideoAspect(xyz.mpv.rex.ui.player.VideoAspect.Fit)
          }
        },
        onDismissRequest = onDismissRequest,
      )
    }

    Sheets.Playlist -> {
      // Refresh playlist items when sheet is shown
      LaunchedEffect(Unit) {
        viewModel.refreshPlaylistItems()
      }

      // Observe playlist updates
      val playlist by viewModel.playlistItems.collectAsState()
      val playerPreferences = koinInject<xyz.mpv.rex.preferences.PlayerPreferences>()

      if (playlist.isNotEmpty()) {
        val playlistImmutable = playlist.toImmutableList()
        val totalCount = viewModel.getPlaylistTotalCount()
        val isM3U = viewModel.isPlaylistM3U()
        PlaylistSheet(
          playlist = playlistImmutable,
          onDismissRequest = onDismissRequest,
          onItemClick = { item ->
            viewModel.playPlaylistItem(item.index)
          },
          onReorderItem = { from, to ->
            viewModel.reorderPlaylistItem(from, to)
          },
          onRemoveItems = { indexes ->
            viewModel.removePlaylistItems(indexes)
          },
          totalCount = totalCount,
          isM3UPlaylist = isM3U,
          playerPreferences = playerPreferences,
        )
      }
    }


    Sheets.VideoQuality -> {
      val availableQualities by viewModel.availableVideoQualities.composeCollectAsState()
      val currentQuality by viewModel.currentVideoQuality.composeCollectAsState()
      val context = androidx.compose.ui.platform.LocalContext.current
      val activity = context as? xyz.mpv.rex.ui.player.PlayerActivity

      VideoQualitySheet(
        qualities = availableQualities,
        currentQuality = currentQuality,
        onSelectQuality = { quality ->
          activity?.switchVideoQuality(quality)
        },
        onDismissRequest = onDismissRequest,
      )
    }
  }
}
