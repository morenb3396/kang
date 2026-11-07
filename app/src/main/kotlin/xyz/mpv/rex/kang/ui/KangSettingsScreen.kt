package xyz.mpv.rex.kang.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.database.dao.NetworkConnectionDao
import xyz.mpv.rex.kang.server.ServerConfigCodec
import xyz.mpv.rex.repository.NetworkRepository

@Composable
fun KangSettingsScreen() {
  val privacy = koinInject<PrivacyPreferences>()
  val database = koinInject<MpvExDatabase>()
  val connectionDao = koinInject<NetworkConnectionDao>()
  val networkRepository = koinInject<NetworkRepository>()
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
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 28.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Text("设置", style = MaterialTheme.typography.displaySmall)
    Text("隐私、外观与应用信息", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsCard(Icons.Default.Lock, "隐私保护") {
      SettingSwitch("隐藏最近任务预览", "启用后系统截图与最近任务预览会被屏蔽", enabled) { privacy.enabled.set(it) }
      SettingSwitch("生物识别锁", "每次重新进入 kang 时验证设备身份", biometric) { privacy.biometricLock.set(it) }
      SettingSwitch("保留观看历史", "关闭后不展示历史，并可立即清空现有记录", keepHistory) { privacy.keepHistory.set(it) }
      Button(onClick = { scope.launch { database.recentlyPlayedDao().clearAll() } }) {
        Icon(Icons.Default.DeleteSweep, contentDescription = null)
        Text("清空观看历史", modifier = Modifier.padding(start = 8.dp))
      }
    }
    SettingsCard(Icons.Default.Palette, "莫奈主题") {
      Text("Android 12 及以上跟随系统壁纸动态取色；旧系统使用 Kang 紫色。浅色、深色和跟随系统可在外观设置中切换。")
    }
    SettingsCard(Icons.Default.Lock, "服务器配置") {
      Text("导出文件不包含任何密码；导入后需要为每个服务器重新填写密码。")
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
}

@Composable
private fun SettingsCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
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
private fun SettingSwitch(title: String, summary: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = onChecked)
  }
}
