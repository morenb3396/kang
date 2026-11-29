package xyz.mpv.rex.kang.recording

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Flight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.database.entities.RecentlyPlayedEntity
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.ui.browser.recentlyplayed.toVideo
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.media.MediaUtils
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FlightHomeActions(onOpenRecords: () -> Unit) {
  val recording = koinInject<FlightRecording>()
  val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
  val clock by recording.clock.collectAsState()
  val ready = keepHistory && clock == null
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    FlightGlass(emphasized = true) {
      Row(
        Modifier.fillMaxWidth().heightIn(min = 104.dp)
          .clickable(enabled = ready, role = Role.Button, onClick = recording::start)
          .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Box(
          Modifier.size(52.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(Icons.Default.Flight, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(
          if (clock != null) "起飞计时中" else "开始起飞",
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (ready || clock != null) 1f else 0.5f),
        )
        if (ready) Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
      }
    }
    TextButton(onClick = onOpenRecords, enabled = keepHistory, modifier = Modifier.align(Alignment.End)) {
      Text("起飞记录")
    }
  }
}

@Composable
internal fun FlightClockOverlay(visible: Boolean = true) {
  val recording = koinInject<FlightRecording>()
  val clock by recording.clock.collectAsState()
  val state = clock ?: return
  if (!visible) return

  val dock by recording.dock.collectAsState()
  var now by remember(state.elapsedStart) { mutableStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(state.elapsedStart, state.pausedMs) {
    while (state.pausedMs == null) {
      now = SystemClock.elapsedRealtime()
      delay(150)
    }
  }
  val elapsed = state.pausedMs ?: (now - state.elapsedStart).coerceAtLeast(0)
  val remaining = state.confirmUntil?.let { ((it - now).coerceAtLeast(1) + 999) / 1000 }
  var expanded by remember(state.elapsedStart) { mutableStateOf(false) }
  var interactedAt by remember(state.elapsedStart) { mutableStateOf(0L) }
  var drag by remember(state.elapsedStart) { mutableStateOf<Offset?>(null) }
  val folded = !expanded && !state.saving && !state.saveFailed && state.confirmUntil == null && drag == null
  LaunchedEffect(expanded, interactedAt, state.confirmUntil, state.saving, state.saveFailed, drag != null) {
    if (expanded && state.confirmUntil == null && !state.saving && !state.saveFailed && drag == null) {
      delay(4_000)
      expanded = false
    }
  }
  val description = when {
    state.saving -> "正在保存"
    state.saveFailed -> "保存失败，点击重试"
    remaining != null -> "我已起飞，${remaining}秒内确认"
    folded -> "展开计时"
    else -> "计时 ${flightTime(elapsed)}，点击准备结束"
  }

  BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().clipToBounds()) {
    val density = LocalDensity.current
    val width = with(density) { maxWidth.toPx() }
    val height = with(density) { maxHeight.toPx() }
    val side = with(density) { 52.dp.toPx() }
    val edge = (width - side).coerceAtLeast(0f)
    val top = minOf(with(density) { 66.dp.toPx() }, height * 0.18f)
    val bottom = (height - side - minOf(with(density) { 96.dp.toPx() }, height * 0.26f)).coerceAtLeast(top)
    val travel = bottom - top
    val onEnd = dock.substringBefore(':') != "start"
    val fraction = dock.substringAfter(':').toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.65f
    val y = top + travel * fraction
    val center = (height - side) / 2f
    val reserved = with(density) { 38.dp.toPx() }
    fun avoidFavorite(proposedY: Float, end: Boolean): Float {
      if (!end || kotlin.math.abs(proposedY - center) >= reserved) return proposedY
      return (if (proposedY < center) center - reserved else center + reserved).coerceIn(top, bottom)
    }
    val parked = Offset(if (onEnd) edge else 0f, avoidFavorite(y, onEnd))
    val inset = with(density) { 28.dp.toPx() }
    val foldOffset by animateFloatAsState(
      targetValue = if (folded) { if (onEnd) inset else -inset } else 0f,
      label = "flightClockFold",
    )
    FlightGlass(
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.offset {
        val point = drag ?: parked + Offset(foldOffset, 0f)
        IntOffset(point.x.roundToInt(), point.y.roundToInt())
      }.size(52.dp)
        .pointerInput(parked, edge, top, bottom) {
          detectDragGestures(
            onDragStart = {
              expanded = true
              drag = parked
            },
            onDragCancel = { drag = null },
            onDragEnd = {
              val moved = drag ?: parked
              val end = moved.x >= edge / 2f
              val snapped = avoidFavorite(moved.y, end)
              recording.dock.set("${if (end) "end" else "start"}:${if (travel > 0f) (snapped - top) / travel else 0.65f}")
              drag = null
              interactedAt = SystemClock.elapsedRealtime()
            },
            onDrag = { change, amount ->
              change.consume()
              val moved = (drag ?: parked) + amount
              drag = Offset(moved.x.coerceIn(0f, edge), moved.y.coerceIn(top, bottom))
            },
          )
        }
        .clickable(enabled = !state.saving, role = Role.Button, onClickLabel = description) {
          if (folded) expanded = true else recording.tapClock()
          interactedAt = SystemClock.elapsedRealtime()
        }
        .semantics { contentDescription = description },
    ) {
      if (folded) {
        Icon(
          Icons.Default.Flight,
          null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = if (onEnd) Modifier.align(Alignment.CenterStart).padding(start = 4.dp).size(17.dp)
          else Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).size(17.dp),
        )
      } else Column(
        Modifier.align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(
          when {
            state.saveFailed -> Icons.Default.Refresh
            remaining != null -> Icons.Default.Check
            else -> Icons.Default.Flight
          },
          null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(19.dp),
        )
        Text(
          when {
            state.saving -> "保存"
            state.saveFailed -> "重试"
            remaining != null -> "确认 $remaining"
            else -> flightTime(elapsed)
          },
          color = MaterialTheme.colorScheme.onSurface,
          style = MaterialTheme.typography.labelSmall,
          maxLines = 1,
        )
      }
    }
  }
}

