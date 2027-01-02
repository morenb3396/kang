package xyz.mpv.rex.ui.player.controls

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOn
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ShuffleOn
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import xyz.mpv.rex.ui.player.controls.components.glassSurface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.widget.Toast
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import java.util.Locale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.isAvailableInKang
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.Panels
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.VideoAspect
import xyz.mpv.rex.ui.player.controls.components.sheets.toFixed
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.theme.controlColor
import xyz.mpv.rex.ui.theme.spacing
import dev.vivvvek.seeker.Segment

@Composable
internal fun SmbReadRate() {
  val rate by produceState<Long?>(null) {
    while (true) {
      value = runCatching {
        val path = MPVLib.getPropertyString("path")
        if (path != null && NetworkStreamingProxy.isRegisteredStream(path, NetworkProtocol.SMB)) {
          MPVLib.getPropertyDouble("cache-speed")?.toLong()?.coerceAtLeast(0) ?: 0L
        } else {
          null
        }
      }.getOrNull()
      delay(1_000)
    }
  }
  val bytesPerSecond = rate ?: return
  val label = if (bytesPerSecond >= 1024 * 1024) {
    String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024))
  } else {
    "${bytesPerSecond / 1024} KB/s"
  }
  Box(Modifier.widthIn(min = 84.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterEnd) {
    Text(
      text = label,
      color = LocalContentColor.current,
      style = MaterialTheme.typography.labelMedium,
      maxLines = 1,
      modifier = Modifier.semantics { contentDescription = "SMB 拉取速度 $label" },
    )
  }
}

