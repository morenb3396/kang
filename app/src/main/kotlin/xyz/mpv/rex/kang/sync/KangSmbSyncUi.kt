package xyz.mpv.rex.kang.sync

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkFile
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.domain.network.smbInitialPath
import xyz.mpv.rex.kang.catalog.kangFilterVideoCovers
import xyz.mpv.rex.kang.catalog.kangHiddenFolders
import xyz.mpv.rex.kang.catalog.kangHiddenMedia
import xyz.mpv.rex.kang.catalog.normalizeRemotePath
import xyz.mpv.rex.kang.catalog.shortsFavorites
import xyz.mpv.rex.kang.player.KangVideoQuickMemoryStore
import xyz.mpv.rex.kang.server.kangMangaProgressJson
import xyz.mpv.rex.kang.server.kangPinnedFoldersJson
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.theme.KangLiquidButton
import xyz.mpv.rex.ui.theme.KangLiquidDialog
import xyz.mpv.rex.ui.theme.KangLiquidToggle
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(FlowPreview::class)
@Composable
internal fun KangSmbSyncHost() {
  val prefs = koinInject<PreferenceStore>()
  val database = koinInject<MpvExDatabase>()
  val repository = koinInject<NetworkRepository>()

  val targetRaw by remember(prefs) { prefs.kangSyncTargetJson() }.collectAsState()
  val autoEnabled by remember(prefs) { prefs.kangSyncAutoEnabled() }.collectAsState()
  val target = remember(targetRaw) { KangSyncTargetStore.decode(targetRaw) }

  // 1. On app start (or when sync target is newly selected), pull & merge once after SMB auto-connect settles.
  LaunchedEffect(target?.serverId, target?.folderPath, autoEnabled) {
    if (target == null || !autoEnabled) return@LaunchedEffect
    delay(1_800L)
    KangSmbSyncEngine.sync(
      mode = KangSyncMode.MERGE,
      prefs = prefs,
      database = database,
      repository = repository,
      silent = true,
    )
  }

  // 2. Auto-push local favorites, highlights, flight records, hidden items, and safe settings changes (debounced 1.5s).
  val appearancePrefs = koinInject<AppearancePreferences>()
  val privacyPrefs = koinInject<PrivacyPreferences>()
  LaunchedEffect(target?.serverId, target?.folderPath, autoEnabled) {
    if (target == null || !autoEnabled) return@LaunchedEffect
    val favDirsFlow = database.catalogDao().observeAll()
      .map { dirs -> dirs.filter { it.favorite }.map { it.id }.sorted() }
      .distinctUntilChanged()
    val flightsFlow = database.flightRecordDao().observeRecords()
      .map { list -> list.map { it.record.id } }
      .distinctUntilChanged()
    val extraUserChangesFlow = combine(
      prefs.kangHiddenMedia().changes(),
      prefs.kangHiddenFolders().changes(),
      KangVideoQuickMemoryStore.highlightsPref(prefs).changes(),
      flightsFlow,
    ) { hm, hf, hl, fl -> listOf(hm, hf, hl, fl) }

    combine(
      prefs.shortsFavorites().changes(),
      prefs.kangPinnedFoldersJson().changes(),
      prefs.kangMangaProgressJson().changes(),
      favDirsFlow,
      extraUserChangesFlow,
    ) { favs, pins, manga, favDirs, extra -> listOf(favs, pins, manga, favDirs, extra) }
      .drop(1)
      .debounce(1_500L)
      .collect {
        if (!KangSmbSyncEngine.isApplyingRemote) {
          val mode = if (KangSmbSyncEngine.hasCompletedInitialPull) {
            KangSyncMode.PUSH_OVERWRITE
          } else {
            KangSyncMode.MERGE
          }
          KangSmbSyncEngine.sync(
            mode = mode,
            prefs = prefs,
            database = database,
            repository = repository,
            silent = true,
          )
        }
      }
  }
  LaunchedEffect(target?.serverId, target?.folderPath, autoEnabled) {
    if (target == null || !autoEnabled) return@LaunchedEffect
    combine(
      appearancePrefs.darkMode.changes(),
      appearancePrefs.kangGlassMode.changes(),
      privacyPrefs.volumeDownBossKey.changes(),
      prefs.kangFilterVideoCovers().changes(),
    ) { dm, gm, boss, cover -> listOf(dm, gm, boss, cover) }
      .drop(1)
      .debounce(1_500L)
      .collect {
        if (!KangSmbSyncEngine.isApplyingRemote && prefs.kangSyncSettingsEnabled().get()) {
          prefs.kangSyncSettingsModifiedAtMs().set(System.currentTimeMillis())
          val mode = if (KangSmbSyncEngine.hasCompletedInitialPull) {
            KangSyncMode.PUSH_OVERWRITE
          } else {
            KangSyncMode.MERGE
          }
          KangSmbSyncEngine.sync(
            mode = mode,
            prefs = prefs,
            database = database,
            repository = repository,
            silent = true,
          )
        }
      }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KangSmbSyncSettingsContent(repository: NetworkRepository) {
  val context = LocalContext.current
  val prefs = koinInject<PreferenceStore>()
  val database = koinInject<MpvExDatabase>()
  val scope = rememberCoroutineScope()

  val servers by remember(repository) { repository.getAllConnections() }.collectAsState(initial = emptyList())
  val smbServers = remember(servers) { servers.filter { it.protocol == NetworkProtocol.SMB } }

  val targetPref = remember(prefs) { prefs.kangSyncTargetJson() }
  val autoPref = remember(prefs) { prefs.kangSyncAutoEnabled() }
  val lastAtPref = remember(prefs) { prefs.kangSyncLastAtMs() }
  val syncSettingsPref = remember(prefs) { prefs.kangSyncSettingsEnabled() }
  val syncHighlightsPref = remember(prefs) { prefs.kangSyncHighlightsEnabled() }
  val syncFlightsPref = remember(prefs) { prefs.kangSyncFlightsEnabled() }

  val targetRaw by targetPref.collectAsState()
  val autoEnabled by autoPref.collectAsState()
  val lastAtMs by lastAtPref.collectAsState()
  val syncSettingsEnabled by syncSettingsPref.collectAsState()
  val syncHighlightsEnabled by syncHighlightsPref.collectAsState()
  val syncFlightsEnabled by syncFlightsPref.collectAsState()
  val syncState by KangSmbSyncEngine.state.collectAsState()

  val target = remember(targetRaw) { KangSyncTargetStore.decode(targetRaw) }
  var serverMenuOpen by remember { mutableStateOf(false) }
  var pickerServer by remember { mutableStateOf<NetworkConnection?>(null) }
  var confirmPullOverwrite by remember { mutableStateOf(false) }

  val isSyncing = syncState is KangSyncUiState.Syncing

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(
      text = "在选定的 SMB 文件夹中建立 $KANG_SYNC_FILE_NAME，跨设备同步收藏、快捷目录、漫画进度、视频高光书签、起飞记录及外观/手势/播放设置（严格不含密码、服务器地址与生物识别）。",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (target != null) {
      val serverExists = smbServers.any { it.id == target.serverId }
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "当前存储位置",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "${target.serverName} · ${target.displayFilePath()}" + if (!serverExists) "（服务器已删除）" else "",
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (lastAtMs > 0L) {
          Text(
            text = "上次同步：${formatSyncTime(lastAtMs)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      Text(
        text = if (smbServers.isEmpty()) "请先在首页添加 Samba 服务器" else "尚未选择同步文件夹",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    AnimatedVisibility(visible = syncState !is KangSyncUiState.Idle) {
      when (val st = syncState) {
        is KangSyncUiState.Syncing -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
              text = when (st.mode) {
                KangSyncMode.MERGE -> "正在合并同步 $KANG_SYNC_FILE_NAME…"
                KangSyncMode.PUSH_OVERWRITE -> "正在上传本机配置到 NAS…"
                KangSyncMode.PULL_OVERWRITE -> "正在从 NAS 恢复配置…"
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
        is KangSyncUiState.Success -> {
          val s = st.summary
          Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp).padding(top = 2.dp))
            Text(
              text = buildString {
                append(if (s.remoteCreated) "已新建 $KANG_SYNC_FILE_NAME · " else "同步完成 · ")
                append("收藏 ${s.favoriteFiles}、目录 ${s.favoriteDirectories}、高光 ${s.videoHighlights}、起飞 ${s.flightRecords}")
                if (s.syncedSettingsCount > 0) {
                  append("、配置 ${s.syncedSettingsCount} 项")
                }
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Medium,
            )
          }
        }
        is KangSyncUiState.Failed -> {
          Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp).padding(top = 2.dp))
            Text(
              text = st.message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
        KangSyncUiState.Idle -> Unit
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (smbServers.isNotEmpty()) {
        Column {
          KangLiquidButton(
            onClick = {
              if (smbServers.size == 1) {
                pickerServer = smbServers.first()
              } else {
                serverMenuOpen = true
              }
            },
            enabled = !isSyncing,
            tint = MaterialTheme.colorScheme.primary,
            height = 38.dp,
          ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
            Text(
              text = if (target == null) "选择同步目录" else "更换目录",
              fontWeight = FontWeight.SemiBold,
              color = Color.White,
            )
          }
          DropdownMenu(expanded = serverMenuOpen, onDismissRequest = { serverMenuOpen = false }) {
            smbServers.forEach { server ->
              DropdownMenuItem(
                text = { Text(server.name) },
                leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                  serverMenuOpen = false
                  pickerServer = server
                },
              )
            }
          }
        }
      }

      if (target != null) {
        KangLiquidButton(
          onClick = {
            scope.launch {
              KangSmbSyncEngine.sync(KangSyncMode.MERGE, prefs, database, repository)
            }
          },
          enabled = !isSyncing,
          height = 38.dp,
        ) {
          Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
          Text("合并同步", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }

        KangLiquidButton(
          onClick = {
            scope.launch {
              KangSmbSyncEngine.sync(KangSyncMode.PUSH_OVERWRITE, prefs, database, repository)
            }
          },
          enabled = !isSyncing,
          height = 38.dp,
        ) {
          Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
          Text("推送本机", color = MaterialTheme.colorScheme.onSurface)
        }

        KangLiquidButton(
          onClick = { confirmPullOverwrite = true },
          enabled = !isSyncing,
          height = 38.dp,
        ) {
          Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
          Text("拉取恢复", color = MaterialTheme.colorScheme.onSurface)
        }

        TextButton(
          onClick = {
            KangSyncTargetStore.set(prefs, null)
            KangSmbSyncEngine.resetInitialPull()
            Toast.makeText(context, "已取消同步目录绑定（NAS 上的文件不会被删除）", Toast.LENGTH_SHORT).show()
          },
          enabled = !isSyncing,
        ) {
          Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
          Text("解绑", modifier = Modifier.padding(start = 4.dp))
        }
      }
    }

    if (target != null) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text("自动同步", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
          Text(
            "启动时自动合并，变动时自动写入 $KANG_SYNC_FILE_NAME",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        KangLiquidToggle(checked = autoEnabled, onCheckedChange = { autoPref.set(it) })
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text("同步外观、手势与播放设置", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
          Text(
            "含液态玻璃、Shorts 目录、防社死开关与手势偏好（不含密码/生物识别）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        KangLiquidToggle(checked = syncSettingsEnabled, onCheckedChange = { syncSettingsPref.set(it) })
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text("同步视频高光书签", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
          Text(
            "合并同步所有 SMB 视频的多点高光时间戳",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        KangLiquidToggle(checked = syncHighlightsEnabled, onCheckedChange = { syncHighlightsPref.set(it) })
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
          Text("同步起飞记录与统计", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
          Text(
            "按记录 ID 无损合并起飞时长与观看过的 SMB 媒体",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        KangLiquidToggle(checked = syncFlightsEnabled, onCheckedChange = { syncFlightsPref.set(it) })
      }
    }
  }

  pickerServer?.let { server ->
    SyncFolderPickerDialog(
      repository = repository,
      server = server,
      onDismiss = { pickerServer = null },
      onSelect = { selectedPath ->
        pickerServer = null
        val newTarget = KangSyncTarget(
          serverId = server.id,
          serverName = server.name,
          folderPath = normalizeRemotePath(selectedPath),
        )
        KangSyncTargetStore.set(prefs, newTarget)
        KangSmbSyncEngine.resetInitialPull()
        scope.launch {
          KangSmbSyncEngine.sync(KangSyncMode.MERGE, prefs, database, repository)
        }
      },
    )
  }

  if (confirmPullOverwrite) {
    KangLiquidDialog(
      onDismissRequest = { confirmPullOverwrite = false },
      title = "从云端覆盖恢复？",
      confirmLabel = "覆盖恢复",
      confirmDestructive = true,
      onConfirm = {
        confirmPullOverwrite = false
        scope.launch {
          KangSmbSyncEngine.sync(KangSyncMode.PULL_OVERWRITE, prefs, database, repository)
        }
      },
      dismissLabel = "取消",
      onDismissAction = { confirmPullOverwrite = false },
    ) {
      Text(
        "将使用 NAS 中 $KANG_SYNC_FILE_NAME 的内容覆盖本机的收藏文件、快捷目录和漫画阅读进度。如果想保留两边所有收藏，请取消并使用「合并同步」。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SyncFolderPickerDialog(
  repository: NetworkRepository,
  server: NetworkConnection,
  onDismiss: () -> Unit,
  onSelect: (String) -> Unit,
) {
  var path by remember(server.id) { mutableStateOf(normalizeRemotePath(server.smbInitialPath)) }
  var folders by remember { mutableStateOf<List<NetworkFile>?>(null) }
  var hasExistingSyncFile by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  var retry by remember { mutableIntStateOf(0) }

  LaunchedEffect(path, retry) {
    folders = null
    hasExistingSyncFile = false
    failed = false
    val entries = withContext(Dispatchers.IO) { repository.listFiles(server, path.ifBlank { "/" }).getOrNull() }
    failed = entries == null
    hasExistingSyncFile = entries?.any { !it.isDirectory && it.name.equals(KANG_SYNC_FILE_NAME, ignoreCase = true) } == true
    folders = entries?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() }
  }

  KangLiquidDialog(
    onDismissRequest = onDismiss,
    title = "选择同步目录 · ${server.name}",
    confirmLabel = if (hasExistingSyncFile) "使用此目录并同步" else "在此创建同步文件",
    confirmEnabled = folders != null,
    onConfirm = { onSelect(path) },
    dismissLabel = "取消",
    onDismissAction = onDismiss,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = if (path.isEmpty()) "/（共享根目录）" else "/$path",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
      )
      if (hasExistingSyncFile) {
        Text(
          text = "已检测到现有 $KANG_SYNC_FILE_NAME，选中后将自动合并同步",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      if (path.isNotEmpty()) {
        TextButton(onClick = { path = path.substringBeforeLast('/', "") }) { Text("返回上一级") }
      }
      when {
        failed -> {
          Text("无法读取此目录，请检查网络或目录权限。")
          TextButton(onClick = { retry++ }) { Text("重试") }
        }
        folders == null -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.2.dp)
        folders.orEmpty().isEmpty() -> Text("当前目录没有子文件夹，可直接选定此目录", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> LazyColumn(Modifier.heightIn(max = 300.dp)) {
          items(folders.orEmpty(), key = { it.path }) { folder ->
            ListItem(
              headlineContent = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
              modifier = Modifier.clickable { path = normalizeRemotePath(folder.path) },
            )
          }
        }
      }
    }
  }
}

private fun formatSyncTime(epochMs: Long): String =
  SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