@Serializable
internal object FlightRecordsRoute : Screen {
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val dao = koinInject<MpvExDatabase>().flightRecordDao()
    val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
    val records by remember(dao, keepHistory) {
      if (keepHistory) dao.observeRecords() else flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    FlightRecordsScaffold("起飞记录") { padding ->
      if (!keepHistory || records.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
          Text(if (keepHistory) "还没有起飞记录" else "观看历史已关闭")
        }
      } else {
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
          items(records, key = { it.record.id }) { summary ->
            FlightGlass(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
              ListItem(
                headlineContent = { Text(flightDate(summary.record.finishedAt)) },
                supportingContent = { Text("总用时 ${flightTime(summary.record.elapsedMs)}") },
                leadingContent = { FlightVideoThumbnail(summary.coverUri) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { backStack.add(FlightRecordRoute(summary.record.id)) },
              )
            }
          }
        }
      }
    }
  }
}

@Serializable
internal data class FlightRecordRoute(val id: String) : Screen {
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val context = LocalContext.current
    val database = koinInject<MpvExDatabase>()
    val network = koinInject<NetworkRepository>()
    val privacy = koinInject<PrivacyPreferences>()
    val keepHistory by privacy.keepHistory.collectAsState()
    val scope = rememberCoroutineScope()
    val details by remember(id, database, keepHistory) {
      if (keepHistory) database.flightRecordDao().observeDetails(id) else flowOf(null)
    }.collectAsState(initial = null)
    var pendingVideo by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    FlightRecordsScaffold("记录详情") { padding ->
      val entry = details.takeIf { keepHistory }
      if (entry == null) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
          Text(if (keepHistory) "记录不可用" else "观看历史已关闭")
        }
      } else {
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
          item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
              FlightGlass(Modifier.fillMaxWidth(), emphasized = true) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text("总用时 ${flightTime(entry.record.elapsedMs)}", style = MaterialTheme.typography.headlineSmall)
                  Text("开始 ${flightDate(entry.record.startedAt)}")
                  Text("结束 ${flightDate(entry.record.finishedAt)}")
                }
              }
              Text(
                if (entry.videos.isEmpty()) "本次未播放视频" else "看过的视频",
                Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.titleMedium,
              )
            }
          }
          items(entry.videos.sortedBy { it.visitOrder }, key = { it.mediaUri }) { video ->
            FlightGlass(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
              ListItem(
                leadingContent = { FlightVideoThumbnail(video.mediaUri) },
                headlineContent = { Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                  Column {
                    Text("观看 ${flightTime(video.watchedMs)}")
                    val position = video.lastPositionMs
                    Text(
                      if (pendingVideo == video.mediaUri) "正在打开…"
                      else if (position == null) "从头播放"
                      else "续播 ${flightTime(position)}",
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(enabled = pendingVideo == null) {
                  pendingVideo = video.mediaUri
                  scope.launch {
                    try {
                      if (canLaunchRecordedVideo(context, network, video.mediaUri) && privacy.keepHistory.get()) {
                        MediaUtils.playFile(video.mediaUri, context, "flight_record", initialPositionMs = video.lastPositionMs ?: 0L)
                      } else {
                        message = "视频不可用，请检查文件或服务器连接。"
                      }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                      throw cancelled
                    } catch (_: Exception) {
                      message = "无法打开视频，请重试。"
                    } finally {
                      pendingVideo = null
                    }
                  }
                },
              )
            }
          }
          item {
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(8.dp)) {
              Text("删除记录", color = MaterialTheme.colorScheme.error)
            }
          }
        }
      }
    }
    if (confirmDelete && keepHistory) {
      AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("删除这条记录？") },
        confirmButton = {
          TextButton(onClick = {
            confirmDelete = false
            scope.launch {
              try {
                database.flightRecordDao().delete(id)
                backStack.navigateBack()
              } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
              } catch (_: Exception) {
                message = "删除失败，请重试。"
              }
            }
          }) { Text("删除") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
      )
    }
    message?.let { text ->
      AlertDialog(
        onDismissRequest = { message = null },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { message = null }) { Text("确定") } },
      )
    }
  }
}

