package xyz.mpv.rex.kang.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.database.repository.VideoMetadataCacheRepository
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.kang.catalog.MemoryThumbnailLoader
import xyz.mpv.rex.preferences.AdvancedPreferences
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.preferences.MediaLayoutMode
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.presentation.crash.CrashActivity
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack

@Serializable
internal object KangMediaSettingsRoute : Screen {
  @Composable
  override fun Content() {
    val browser = koinInject<BrowserPreferences>()
    val appearance = koinInject<AppearancePreferences>()
    val layout by browser.mediaLayoutMode.collectAsState()
    ExtendedSettings("媒体库") {
      Text("历史列表布局", style = MaterialTheme.typography.titleMedium)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MediaLayoutMode.entries.forEach { mode ->
          FilterChip(
            selected = layout == mode,
            onClick = { browser.mediaLayoutMode.set(mode) },
            label = { Text(if (mode == MediaLayoutMode.GRID) "网格" else "列表") },
          )
        }
      }
      Toggle("网络缩略图", "载入 SMB 视频封面及图片缩略图", appearance.showNetworkThumbnails)
      Toggle("视频缩略图", "在历史与视频列表中显示预览", browser.showVideoThumbnails)
      Toggle("显示文件扩展名", "在视频标题后显示 .mp4 等扩展名", browser.showFileExtension)
      Toggle("显示文件大小", "在媒体列表显示文件大小", browser.showSizeChip)
      Toggle("显示观看进度", "在历史缩略图上显示观看进度", browser.showProgressBar)
      Toggle("显示隐藏文件", "在 SMB 文件夹中显示隐藏项目", browser.networkShowHiddenFiles)
      Toggle("展开文件名", "给长文件名更多显示空间", appearance.unlimitedNameLines)
    }
  }
}

@Serializable
internal object KangDiagnosticsSettingsRoute : Screen {
  @Composable
  override fun Content() {
    val preferences = koinInject<AdvancedPreferences>()
    val thumbnails = koinInject<ThumbnailRepository>()
    val images = koinInject<MemoryThumbnailLoader>()
    val metadata = koinInject<VideoMetadataCacheRepository>()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
      if (uri != null) scope.launch {
        val saved = withContext(Dispatchers.IO) {
          runCatching {
            val log = CrashActivity.concatLogs(CrashActivity.collectDeviceInfo(), null, CrashActivity.collectLogcat())
            requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(log) }
          }.isSuccess
        }
        Toast.makeText(context, if (saved) "日志已保存" else "日志导出失败", Toast.LENGTH_SHORT).show()
      }
    }
    ExtendedSettings("缓存与诊断") {
      Toggle("详细播放日志", "下次打开播放器后记录更多诊断信息", preferences.verboseLogging)
      Button(onClick = { export.launch("kang-diagnostics.txt") }) { Text("导出诊断日志") }
      Button(onClick = {
        scope.launch {
          withContext(Dispatchers.IO) {
            thumbnails.clearThumbnailCache()
            images.clear()
          }
          Toast.makeText(context, "缩略图缓存已清空", Toast.LENGTH_SHORT).show()
        }
      }) { Text("清空缩略图缓存") }
      Button(onClick = {
        scope.launch {
          withContext(Dispatchers.IO) { metadata.clearAll() }
          Toast.makeText(context, "媒体信息缓存已清空", Toast.LENGTH_SHORT).show()
        }
      }) { Text("清空媒体信息缓存") }
    }
  }
}

@Composable
private fun Toggle(title: String, description: String, setting: Preference<Boolean>) {
  val checked by setting.collectAsState()
  SettingSwitch(title, description, checked, setting::set)
}

@Composable
private fun ExtendedSettings(title: String, content: @Composable ColumnScope.() -> Unit) {
  val backstack = LocalBackStack.current
  Column(
    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = { backstack.navigateBack() }) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
      }
      Text(title, style = MaterialTheme.typography.headlineSmall)
    }
    content()
  }
}
