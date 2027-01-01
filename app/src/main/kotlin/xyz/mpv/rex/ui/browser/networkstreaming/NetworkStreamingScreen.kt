package xyz.mpv.rex.ui.browser.networkstreaming

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.SignalWifiStatusbarConnectedNoInternet4
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import xyz.mpv.rex.R
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.smbInitialPath
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.presentation.components.GroupPosition
import xyz.mpv.rex.ui.browser.components.BrowserTopBar
import xyz.mpv.rex.ui.browser.cards.NetworkConnectionCard
import xyz.mpv.rex.ui.browser.dialogs.AddConnectionSheet
import xyz.mpv.rex.ui.browser.dialogs.EditConnectionSheet
import xyz.mpv.rex.ui.preferences.GroupedPreferenceCard
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.database.entities.RecentlyPlayedEntity
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.ui.browser.recentlyplayed.toVideo
import xyz.mpv.rex.kang.recording.FlightHomeActions
import xyz.mpv.rex.kang.recording.FlightRecordsRoute
import xyz.mpv.rex.kang.server.KangPinnedFoldersStore
import xyz.mpv.rex.kang.ui.KangGlobalSearchRoute
import xyz.mpv.rex.kang.ui.KangHomeImageCarousel
import xyz.mpv.rex.kang.ui.openImageDeck
import xyz.mpv.rex.kang.ui.openRecentMedia
import xyz.mpv.rex.kang.ui.rememberHomeBannerState
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable
import org.koin.compose.koinInject
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
object NetworkStreamingScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    xyz.mpv.rex.kang.catalog.ProvideActiveThumbnailPage(key = "home_streaming") {
      ContentBody()
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun ContentBody() {
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val viewModel: NetworkStreamingViewModel =
      viewModel(factory = NetworkStreamingViewModel.factory(context.applicationContext as android.app.Application))

    val connections by viewModel.connections.collectAsState()
    val connectionMap = remember(connections) { connections.associateBy { it.id } }
    val preferenceStore = koinInject<PreferenceStore>()
    val pinnedFolders by remember(preferenceStore) { KangPinnedFoldersStore.observe(preferenceStore) }
      .collectAsState(initial = emptyList())
    val visiblePinnedFolders = remember(pinnedFolders, connectionMap) {
      pinnedFolders.filter { it.serverId in connectionMap }
    }
    val historyDao = koinInject<MpvExDatabase>().recentlyPlayedDao()
    val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
    val recent by remember(historyDao) { historyDao.observeRecentlyPlayed(3) }.collectAsState(initial = emptyList())
    val connectionStatuses by viewModel.connectionStatuses.collectAsState()
    var showAddSheet by remember { mutableStateOf(false) }
    var editingConnection by remember { mutableStateOf<NetworkConnection?>(null) }
    val navigationBarHeight = xyz.mpv.rex.ui.browser.LocalNavigationBarHeight.current
    val haptic = LocalHapticFeedback.current

    // Hoisted above LazyColumn so scrolling away and returning never flashes or resets state.
    val bannerState = rememberHomeBannerState(
      connections = connections,
      onNeedServer = { showAddSheet = true },
    )
    val recentThumbCache = remember { mutableStateMapOf<String, android.graphics.Bitmap>() }

    // LazyList state for scroll tracking
    val listState = remember { LazyListState() }
    LaunchedEffect(listState) {
      MainScreen.scrollToTopRequest.collect { tabId ->
        if (tabId == "home") listState.animateScrollToItem(0)
      }
    }

    val canNavigateBack = remember { backstack.size > 1 }

    androidx.activity.compose.BackHandler(enabled = canNavigateBack) {
      backstack.navigateBack()
    }

    Scaffold(
      containerColor = androidx.compose.ui.graphics.Color.Transparent,
      contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
        topBar = {
          BrowserTopBar(
            title = "首页",
            isInSelectionMode = false,
            selectedCount = 0,
            totalCount = 0,
            onBackClick = if (canNavigateBack) { { backstack.navigateBack() } } else null,
            onCancelSelection = { },
            onSortClick = null,
            onSearchClick = null,
            onSettingsClick = null,
            onDeleteClick = null,
            onRenameClick = null,
            isSingleSelection = false,
            onInfoClick = null,
            onPlayClick = null,
            onSelectAll = null,
            onInvertSelection = null,
            onDeselectAll = null,
            additionalActions = {
              AnimatedVisibility(
                visible = bannerState.isScanning,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut() + scaleOut(targetScale = 0.8f),
              ) {
                Box(
                  modifier = Modifier.size(36.dp),
                  contentAlignment = Alignment.Center,
                ) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.2.dp,
                    color = MaterialTheme.colorScheme.primary,
                  )
                }
              }
              Box(
                modifier = Modifier
                  .padding(horizontal = 4.dp)
                  .size(40.dp)
                  .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome)
                  .kangJellyClickable(targetScale = 0.90f) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    backstack.add(KangGlobalSearchRoute)
                  },
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  Icons.Filled.Search,
                  contentDescription = "全局搜索",
                  modifier = Modifier.size(20.dp),
                  tint = MaterialTheme.colorScheme.onSurface,
                )
              }
              Box(
                modifier = Modifier
                  .padding(start = 4.dp, end = 10.dp)
                  .size(40.dp)
                  .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome)
                  .kangJellyClickable(targetScale = 0.90f) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (backstack.lastOrNull() == MainScreen) MainScreen.requestSettings()
                    else backstack.add(xyz.mpv.rex.kang.ui.KangSettingsRoute)
                  },
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  Icons.Filled.Settings,
                  contentDescription = stringResource(R.string.settings),
                  modifier = Modifier.size(20.dp),
                  tint = MaterialTheme.colorScheme.onSurface,
                )
              }
            },
          )
      },
    ) { padding ->
      LazyColumn(
        state = listState,
        modifier = Modifier
          .fillMaxSize()
          .padding(padding),
        contentPadding = PaddingValues(
          start = 0.dp,
          end = 0.dp,
          top = 4.dp,
          bottom = navigationBarHeight + 24.dp
        ),
      ) {
          item(key = "home_image_carousel") {
            KangHomeImageCarousel(
              state = bannerState,
              connections = connections,
              onOpenDeck = { items, initialIndex -> backstack.openImageDeck(items, initialIndex) },
            )
          }
          item(key = "flight_actions") {
            FlightHomeActions { backstack.add(FlightRecordsRoute) }
          }
          if (visiblePinnedFolders.isNotEmpty()) {
            item(key = "pinned_folders_section") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Icon(
                    Icons.Filled.PushPin,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                  )
                  Text(
                    "快捷目录",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                  )
                }
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  visiblePinnedFolders.forEach { folder ->
                    val server = connectionMap[folder.serverId] ?: return@forEach
                    Box(
                      modifier = Modifier
                        .widthIn(min = 136.dp, max = 210.dp)
                        .kangGlass(RoundedCornerShape(20.dp), tier = KangGlassTier.Card)
                        .clip(RoundedCornerShape(20.dp))
                        .kangJellyClickable(targetScale = 0.96f) {
                          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                          backstack.add(NetworkBrowserScreen(server.id, server.name, folder.path))
                        }
                        .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    ) {
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                      ) {
                        Box(
                          modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)),
                          contentAlignment = Alignment.Center,
                        ) {
                          Icon(
                            Icons.Filled.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp),
                          )
                        }
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                          Text(
                            text = folder.displayName,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                          )
                          Text(
                            text = server.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                          )
                        }
                        IconButton(
                          onClick = { KangPinnedFoldersStore.remove(preferenceStore, folder.serverId, folder.path) },
                          modifier = Modifier.size(26.dp),
                        ) {
                          Icon(
                            Icons.Filled.Close,
                            contentDescription = "取消置顶",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(14.dp),
                          )
                        }
                      }
                    }
                  }
                }
              }
            }
          }
          if (keepHistory && recent.isNotEmpty()) {
            item(key = "recent_header") {
              Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  "最近播放",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = MaterialTheme.colorScheme.primary,
                )
                TextButton(onClick = { MainScreen.requestTab(1) }) { Text("全部历史") }
              }
            }
            itemsIndexed(recent, key = { _, it -> "recent:${it.filePath}" }) { index, entry ->
              val position = when {
                recent.size == 1 -> GroupPosition.ONLY
                index == 0 -> GroupPosition.FIRST
                index == recent.size - 1 -> GroupPosition.LAST
                else -> GroupPosition.MIDDLE
              }
              GroupedPreferenceCard(
                position = position,
                modifier = Modifier.padding(bottom = 3.dp),
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable { backstack.openRecentMedia(entry.filePath, context, "recently_played") }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  RecentMediaThumbnail(entry, recentThumbCache)
                  Text(
                    entry.fileName,
                    modifier = Modifier.weight(1f).basicMarquee(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                  )
                  Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier.size(32.dp),
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                      )
                    }
                  }
                }
              }
            }
          }

          // Section 2: Local Network header with inline ergonomic "+ 添加" pill button
          item(key = "local_network_header") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.network_local_network),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
              )
              Surface(
                onClick = { showAddSheet = true },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.84f),
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                  Text(
                    text = stringResource(R.string.add_connection),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }
            }
          }

          // Show empty state or connection list
          if (connections.isEmpty()) {
            item(key = "connections_empty") {
              GroupedPreferenceCard(position = GroupPosition.ONLY) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAddSheet = true }
                    .padding(16.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(42.dp),
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(
                        imageVector = Icons.Rounded.SignalWifiStatusbarConnectedNoInternet4,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(24.dp),
                      )
                    }
                  }
                  Column {
                    Text(
                      text = stringResource(R.string.network_empty_title),
                      style = MaterialTheme.typography.bodyMedium,
                      fontWeight = FontWeight.SemiBold,
                      color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                      text = stringResource(R.string.network_empty_description),
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.outline,
                    )
                  }
                }
              }
            }
          } else {
            itemsIndexed(connections, key = { _, item -> item.id }) { index, connection ->
              val status = connectionStatuses[connection.id]
              NetworkConnectionCard(
                connection = connection,
                onConnect = { conn ->
                  viewModel.connect(conn)
                },
                onDisconnect = { conn -> viewModel.disconnect(conn) },
                onEdit = { conn -> editingConnection = conn },
                onDelete = { conn -> viewModel.deleteConnection(conn) },
                onBrowse = { conn ->
                  // Always enter directly — NetworkRepository auto-connects on demand.
                  backstack.add(
                    NetworkBrowserScreen(
                      connectionId = conn.id,
                      connectionName = conn.name,
                      currentPath = if (conn.protocol == NetworkProtocol.SMB) conn.smbInitialPath.ifEmpty { "/" } else "/",
                    ),
                  )
                },
                onAutoConnectChange = { conn, autoConnect ->
                  viewModel.updateConnection(conn.copy(autoConnect = autoConnect))
                },
                isConnected = status?.isConnected ?: false,
                isConnecting = status?.isConnecting ?: false,
                error = status?.error,
                position = when {
                  connections.size == 1 -> GroupPosition.ONLY
                  index == 0 -> GroupPosition.FIRST
                  index == connections.size - 1 -> GroupPosition.LAST
                  else -> GroupPosition.MIDDLE
                },
                modifier = Modifier.padding(bottom = 3.dp),
              )
            }
          }
        }

      // Add Connection Sheet
      AddConnectionSheet(
        isOpen = showAddSheet,
        onDismiss = { showAddSheet = false },
        onSave = { connection ->
          viewModel.addConnection(connection)
          showAddSheet = false
        },
      )

      // Edit Connection Sheet
      editingConnection?.let { connection ->
        EditConnectionSheet(
          connection = connection,
          isOpen = true,
          onDismiss = { editingConnection = null },
          onSave = { updatedConnection ->
            viewModel.updateConnection(updatedConnection)
            editingConnection = null
          },
        )
      }
    }
  }
}

@Composable
private fun RecentMediaThumbnail(
  entry: RecentlyPlayedEntity,
  cache: MutableMap<String, android.graphics.Bitmap>,
) {
  val thumbnails = koinInject<ThumbnailRepository>()
  val width = with(LocalDensity.current) { 104.dp.roundToPx() }
  val height = with(LocalDensity.current) { 64.dp.roundToPx() }
  val key = "${entry.filePath}:${entry.fileSize}:$width:$height"
  val cached = cache[key]
  val cover by produceState<android.graphics.Bitmap?>(cached, key) {
    if (value != null) return@produceState
    val video = withContext(Dispatchers.IO) { entry.toVideo() }
    val loaded = thumbnails.getThumbnail(video, width, height)
    if (loaded != null) {
      cache[key] = loaded
      value = loaded
    }
  }
  Box(
    Modifier.size(width = 104.dp, height = 64.dp).clip(RoundedCornerShape(12.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)),
    contentAlignment = Alignment.Center,
  ) {
    val bitmap = cover
    if (bitmap != null) {
      Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    } else {
      Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
  }
}
