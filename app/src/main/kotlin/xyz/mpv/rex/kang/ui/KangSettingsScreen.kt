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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VisibilityOff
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
import xyz.mpv.rex.kang.catalog.KangHiddenMediaStore
import xyz.mpv.rex.kang.catalog.kangFilterVideoCovers
import xyz.mpv.rex.kang.catalog.kangHiddenFolders
import xyz.mpv.rex.kang.catalog.kangHiddenMedia
import xyz.mpv.rex.kang.recording.FlightRecording
import xyz.mpv.rex.kang.sync.KangSmbSyncSettingsContent
import xyz.mpv.rex.kang.update.KangUpdateSettingsContent
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.database.dao.NetworkConnectionDao
import xyz.mpv.rex.kang.server.ServerConfigCodec
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.KangLiquidButton
import xyz.mpv.rex.ui.theme.KangLiquidDialog
import xyz.mpv.rex.ui.theme.KangLiquidToggle
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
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
  val preferenceStore = koinInject<PreferenceStore>()
  val recording = koinInject<FlightRecording>()
  var confirmClear by remember { mutableStateOf(false) }
  var clearFailed by remember { mutableStateOf(false) }
  var showHiddenManager by remember { mutableStateOf(false) }
  val connectionDao = koinInject<NetworkConnectionDao>()
  val networkRepository = koinInject<NetworkRepository>()
  val servers by remember(networkRepository) { networkRepository.getAllConnections() }.collectAsState(initial = emptyList())
  val serverNames = remember(servers) { servers.associate { it.id to it.name } }
  val filterVideoCovers by remember(preferenceStore) { preferenceStore.kangFilterVideoCovers() }.collectAsState()
  val hiddenMedia by remember(preferenceStore) { preferenceStore.kangHiddenMedia() }.collectAsState()
  val hiddenFolders by remember(preferenceStore) { preferenceStore.kangHiddenFolders() }.collectAsState()
  val backstack = LocalBackStack.current
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val enabled by privacy.enabled.collectAsState()
  val biometric by privacy.biometricLock.collectAsState()
  val keepHistory by privacy.keepHistory.collectAsState()
  val volumeDownBossKey by privacy.volumeDownBossKey.collectAsState()
  val notificationPermissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      Toast.makeText(context, "通知权限已开启，飞行中将显示流体云/实时胶囊", Toast.LENGTH_SHORT).show()
    } else {
      xyz.mpv.rex.kang.recording.FlightLiveUpdateController.openLiveUpdateSettings(context)
    }
  }
  val liveUpdatesReady = remember(context) {
    xyz.mpv.rex.kang.recording.FlightLiveUpdateController.canPostLiveUpdates(context)
  }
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
        .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome)
        .kangJellyClickable(targetScale = 0.98f) { backstack.add(KangSettingsSearchRoute) }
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
    SettingsCard(Icons.Default.FlightTakeoff, "流体云 / 原子岛") {
      ListItem(
        headlineContent = { Text("流体云 / 原子岛实时状态", fontWeight = FontWeight.Medium) },
        supportingContent = {
          Text(
            if (liveUpdatesReady) {
              "已就绪：飞行中自动显示极简实时计时（ColorOS 16 / Android 16），点击卡片直接返回观看"
            } else {
              "点击开启通知与实时更新权限，飞行中在流体云 / 原子岛显示，点卡片即可返回观看"
            },
          )
        },
        trailingContent = {
          Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
          .clip(RoundedCornerShape(14.dp))
          .clickable(role = Role.Button) {
            if (!xyz.mpv.rex.kang.recording.FlightLiveUpdateController.hasNotificationPermission(context) &&
              android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
            ) {
              notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } else {
              xyz.mpv.rex.kang.recording.FlightLiveUpdateController.openLiveUpdateSettings(context)
            }
          },
      )
    }
    SettingsCard(Icons.Default.Lock, "隐私保护") {
      SettingSwitch("音量上下同按老板键", "任意界面同时按下音量加和音量减（或按住其一再点另一键），0ms 静音+暂停+黑屏并直接退回桌面", volumeDownBossKey) {
        privacy.volumeDownBossKey.set(it)
      }
      SettingSwitch("退到后台自动黑屏", "划到后台或最近任务时立即切换为纯黑「隐私保护」屏，不影响正常截屏", enabled) { privacy.enabled.set(it) }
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
      KangLiquidButton(
        onClick = { confirmClear = true },
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
        Text("清空观看历史", fontWeight = FontWeight.SemiBold, color = Color.White)
      }
    }
    SettingsCard(Icons.Outlined.VideoLibrary, "shorts 目录") {
      KangShortsDirectorySettings(networkRepository)
    }
    SettingsCard(Icons.Default.FilterAlt, "内容过滤与屏蔽") {
      SettingSwitch(
        title = "过滤视频附带封面图",
        summary = "默认开启；自动跳过随心划与 shorts 中同目录或同上级目录的配套视频封面图",
        checked = filterVideoCovers,
      ) { preferenceStore.kangFilterVideoCovers().set(it) }
      HorizontalDivider(
        modifier = Modifier.padding(horizontal = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
      )
      ListItem(
        headlineContent = { Text("不再出现的内容", fontWeight = FontWeight.Medium) },
        supportingContent = {
          Text(
            if (hiddenMedia.isEmpty() && hiddenFolders.isEmpty()) {
              "在随心划、shorts 或看图器长按爱心可屏蔽图片、视频或整个文件夹"
            } else {
              "已屏蔽 ${hiddenMedia.size} 个文件 · ${hiddenFolders.size} 个文件夹（点击管理或移除）"
            },
          )
        },
        leadingContent = {
          Icon(
            Icons.Default.VisibilityOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
        },
        trailingContent = {
          Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
          .clip(RoundedCornerShape(14.dp))
          .clickable(role = Role.Button) { showHiddenManager = true },
      )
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
        KangLiquidButton(
          onClick = { exportLauncher.launch("kang-servers.json") },
          modifier = Modifier.weight(1f),
        ) { Text("导出 JSON", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface) }
        KangLiquidButton(
          onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
          modifier = Modifier.weight(1f),
        ) { Text("导入 JSON", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface) }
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
      KangLiquidButton(
        onClick = {
          context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mpvRex/REX-Player")))
        },
        modifier = Modifier.fillMaxWidth(),
      ) { Text("查看上游项目与许可证", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface) }
    }
  }
  if (showHiddenManager) {
    HiddenMediaManagerDialog(
      hiddenMedia = hiddenMedia.sorted(),
      hiddenFolders = hiddenFolders.sorted(),
      serverNames = serverNames,
      onRemoveMedia = { uri -> KangHiddenMediaStore.unhideMedia(preferenceStore, uri) },
      onRemoveFolder = { key -> KangHiddenMediaStore.unhideFolder(preferenceStore, key) },
      onClearAll = { KangHiddenMediaStore.clearAll(preferenceStore) },
      onDismiss = { showHiddenManager = false },
    )
  }
  if (confirmClear) {
    KangLiquidDialog(
      onDismissRequest = { confirmClear = false },
      title = "清空观看历史？",
      confirmLabel = "清空",
      confirmDestructive = true,
      onConfirm = {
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
      },
      dismissLabel = "取消",
      onDismissAction = { confirmClear = false },
    ) {
      Text(
        "观看历史和起飞记录将被清空，正在进行的记录也会取消。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
  if (clearFailed) {
    KangLiquidDialog(
      onDismissRequest = { clearFailed = false },
      title = "操作失败",
      confirmLabel = "确定",
      onConfirm = { clearFailed = false },
      dismissLabel = null,
      onDismissAction = null,
    ) {
      Text(
        "清空失败，请重试。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SettingsCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .kangGlass(RoundedCornerShape(26.dp), tier = KangGlassTier.Card),
  ) {
    androidx.compose.runtime.CompositionLocalProvider(
      androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface,
    ) {
      Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
          Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }
        content()
      }
    }
  }
}

@Composable
internal fun SettingSwitch(title: String, summary: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .clickable(role = Role.Switch) { onChecked(!checked) }
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    KangLiquidToggle(checked = checked, onCheckedChange = onChecked)
  }
}

@Composable
private fun HiddenMediaManagerDialog(
  hiddenMedia: List<String>,
  hiddenFolders: List<String>,
  serverNames: Map<Long, String>,
  onRemoveMedia: (String) -> Unit,
  onRemoveFolder: (String) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit,
) {
  val total = hiddenMedia.size + hiddenFolders.size
  KangLiquidDialog(
    onDismissRequest = onDismiss,
    title = "不再出现的内容 ($total)",
    confirmLabel = "完成",
    onConfirm = onDismiss,
    dismissLabel = if (total > 0) "全部移除" else null,
    onDismissAction = if (total > 0) onClearAll else null,
  ) {
    if (total == 0) {
      Text(
        "当前没有已屏蔽的文件或文件夹。\n在随心划、shorts 或看图器中长按爱心即可将不感兴趣的内容加入屏蔽列表。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    } else {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 360.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (hiddenFolders.isNotEmpty()) {
          Text(
            "已屏蔽的文件夹 (${hiddenFolders.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
          )
          hiddenFolders.forEach { folderKey ->
            val parsed = KangHiddenMediaStore.parseFolderKey(folderKey)
            val serverLabel = parsed?.first?.let { serverNames[it] } ?: "SMB"
            val folderPath = parsed?.second?.ifBlank { "/" } ?: folderKey
            val title = folderPath.substringAfterLast('/').ifBlank { folderPath }
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.FolderOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  title,
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                  "$serverLabel · /$folderPath",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
              }
              IconButton(
                onClick = { onRemoveFolder(folderKey) },
                modifier = Modifier.size(34.dp),
              ) {
                Icon(Icons.Default.Close, contentDescription = "移除屏蔽文件夹", modifier = Modifier.size(18.dp))
              }
            }
          }
        }

        if (hiddenMedia.isNotEmpty()) {
          if (hiddenFolders.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
          }
          Text(
            "已屏蔽的文件 (${hiddenMedia.size})",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
          )
          hiddenMedia.forEach { uri ->
            val title = KangHiddenMediaStore.displayMediaTitle(uri)
            val parent = KangHiddenMediaStore.displayMediaParent(uri)
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                Icons.Default.VisibilityOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  title,
                  style = MaterialTheme.typography.bodyMedium,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                if (parent.isNotBlank()) {
                  Text(
                    "/$parent",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                  )
                }
              }
              IconButton(
                onClick = { onRemoveMedia(uri) },
                modifier = Modifier.size(34.dp),
              ) {
                Icon(Icons.Default.Close, contentDescription = "移除屏蔽文件", modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }
    }
  }
}