@Composable
private fun FlightVideoThumbnail(mediaUri: String?) {
  val repository = koinInject<ThumbnailRepository>()
  val density = LocalDensity.current
  val width = with(density) { 104.dp.roundToPx() }
  val height = with(density) { 60.dp.roundToPx() }
  val bitmap by produceState<android.graphics.Bitmap?>(null, mediaUri, width, height) {
    value = null
    if (mediaUri != null) {
      val video = withContext(Dispatchers.IO) {
        RecentlyPlayedEntity(filePath = mediaUri, fileName = Uri.parse(mediaUri).lastPathSegment.orEmpty(), timestamp = 0).toVideo()
      }
      value = repository.getThumbnail(video, width, height)
    }
  }
  Box(
    Modifier.size(104.dp, 60.dp).clip(MaterialTheme.shapes.medium)
      .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    contentAlignment = Alignment.Center,
  ) {
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
      ?: Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlightRecordsScaffold(title: String, content: @Composable (PaddingValues) -> Unit) {
  val backStack = LocalBackStack.current
  Scaffold(topBar = {
    TopAppBar(
      title = { Text(title) },
      navigationIcon = {
        IconButton(onClick = { backStack.navigateBack() }) {
          Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
        }
      },
    )
  }, content = content)
}

private suspend fun canLaunchRecordedVideo(context: Context, network: NetworkRepository, mediaUri: String) =
  withContext(Dispatchers.IO) {
    try {
      val uri = Uri.parse(mediaUri)
      val reference = SmbMediaReference.fromUri(uri)
      when {
        reference != null -> {
          // PlayerActivity opens the recorded path directly with its own SMB stream.
          // Listing the parent can block on a stale session and is not needed to open a file.
          network.getConnectionById(reference.connectionId) != null
        }
        uri.scheme == "file" -> uri.path?.let { File(it).isFile } == true
        uri.scheme == "content" -> context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        else -> false
      }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
      throw cancelled
    } catch (_: Exception) {
      false
    }
  }

private fun flightDate(time: Long): String = DateFormat.getDateTimeInstance().format(Date(time))

private fun flightTime(ms: Long): String {
  val time = ms / 1000
  val seconds = (time % 60).toString().padStart(2, '0')
  val minutes = time / 60
  return if (minutes < 60) "$minutes:$seconds"
  else "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$seconds"
}
