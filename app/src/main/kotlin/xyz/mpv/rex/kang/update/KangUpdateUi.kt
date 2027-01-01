package xyz.mpv.rex.kang.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.jeziellago.compose.markdowntext.MarkdownText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.theme.KangLiquidButton
import xyz.mpv.rex.ui.theme.KangLiquidDialog
import xyz.mpv.rex.ui.theme.KangLiquidToggle
import xyz.mpv.rex.utils.media.MediaFormatter
import androidx.compose.ui.graphics.Color
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

sealed interface KangUpdateUiState {
  data object Idle : KangUpdateUiState
  data object Checking : KangUpdateUiState
  data class Available(
    val release: KangReleaseInfo,
    val checkedViaFallbackPage: Boolean = false,
  ) : KangUpdateUiState

  data class UpToDate(val currentVersion: String) : KangUpdateUiState
  data class Failed(val message: String) : KangUpdateUiState
}

sealed interface KangDownloadUiState {
  data object Idle : KangDownloadUiState
  data class Downloading(
    val assetName: String,
    val progress: KangDownloadProgress,
  ) : KangDownloadUiState

  data class ReadyToInstall(
    val assetName: String,
    val apkFile: File,
  ) : KangDownloadUiState
  data class Failed(val message: String) : KangDownloadUiState
}

object KangUpdateCoordinator {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var checkJob: Job? = null
  private var downloadJob: Job? = null

  private val _state = MutableStateFlow<KangUpdateUiState>(KangUpdateUiState.Idle)
  val state: StateFlow<KangUpdateUiState> = _state.asStateFlow()

  private val _dialogRelease = MutableStateFlow<KangReleaseInfo?>(null)
  val dialogRelease: StateFlow<KangReleaseInfo?> = _dialogRelease.asStateFlow()

  private val _downloadState = MutableStateFlow<KangDownloadUiState>(KangDownloadUiState.Idle)
  val downloadState: StateFlow<KangDownloadUiState> = _downloadState.asStateFlow()

  fun runAutoCheckIfDue(context: Context, prefs: PreferenceStore) {
    val appContext = context.applicationContext
    val manager = KangUpdateManager(appContext)
    if (downloadJob?.isActive != true) {
      manager.cleanupOldApks()
    }

    if (!prefs.kangUpdateAutoCheck().get()) return
    val lastCheck = prefs.kangUpdateLastCheckMs().get()
    if (!KangUpdateManager.isAutoCheckDue(lastCheck)) return
    if (checkJob?.isActive == true) return

    val mirrorId = prefs.kangUpdateMirrorId().get()
    val customMirror = prefs.kangUpdateCustomMirror().get()
    val ignoredVersion = prefs.kangUpdateIgnoredVersion().get()

    checkJob = scope.launch {
      when (val outcome = manager.checkForUpdate(mirrorId, customMirror)) {
        is KangUpdateCheckOutcome.UpdateAvailable -> {
          prefs.kangUpdateLastCheckMs().set(System.currentTimeMillis())
          if (outcome.release.normalizedVersion != ignoredVersion) {
            _state.value = KangUpdateUiState.Available(outcome.release, outcome.checkedViaFallbackPage)
            _dialogRelease.value = outcome.release
            if (downloadJob?.isActive != true) {
              _downloadState.value = KangDownloadUiState.Idle
            }
          }
        }
        is KangUpdateCheckOutcome.AlreadyLatest -> {
          prefs.kangUpdateLastCheckMs().set(System.currentTimeMillis())
        }
        is KangUpdateCheckOutcome.Error -> {
          // Silent on background auto-check; user can trigger manual check in Settings.
        }
      }
    }
  }