@Composable
internal fun SmbFavoriteButton(buttonSize: Dp = 38.dp) {
  val prefs = koinInject<PreferenceStore>()
  val context = LocalContext.current
  val favoritesPref = remember(prefs) { prefs.shortsFavorites() }
  val favorites by favoritesPref.collectAsState()
  val smbUri by produceState<String?>(null) {
    while (true) {
      value = runCatching {
        val path = MPVLib.getPropertyString("path")
        NetworkStreamingProxy.smbMediaReference(path)?.toUri()?.toString()
      }.getOrNull()
      delay(600)
    }
  }
  val activeUri = smbUri ?: return
  val isFav = activeUri in favorites
  ControlsButton(
    icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
    color = if (isFav) Color(0xFFFF4D6D) else null,
    isActive = isFav,
    title = if (isFav) "取消收藏" else "收藏视频",
    onClick = {
      val current = favoritesPref.get()
      val added = activeUri !in current
      favoritesPref.set(if (added) current + activeUri else current - activeUri)
      Toast.makeText(context, if (added) "已加入 Kang 收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
    },
    modifier = Modifier.size(buttonSize),
  )
}

@Composable
fun RenderPlayerButton(
  button: PlayerButton,
  chapters: List<Segment>,
  currentChapter: Int?,
  isPortrait: Boolean,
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
  buttonSize: Dp = 40.dp,
  isMoreSheet: Boolean = false,
) {
  if (!button.isAvailableInKang()) return

  val appearancePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AppearancePreferences>()
  val gesturePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.GesturePreferences>()
  val doubleTapChapterToSkip by gesturePreferences.doubleTapChapterToSkip.collectAsState()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val inDock = xyz.mpv.rex.ui.player.controls.components.LocalInControlsDock.current
  val itemShape = if (inDock) RoundedCornerShape(14.dp) else RoundedCornerShape(12.dp)
  
  val surfaceColor = when {
    hideBackground -> Color.Transparent
    enableGlass -> Color.Transparent
    matchTheme -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
  }
  
  val contentColor = when {
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.primary
      else MaterialTheme.colorScheme.onPrimaryContainer
    }
    else -> if (hideBackground) controlColor else MaterialTheme.colorScheme.onSurface
  }
  
  val activeSurfaceColor = when {
    hideBackground -> Color.Transparent
    enableGlass -> Color.White.copy(alpha = 0.20f)
    matchTheme -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
    else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.90f)
  }
  
  val activeContentColor = when {
    enableGlass -> Color.White
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.secondary
      else MaterialTheme.colorScheme.onSecondaryContainer
    }
    else -> MaterialTheme.colorScheme.primary
  }
  
  val borderColor = if (hideBackground || enableGlass) null else BorderStroke(
    1.dp,
    if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
  )
  
  val activeBorderColor = when {
    hideBackground -> null
    enableGlass -> BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))
    matchTheme -> BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
  }

  val clickEvent = LocalPlayerButtonsClickEvent.current
  when (button) {
    PlayerButton.BACK_ARROW -> {
      ControlsButton(
        icon = Icons.AutoMirrored.Default.ArrowBack,
        onClick = onBackPress,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.VIDEO_TITLE -> {
      val playlistModeEnabled = viewModel.hasPlaylistSupport()

      val titleInteractionSource = remember { MutableInteractionSource() }

      if (inDock) {
        Box(
          modifier =
            Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable(
                interactionSource = titleInteractionSource,
                indication = ripple(
                  bounded = true,
                ),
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
                stringResource(R.string.playlist_separator, playlistInfo),
                maxLines = 1,
                overflow = TextOverflow.Visible,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = 0.75f),
              )
            }
          }
        }
      } else {
        Surface(
          shape = itemShape,
          color = surfaceColor,
          contentColor = contentColor,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
          border = borderColor,
          modifier =
            Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable(
                interactionSource = titleInteractionSource,
                indication = ripple(
                  bounded = true,
                ),
                enabled = playlistModeEnabled,
                onClick = {
                  clickEvent()
                  onOpenSheet(Sheets.Playlist)
                },
              ),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier
                .padding(
                  horizontal = MaterialTheme.spacing.smaller,
                  vertical = MaterialTheme.spacing.smaller,
                ),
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
                stringResource(R.string.playlist_separator, playlistInfo),
                maxLines = 1,
                overflow = TextOverflow.Visible,
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        }
      }
    }

    PlayerButton.PLAYBACK_SPEED -> {
      val playerPreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.PlayerPreferences>()
      val speedCyclePresetsSet by playerPreferences.speedCyclePresets.collectAsState()
      val sortedCyclePresets = remember(speedCyclePresetsSet) {
        speedCyclePresetsSet.mapNotNull { it.toFloatOrNull() }.sorted().ifEmpty { listOf(1.0f) }
      }

      val cycleSpeed = {
        val currentIndex = sortedCyclePresets.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.01f }
        val nextSpeed = if (currentIndex != -1) {
          sortedCyclePresets[(currentIndex + 1) % sortedCyclePresets.size]
        } else {
          sortedCyclePresets.firstOrNull { it > playbackSpeed + 0.01f } ?: sortedCyclePresets.first()
        }
        `is`.xyz.mpv.MPVLib.setPropertyFloat("speed", nextSpeed.toFixed(2))
      }

      val showText = isSpeedNonOne || isMoreSheet

      @OptIn(ExperimentalFoundationApi::class)
      Surface(
        shape = itemShape,
        color = if (isSpeedNonOne) activeSurfaceColor else surfaceColor,
        contentColor = if (isSpeedNonOne && !hideBackground) activeContentColor else contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (isSpeedNonOne) activeBorderColor else borderColor,
        modifier = Modifier
          .height(buttonSize)
          .animateContentSize()
          .clip(itemShape)
          .combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = ripple(bounded = true),
            onClick = {
              clickEvent()
              cycleSpeed()
            },
            onLongClick = {
              clickEvent()
              onOpenSheet(Sheets.PlaybackSpeed)
            },
          ),
      ) {
        Box(contentAlignment = Alignment.Center) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          modifier = Modifier.padding(
            horizontal = MaterialTheme.spacing.smaller,
            vertical = MaterialTheme.spacing.smaller,
          ),
        ) {
          Icon(
            imageVector = Icons.Default.Speed,
            contentDescription = stringResource(R.string.playback_speed),
            tint = if (isSpeedNonOne && !hideBackground) activeContentColor else contentColor,
            modifier = Modifier.size(24.dp),
          )
          AnimatedVisibility(
            visible = showText,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally()
          ) {
            Text(
              text = String.format("%.2fx", playbackSpeed),
              maxLines = 1,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(start = 4.dp),
            )
          }
        }
        if (hideBackground && isSpeedNonOne) {
          Box(
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 3.dp)
              .size(width = 12.dp, height = 2.dp)
              .clip(androidx.compose.foundation.shape.CircleShape)
              .background(contentColor),
          )
        }
        }
      }
    }

    PlayerButton.DECODER -> {
      Surface(
        shape = itemShape,
        color = surfaceColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = borderColor,
        modifier = Modifier
          .height(buttonSize)
          .clip(itemShape)
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = ripple(bounded = true),
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.Decoders)
            },
          ),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier
              .padding(
                horizontal = MaterialTheme.spacing.small,
                vertical = MaterialTheme.spacing.smaller,
              ),
        ) {
          if (isMoreSheet) {
            Icon(
              imageVector = Icons.Outlined.Memory,
              contentDescription = null,
              modifier = Modifier.size(24.dp).padding(end = 6.dp)
            )
          }
          Text(
            text = decoder.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }

    PlayerButton.SCREEN_ROTATION -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.cycleScreenRotations() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.ScreenRotation,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.screen_rotation),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = Icons.Default.ScreenRotation,
            onClick = viewModel::cycleScreenRotations,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.PICTURE_IN_PICTURE -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { activity.enterPipModeHidingOverlay() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.PictureInPictureAlt,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.pip),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            Icons.Default.PictureInPictureAlt,
            onClick = { activity.enterPipModeHidingOverlay() },
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.ASPECT_RATIO -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable {
                  when (aspect) {
                    VideoAspect.Fit -> viewModel.changeVideoAspect(VideoAspect.Stretch)
                    VideoAspect.Stretch -> viewModel.changeVideoAspect(VideoAspect.Crop)
                    VideoAspect.Crop -> viewModel.changeVideoAspect(VideoAspect.Fit)
                  }
              }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = when (aspect) {
                    VideoAspect.Fit -> Icons.Default.AspectRatio
                    VideoAspect.Stretch -> Icons.Default.ZoomOutMap
                    VideoAspect.Crop -> Icons.Default.FitScreen
                },
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = aspect.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon =
              when (aspect) {
                VideoAspect.Fit -> Icons.Default.AspectRatio
                VideoAspect.Stretch -> Icons.Default.ZoomOutMap
                VideoAspect.Crop -> Icons.Default.FitScreen
              },
            onClick = {
              when (aspect) {
                VideoAspect.Fit -> viewModel.changeVideoAspect(VideoAspect.Stretch)
                VideoAspect.Stretch -> viewModel.changeVideoAspect(VideoAspect.Crop)
                VideoAspect.Crop -> viewModel.changeVideoAspect(VideoAspect.Fit)
              }
            },
            onLongClick = { onOpenSheet(Sheets.AspectRatios) },
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.MORE_OPTIONS -> {
      if (isMoreSheet) {
          // Hide more options inside more options sheet
      } else {
          SmbReadRate()
          xyz.mpv.rex.kang.player.PlayerQuickMemoryButton(
            buttonSize = buttonSize,
            onSeekToExact = { seconds -> viewModel.seekToExact(seconds) },
          )
          xyz.mpv.rex.kang.player.PlayerAbLoopButton(buttonSize = buttonSize)
          SmbFavoriteButton(buttonSize = buttonSize)
          ControlsButton(
            Icons.Default.MoreVert,
            onClick = { onOpenSheet(Sheets.More) },
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.REPEAT_MODE -> {
      val repeatMode by viewModel.repeatMode.collectAsState()
      val icon = when (repeatMode) {
        xyz.mpv.rex.ui.player.RepeatMode.OFF -> Icons.Default.Repeat
        xyz.mpv.rex.ui.player.RepeatMode.ONE -> Icons.Default.RepeatOne
        xyz.mpv.rex.ui.player.RepeatMode.ALL -> Icons.Default.RepeatOn
      }
      val isActive = repeatMode != xyz.mpv.rex.ui.player.RepeatMode.OFF
      
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isActive) activeSurfaceColor else surfaceColor,
            contentColor = if (isActive) activeContentColor else contentColor,
            border = if (isActive) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.cycleRepeatMode() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = when (repeatMode) {
                    xyz.mpv.rex.ui.player.RepeatMode.OFF -> stringResource(R.string.repeat_off)
                    xyz.mpv.rex.ui.player.RepeatMode.ONE -> stringResource(R.string.repeat_one)
                    xyz.mpv.rex.ui.player.RepeatMode.ALL -> stringResource(R.string.repeat_all)
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = icon,
            onClick = viewModel::cycleRepeatMode,
            isActive = isActive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.SHUFFLE -> {
      // Only show shuffle button if there's a playlist (more than one video)
      if (viewModel.hasPlaylistSupport()) {
        val shuffleEnabled by viewModel.shuffleEnabled.collectAsState()
        
        if (isMoreSheet) {
            Surface(
              shape = itemShape,
              color = if (shuffleEnabled) activeSurfaceColor else surfaceColor,
              contentColor = if (shuffleEnabled) activeContentColor else contentColor,
              border = if (shuffleEnabled) activeBorderColor else borderColor,
              modifier = Modifier
                .height(buttonSize)
                .clip(itemShape)
                .clickable { viewModel.toggleShuffle() }
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
                modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
              ) {
                Icon(
                  imageVector = if (shuffleEnabled) Icons.Default.ShuffleOn else Icons.Default.Shuffle,
                  contentDescription = null,
                  modifier = Modifier.size(24.dp)
                )
                Text(
                  text = if (shuffleEnabled) stringResource(R.string.shuffle_on) else stringResource(R.string.shuffle_off),
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                )
              }
            }
        } else {
            ControlsButton(
              icon = if (shuffleEnabled) Icons.Default.ShuffleOn else Icons.Default.Shuffle,
              onClick = viewModel::toggleShuffle,
              isActive = shuffleEnabled,
              modifier = Modifier.size(buttonSize),
            )
        }
      }
    }

    PlayerButton.VIDEO_QUALITY -> {
      val availableQualities by viewModel.availableVideoQualities.collectAsState()
      val currentQuality by viewModel.currentVideoQuality.collectAsState()

      if (availableQualities.size > 1) {
        val label = currentQuality?.shortLabel ?: stringResource(R.string.video_quality_auto)
        Surface(
          shape = itemShape,
          color = surfaceColor,
          contentColor = contentColor,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
          border = borderColor,
          modifier = Modifier
            .height(buttonSize)
            .clip(itemShape)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = ripple(bounded = true),
              onClick = {
                clickEvent()
                onOpenSheet(Sheets.VideoQuality)
              },
            ),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
            modifier = Modifier.padding(
              horizontal = MaterialTheme.spacing.small,
              vertical = MaterialTheme.spacing.smaller,
            ),
          ) {
            Icon(
              imageVector = Icons.Outlined.HighQuality,
              contentDescription = stringResource(R.string.video_quality),
              modifier = Modifier.size(20.dp),
            )
            Text(
              text = label,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
            )
          }
        }
      }
    }

    else -> { /* Do nothing */
    }
  }
}

