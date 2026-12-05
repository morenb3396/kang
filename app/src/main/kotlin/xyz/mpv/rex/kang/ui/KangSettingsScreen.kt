package xyz.mpv.rex.kang.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.safeDrawingPadding
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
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
import xyz.mpv.rex.kang.sync.KangSmbSyncSettingsContent
import xyz.mpv.rex.kang.update.KangUpdateSettingsContent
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
      .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp)
      .padding(bottom = LocalNavigationBarHeight.current + 16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      if (onBack != null) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
      }
      Text("设置", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .kangGlass(CircleShape)
        .clickable(role = Role.Button) { backstack.add(KangSettingsSearchRoute) }
        .padding(horizontal = 16.dp, vertical = 13.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
      Text("搜索设置", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsCard(Icons.Default.Settings, "应用与播放") {
      Column {
        kangSettingsSections.forEachIndexed { index, section ->
          ListItem(
            headlineContent = { Text(section.title, fontWeight = FontWeight.Medium) },
            supportingContent = { Text(section.summary) },
            trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clip(RoundedCornerShape(14.dp))
              .clickable(role = Role.Button) { backstack.add(section.route) },
          )
          if (index < kangSettingsSections.lastIndex) {
            HorizontalDivider(
              modifier = Modifier.padding(horizontal = 12.dp),
              color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
            )
          }
        }
      }
    }
    SettingsCard(Icons.Default.Lock, "隐私保护") {
      SettingSwitch("隐藏最近任务预览", "启用后系统截图与最近任务预览会被屏蔽", enabled) { privacy.enabled.set(it) }
      SettingSwitch("生物识别锁", "每次重新进入 kang 时验证设备身份", biometric) { wantEnable ->
        if (wantEnable) {
          val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
          val canAuth = BiometricManager.from(context).canAuthenticate(authenticators)
          if (canAuth == BiometricManager.BIOMETRIC_SUCCESS || canAuth == BiometricManager.BIOMETRIC_STATUS_UNKNOWN) {
            privacy.biometricLock.set(true)
          } else {
            Toast.makeText(context, "当前设备未设置锁屏密码或生物识别，无法开启", Toast.LENGTH_SHORT).show()
          }
        } else {
          privacy.biometricLock.set(false)
        }
      }
      SettingSwitch("保留观看历史", "关闭后隐藏观看历史和起飞记录，并取消正在进行的记录", keepHistory) {
        privacy.keepHistory.set(it)
        if (!it) recording.cancel()
      }
      FilledTonalButton(
        onClick = { confirmClear = true },
        shape = CircleShape,
        colors = ButtonDefaults.filledTonalButtonColors(
          containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f),
          contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("清空观看历史", modifier = Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
      }
    }
    SettingsCard(Icons.Outlined.VideoLibrary, "shorts 目录") {
      KangShortsDirectorySettings(networkRepository)
    }
    SettingsCard(Icons.Default.Sync, "跨设备配置同步") {
      KangSmbSyncSettingsContent(networkRepository)
    }
    SettingsCard(Icons.Default.Storage, "服务器配置") {
      Text(
        "导出文件不包含任何密码；导入后需要为每个服务器重新填写密码。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(
          onClick = { exportLauncher.launch("kang-servers.json") },
          shape = CircleShape,
          modifier = Modifier.weight(1f),
        ) { Text("导出 JSON", fontWeight = FontWeight.SemiBold) }
        FilledTonalButton(
          onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
          shape = CircleShape,
          modifier = Modifier.weight(1f),
        ) { Text("导入 JSON", fontWeight = FontWeight.SemiBold) }
      }
    }
    SettingsCard(Icons.Default.SystemUpdate, "检查更新") {
      KangUpdateSettingsContent()
    }
    SettingsCard(Icons.Default.Info, "关于 kang") {
      Text(
        "基于 REX Player 修改，使用 Apache License 2.0。Kang 不会把 SMB 密码或缩略图写入普通文件。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FilledTonalButton(
        onClick = {
          context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mpvRex/REX-Player")))
        },
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth(),
      ) { Text("查看上游项目与许可证", fontWeight = FontWeight.SemiBold) }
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
    modifier = Modifier.kangGlass(RoundedCornerShape(26.dp)),
    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    shape = RoundedCornerShape(26.dp),
  ) {
    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
