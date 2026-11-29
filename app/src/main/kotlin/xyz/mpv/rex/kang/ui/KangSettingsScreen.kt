package xyz.mpv.rex.kang.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.FlowRow
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import xyz.mpv.rex.kang.recording.FlightRecording
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.database.dao.NetworkConnectionDao
import xyz.mpv.rex.kang.server.ServerConfigCodec
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.ui.theme.kangGlass
import kotlinx.serialization.Serializable

@Serializable
object KangSettingsRoute : Screen {
  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    KangSettingsScreen(onBack = { backStack.navigateBack() })
  }
}

@Composable
fun KangSettingsScreen(onBack: (() -> Unit)? = null) {
  val privacy = koinInject<PrivacyPreferences>()
  val recording = koinInject<FlightRecording>()
  var confirmClear by remember { mutableStateOf(false) }
  var clearFailed by remember { mutableStateOf(false) }
  val connectionDao = koinInject<NetworkConnectionDao>()
  val networkRepository = koinInject<NetworkRepository>()
  val backstack = LocalBackStack.current
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val enabled by privacy.enabled.collectAsState()
  val biometric by privacy.biometricLock.collectAsState()
  val keepHistory by privacy.keepHistory.collectAsState()
  val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri != null) scope.launch {
      val json = ServerConfigCodec.encode(connectionDao.getAllConnectionsList())
      context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
    }
  }
  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) scope.launch {
      val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@launch
      ServerConfigCodec.decode(json).forEach { networkRepository.addConnection(it) }
    }
  }

  Column(
    modifier = Modifier.fillMaxSize().safeDrawingPadding()
      .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 28.dp)
      .padding(bottom = LocalNavigationBarHeight.current),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (onBack != null) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
      }
      Text("设置", style = MaterialTheme.typography.displaySmall)
    }
    OutlinedButton(onClick = { backstack.add(KangSettingsSearchRoute) }, modifier = Modifier.fillMaxWidth()) {
      Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
      Text("搜索设置")
    }
    SettingsCard(Icons.Default.Settings, "应用与播放") {
      Column {
        kangSettingsSections.forEach { section ->
          ListItem(
            headlineContent = { Text(section.title) },
            supportingContent = { Text(section.summary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clip(MaterialTheme.shapes.medium)
              .clickable(role = Role.Button) { backstack.add(section.route) },
          )
        }
      }
    }
    SettingsCard(Icons.Default.Lock, "隐私保护") {
      SettingSwitch("隐藏最近任务预览", "启用后系统截图与最近任务预览会被屏蔽", enabled) { privacy.enabled.set(it) }
      SettingSwitch("生物识别锁", "每次重新进入 kang 时验证设备身份", biometric) { privacy.biometricLock.set(it) }
      SettingSwitch("保留观看历史", "关闭后隐藏观看历史和起飞记录，并取消正在进行的记录", keepHistory) {
        privacy.keepHistory.set(it)
        if (!it) recording.cancel()
      }
      Button(onClick = { confirmClear = true }) {
        Icon(Icons.Default.DeleteSweep, contentDescription = null)
        Text("清空观看历史", modifier = Modifier.padding(start = 8.dp))
      }
    }
    SettingsCard(Icons.Outlined.VideoLibrary, "shorts 目录") {
      KangShortsDirectorySettings(networkRepository)
    }
    SettingsCard(Icons.Default.Lock, "服务器配置") {
      Text("导出文件不包含任何密码；导入后需要为每个服务器重新填写密码。")
      FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { exportLauncher.launch("kang-servers.json") }) { Text("导出 JSON") }
        Button(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }) { Text("导入 JSON") }
      }
    }
    SettingsCard(Icons.Default.Info, "关于 kang") {
      Text("基于 REX Player 修改，使用 Apache License 2.0。Kang 不会把 SMB 密码或缩略图写入普通文件。")
      Button(onClick = {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mpvRex/REX-Player")))
      }) { Text("查看上游项目与许可证") }
    }
  }
  if (confirmClear) {
    AlertDialog(
      onDismissRequest = { confirmClear = false },
      title = { Text("清空观看历史？") },
      text = { Text("观看历史和起飞记录将被清空，正在进行的记录也会取消。") },
      confirmButton = {
        TextButton(onClick = {
          confirmClear = false
          scope.launch {
            try {
              recording.clearHistory()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
              throw cancelled
            } catch (_: Exception) {
              clearFailed = true
            }
          }
        }) { Text("清空") }
      },
      dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
    )
  }
  if (clearFailed) {
    AlertDialog(
      onDismissRequest = { clearFailed = false },
      text = { Text("清空失败，请重试。") },
      confirmButton = { TextButton(onClick = { clearFailed = false }) { Text("确定") } },
    )
  }
}

@Composable
private fun SettingsCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
  Card(
    modifier = Modifier.kangGlass(MaterialTheme.shapes.extraLarge),
    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    shape = MaterialTheme.shapes.extraLarge,
  ) {
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge)
      }
      content()
    }
  }
}

@Composable
internal fun SettingSwitch(title: String, summary: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = onChecked)
  }
}