@Composable
fun Surface(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp),
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    contentColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    tonalElevation: androidx.compose.ui.unit.Dp = 0.dp,
    shadowElevation: androidx.compose.ui.unit.Dp = 0.dp,
    border: androidx.compose.foundation.BorderStroke? = null,
    content: @Composable () -> Unit
) {
    val appearancePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AppearancePreferences>()
    val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
    val hideBackground by appearancePreferences.hidePlayerButtonsBackground.collectAsState()
    val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
    val inDock = xyz.mpv.rex.ui.player.controls.components.LocalInControlsDock.current

    val activeSurfaceColor = when {
        hideBackground -> androidx.compose.ui.graphics.Color.Transparent
        enableGlass -> androidx.compose.ui.graphics.Color.White.copy(alpha = 0.20f)
        matchTheme -> androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
        else -> androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.90f)
    }

    val isActive = color == activeSurfaceColor || (
        color != androidx.compose.ui.graphics.Color.Transparent &&
        color != androidx.compose.ui.graphics.Color.Unspecified &&
        color != androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f) &&
        color != androidx.compose.material3.MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    )
    
    val finalColor = when {
        inDock && !isActive -> androidx.compose.ui.graphics.Color.Transparent
        enableGlass && !isActive && color != androidx.compose.ui.graphics.Color.Transparent -> androidx.compose.ui.graphics.Color.Transparent
        else -> color
    }

    val finalBorder = when {
        inDock && !isActive -> null
        enableGlass && !isActive && color != androidx.compose.ui.graphics.Color.Transparent -> null
        else -> border
    }

    val effectiveShape = when {
        inDock -> RoundedCornerShape(14.dp)
        shape == CircleShape -> RoundedCornerShape(12.dp)
        else -> shape
    }

    val glassModifier = if (enableGlass && !inDock && color != androidx.compose.ui.graphics.Color.Transparent) {
        Modifier.glassSurface(
            shape = effectiveShape as? RoundedCornerShape ?: RoundedCornerShape(12.dp),
            backgroundColor = if (isActive) androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.05f),
            borderColor = if (isActive) androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.15f),
            borderWidth = 1.dp,
            outerShadowColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.00f),
            outerShadowBlur = 0.dp,
            outerShadowOffsetX = 0.dp,
            outerShadowOffsetY = 0.dp,
            innerHighlightColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f),
            innerHighlightBlur = 5.dp,
            innerHighlightOffsetX = (-2).dp,
            innerHighlightOffsetY = (-2).dp,
            innerShadowColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f),
            innerShadowBlur = 5.dp,
            innerShadowOffsetX = 2.dp,
            innerShadowOffsetY = 2.dp
        )
    } else {
        Modifier
    }

    M3Surface(
        modifier = modifier.then(glassModifier),
        shape = effectiveShape,
        color = finalColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = finalBorder,
        content = content
    )
}