  fun checkManually(context: Context, prefs: PreferenceStore) {
    val appContext = context.applicationContext
    val manager = KangUpdateManager(appContext)
    checkJob?.cancel()

    val mirrorId = prefs.kangUpdateMirrorId().get()
    val customMirror = prefs.kangUpdateCustomMirror().get()

    _state.value = KangUpdateUiState.Checking
    checkJob = scope.launch {
      when (val outcome = manager.checkForUpdate(mirrorId, customMirror)) {
        is KangUpdateCheckOutcome.UpdateAvailable -> {
          prefs.kangUpdateLastCheckMs().set(System.currentTimeMillis())
          _state.value = KangUpdateUiState.Available(outcome.release, outcome.checkedViaFallbackPage)
          _dialogRelease.value = outcome.release
          if (downloadJob?.isActive != true) {
            _downloadState.value = KangDownloadUiState.Idle
          }
        }
        is KangUpdateCheckOutcome.AlreadyLatest -> {
          prefs.kangUpdateLastCheckMs().set(System.currentTimeMillis())
          _state.value = KangUpdateUiState.UpToDate(outcome.currentVersion)
        }
        is KangUpdateCheckOutcome.Error -> {
          _state.value = KangUpdateUiState.Failed(outcome.message)
        }
      }
    }
  }

  fun openReleaseDialog(release: KangReleaseInfo) {
    _dialogRelease.value = release
    if (downloadJob?.isActive != true) {
      _downloadState.value = KangDownloadUiState.Idle
    }
  }

  fun dismissDialog() {
    cancelDownload()
    _dialogRelease.value = null
  }

  fun ignoreVersion(version: String, prefs: PreferenceStore) {
    prefs.kangUpdateIgnoredVersion().set(version)
    dismissDialog()
    _state.value = KangUpdateUiState.Idle
  }

  fun startDownloadAndInstall(
    context: Context,
    asset: KangReleaseAsset,
    mirrorPrefix: String,
    forceRedownload: Boolean = false,
  ) {
    val currentDownload = _downloadState.value
    if (downloadJob?.isActive == true &&
      currentDownload is KangDownloadUiState.Downloading &&
      currentDownload.assetName == asset.name
    ) {
      return
    }

    val appContext = context.applicationContext
    val manager = KangUpdateManager(appContext)
    if (!forceRedownload) {
      val cached = manager.findCachedApk(asset)
      if (cached != null) {
        _downloadState.value = KangDownloadUiState.ReadyToInstall(asset.name, cached)
        launchInstaller(context, manager, cached)
        return
      }
    }

    downloadJob?.cancel()
    _downloadState.value = KangDownloadUiState.Downloading(asset.name, KangDownloadProgress(0L, asset.size))
    downloadJob = scope.launch {
      try {
        val apkFile = manager.downloadApk(
          asset = asset,
          mirrorPrefix = mirrorPrefix,
          forceRedownload = forceRedownload,
        ) { progress ->
          _downloadState.value = KangDownloadUiState.Downloading(asset.name, progress)
        }
        _downloadState.value = KangDownloadUiState.ReadyToInstall(asset.name, apkFile)
        launchInstaller(context, manager, apkFile)
      } catch (cancelled: CancellationException) {
        _downloadState.value = KangDownloadUiState.Idle
        throw cancelled
      } catch (e: Exception) {
        val msg = e.message?.takeIf { it.isNotBlank() } ?: "下载失败，请切换镜像站或使用浏览器下载"
        _downloadState.value = KangDownloadUiState.Failed(msg)
      }
    }
  }

  fun launchInstaller(context: Context, manager: KangUpdateManager = KangUpdateManager(context.applicationContext), apkFile: File) {
    try {
      if (!manager.canRequestPackageInstalls()) {
        Toast.makeText(context, "请先允许 kang 安装未知来源应用，授权后返回点击安装", Toast.LENGTH_LONG).show()
        context.startActivity(manager.buildUnknownSourcesIntent())
        return
      }
      context.startActivity(manager.buildInstallIntent(apkFile))
    } catch (e: Exception) {
      Toast.makeText(context, "无法唤起系统安装器：${e.message ?: "请尝试用浏览器下载"}", Toast.LENGTH_LONG).show()
    }
  }

  fun cancelDownload() {
    downloadJob?.cancel()
    downloadJob = null
    _downloadState.value = KangDownloadUiState.Idle
  }
}

@Composable
internal fun KangUpdateHost() {
  val context = LocalContext.current
  val prefs = koinInject<PreferenceStore>()
  val release by KangUpdateCoordinator.dialogRelease.collectAsState()

  LaunchedEffect(Unit) {
    KangUpdateCoordinator.runAutoCheckIfDue(context, prefs)
  }

  release?.let { activeRelease ->
    KangUpdateDialog(
      release = activeRelease,
      prefs = prefs,
      onDismiss = { KangUpdateCoordinator.dismissDialog() },
      onIgnore = { KangUpdateCoordinator.ignoreVersion(activeRelease.normalizedVersion, prefs) },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KangUpdateSettingsContent() {
  val context = LocalContext.current
  val prefs = koinInject<PreferenceStore>()
  val manager = remember(context) { KangUpdateManager(context.applicationContext) }
  val autoCheckPref = remember(prefs) { prefs.kangUpdateAutoCheck() }
  val mirrorIdPref = remember(prefs) { prefs.kangUpdateMirrorId() }
  val customMirrorPref = remember(prefs) { prefs.kangUpdateCustomMirror() }

  val autoCheck by autoCheckPref.collectAsState()
  val mirrorId by mirrorIdPref.collectAsState()
  val savedCustomMirror by customMirrorPref.collectAsState()
  val updateState by KangUpdateCoordinator.state.collectAsState()

  var customInput by remember(savedCustomMirror) { mutableStateOf(savedCustomMirror) }
  val currentVersion = remember(manager) { manager.currentVersionName() }
  val activeMirrorPrefix = remember(mirrorId, savedCustomMirror) {
    KangUpdateMirrors.resolvePrefix(mirrorId, savedCustomMirror)
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
        Text(
          text = "当前版本 v$currentVersion",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
        )
        Text(
          text = "从 GitHub Releases（$KANG_GITHUB_OWNER/$KANG_GITHUB_REPO）拉取",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      KangLiquidButton(
        onClick = {
          if (mirrorId == KangUpdateMirrors.ID_CUSTOM) {
            customMirrorPref.set(customInput.trim())
          }
          KangUpdateCoordinator.checkManually(context, prefs)
        },
        enabled = updateState !is KangUpdateUiState.Checking,
        tint = MaterialTheme.colorScheme.primary,
        height = 40.dp,
      ) {
        if (updateState is KangUpdateUiState.Checking) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
          Text("检查中…", fontWeight = FontWeight.SemiBold, color = Color.White)
        } else {
          Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(17.dp), tint = Color.White)
          Text("检查更新", fontWeight = FontWeight.SemiBold, color = Color.White)
        }
      }
    }

    AnimatedVisibility(visible = updateState !is KangUpdateUiState.Idle && updateState !is KangUpdateUiState.Checking) {
      when (val st = updateState) {
        is KangUpdateUiState.UpToDate -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(
              "已是最新版本（v${st.currentVersion}）",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Medium,
            )
          }
        }
        is KangUpdateUiState.Available -> {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              "发现新版本 v${st.release.normalizedVersion}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = { KangUpdateCoordinator.openReleaseDialog(st.release) }) {
              Text("查看并更新")
            }
          }
        }
        is KangUpdateUiState.Failed -> {
          Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp).padding(top = 2.dp))
            Text(
              st.message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
        else -> Unit
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
        Text("启动时自动检查更新", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text("每小时最多静默检查一次", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      KangLiquidToggle(checked = autoCheck, onCheckedChange = { autoCheckPref.set(it) })
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = "更新下载源 / 镜像站",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = if (activeMirrorPrefix.isEmpty()) "当前使用直连 GitHub；若国内访问较慢或超时，可选择镜像站代理"
        else "当前已套用镜像前缀：$activeMirrorPrefix",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        KangUpdateMirrors.presets.forEach { preset ->
          val selected = mirrorId == preset.id
          KangLiquidButton(
            onClick = { mirrorIdPref.set(preset.id) },
            tint = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
            height = 36.dp,
          ) {
            Text(
              preset.label,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
              color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
      AnimatedVisibility(visible = mirrorId == KangUpdateMirrors.ID_CUSTOM) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
          OutlinedTextField(
            value = customInput,
            onValueChange = {
              customInput = it
              customMirrorPref.set(it.trim())
            },
            label = { Text("自定义镜像站前缀") },
            placeholder = { Text("例如 https://ghfast.top/") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
          )
          val normalized = KangUpdateMirrors.normalizePrefix(customInput)
          val valid = KangUpdateMirrors.isValidCustomPrefix(customInput)
          Text(
            text = when {
              customInput.isBlank() -> "将自动按「镜像前缀 + GitHub 原始链接」拼接下载"
              valid -> "实际拉取示例：${normalized}https://github.com/..."
              else -> "请输入有效的 http:// 或 https:// 镜像站域名"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (customInput.isNotBlank() && !valid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KangUpdateDialog(
  release: KangReleaseInfo,
  prefs: PreferenceStore,
  onDismiss: () -> Unit,
  onIgnore: () -> Unit,
) {
  val context = LocalContext.current
  val manager = remember(context) { KangUpdateManager(context.applicationContext) }
  val mirrorIdPref = remember(prefs) { prefs.kangUpdateMirrorId() }
  val customMirrorPref = remember(prefs) { prefs.kangUpdateCustomMirror() }
  val mirrorId by mirrorIdPref.collectAsState()
  val customMirror by customMirrorPref.collectAsState()
  val downloadState by KangUpdateCoordinator.downloadState.collectAsState()

  val apkAssets = remember(release) {
    release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
  }
  val recommendedAsset = remember(release) {
    KangUpdateManager.selectBestApkAsset(release.assets)
  }
  var selectedAsset by remember(release) { mutableStateOf(recommendedAsset) }
  val activeMirrorPrefix = remember(mirrorId, customMirror) {
    KangUpdateMirrors.resolvePrefix(mirrorId, customMirror)
  }
  val isDownloading = downloadState is KangDownloadUiState.Downloading
  val readyApkFile = remember(selectedAsset, downloadState) {
    val asset = selectedAsset ?: return@remember null
    val dl = downloadState
    when {
      dl is KangDownloadUiState.Downloading -> null
      dl is KangDownloadUiState.ReadyToInstall && dl.assetName == asset.name && dl.apkFile.isFile -> dl.apkFile
      else -> manager.findCachedApk(asset)
    }
  }

  KangLiquidDialog(
    onDismissRequest = { if (!isDownloading) onDismiss() },
    title = "发现新版本 v${release.normalizedVersion}",
    confirmLabel = null,
    onConfirm = null,
    dismissLabel = null,
    onDismissAction = null,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 420.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        "v${manager.currentVersionName()} → v${release.normalizedVersion}",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
      )
      if (release.publishedAt.isNotBlank()) {
        UpdateMetaRow("发布时间", formatReleaseDate(release.publishedAt))
      }
      selectedAsset?.let { asset ->
        UpdateMetaRow("安装包", asset.name)
        if (asset.size > 0L) {
          UpdateMetaRow("文件大小", MediaFormatter.formatFileSize(asset.size))
        }
      }

      if (apkAssets.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("选择架构包", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            apkAssets.forEach { asset ->
              val shortLabel = when {
                asset.name.contains("arm64", ignoreCase = true) -> "ARM64 手机版"
                asset.name.contains("universal", ignoreCase = true) -> "全架构通用版"
                else -> asset.name
              }
              val sel = selectedAsset?.downloadUrl == asset.downloadUrl
              KangLiquidButton(
                onClick = { selectedAsset = asset },
                enabled = !isDownloading,
                tint = if (sel) MaterialTheme.colorScheme.primary else Color.Unspecified,
                height = 34.dp,
              ) {
                Text(
                  shortLabel,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          "下载通道（${KangUpdateMirrors.displayName(mirrorId, customMirror)}）",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          KangUpdateMirrors.presets
            .filter { it.id != KangUpdateMirrors.ID_CUSTOM || KangUpdateMirrors.isValidCustomPrefix(customMirror) }
            .forEach { preset ->
              val sel = mirrorId == preset.id
              KangLiquidButton(
                onClick = { mirrorIdPref.set(preset.id) },
                enabled = !isDownloading,
                tint = if (sel) MaterialTheme.colorScheme.primary else Color.Unspecified,
                height = 32.dp,
              ) {
                Text(
                  preset.label,
                  style = MaterialTheme.typography.labelSmall,
                  color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                )
              }
            }
        }
      }

      when (val dl = downloadState) {
        is KangDownloadUiState.Downloading -> {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val progressText = if (dl.progress.totalBytes > 0L) {
              val pct = ((dl.progress.fraction ?: 0f) * 100).toInt()
              "正在下载 $pct%（${MediaFormatter.formatFileSize(dl.progress.bytesRead)} / ${MediaFormatter.formatFileSize(dl.progress.totalBytes)}）"
            } else {
              "正在下载 ${MediaFormatter.formatFileSize(dl.progress.bytesRead)}…"
            }
            Text(progressText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            val frac = dl.progress.fraction
            if (frac != null) {
              LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            } else {
              LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
          }
        }
        else -> {
          val readyFile = readyApkFile
          val asset = selectedAsset
          if (readyFile != null && asset != null) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
              ) {
                Icon(
                  imageVector = Icons.Default.CheckCircle,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  "已下载（${MediaFormatter.formatFileSize(readyFile.length())}），可直接安装",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  fontWeight = FontWeight.SemiBold,
                )
              }
              TextButton(
                onClick = {
                  KangUpdateCoordinator.startDownloadAndInstall(
                    context = context,
                    asset = asset,
                    mirrorPrefix = activeMirrorPrefix,
                    forceRedownload = true,
                  )
                },
              ) {
                Text("重新下载")
              }
            }
          } else if (dl is KangDownloadUiState.Failed) {
            Text(
              dl.message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      }

      if (release.body.isNotBlank()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            "更新内容",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
          )
          MarkdownText(
            markdown = release.body,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }

    // Liquid glass dialog actions
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val asset = selectedAsset
      if (isDownloading) {
        KangLiquidButton(
          onClick = { KangUpdateCoordinator.cancelDownload() },
          modifier = Modifier.fillMaxWidth(),
          height = 44.dp,
        ) {
          Text("取消下载", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }
      } else if (asset != null) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          KangLiquidButton(
            onClick = {
              val targetUrl = KangUpdateMirrors.applyMirror(asset.downloadUrl, activeMirrorPrefix)
              openUrlExternally(context, targetUrl)
            },
            modifier = Modifier.weight(1f),
            height = 44.dp,
          ) {
            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurface)
            Text("浏览器", color = MaterialTheme.colorScheme.onSurface)
          }
          val readyFile = readyApkFile
          if (readyFile != null) {
            KangLiquidButton(
              onClick = { KangUpdateCoordinator.launchInstaller(context, manager, readyFile) },
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.weight(1.3f),
              height = 44.dp,
            ) {
              Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
              Text("立即安装", fontWeight = FontWeight.SemiBold, color = Color.White)
            }
          } else {
            KangLiquidButton(
              onClick = { KangUpdateCoordinator.startDownloadAndInstall(context, asset, activeMirrorPrefix) },
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.weight(1.3f),
              height = 44.dp,
            ) {
              Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
              Text("下载更新", fontWeight = FontWeight.SemiBold, color = Color.White)
            }
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          TextButton(onClick = onIgnore) { Text("忽略此版") }
          TextButton(onClick = onDismiss) { Text("稍后") }
        }
      } else {
        KangLiquidButton(
          onClick = {
            val targetUrl = KangUpdateMirrors.applyMirror(release.htmlUrl, activeMirrorPrefix)
            openUrlExternally(context, targetUrl)
          },
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.fillMaxWidth(),
          height = 44.dp,
        ) {
          Text("打开发布页", fontWeight = FontWeight.SemiBold, color = Color.White)
        }
      }
    }
  }
}

@Composable
private fun UpdateMetaRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
      value,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = 12.dp),
    )
  }
}

private fun openUrlExternally(context: Context, url: String) {
  runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }.onFailure {
    Toast.makeText(context, "无法打开链接：$url", Toast.LENGTH_SHORT).show()
  }
}

private fun formatReleaseDate(raw: String): String {
  val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
    timeZone = TimeZone.getTimeZone("UTC")
  }
  val date = runCatching { parser.parse(raw) }.getOrNull() ?: return raw
  return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(date)
}
