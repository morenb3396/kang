package xyz.mpv.rex.ui.browser.networkstreaming

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.SignalWifiStatusbarConnectedNoInternet4
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ListItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import xyz.mpv.rex.R
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import xyz.mpv.rex.ui.preferences.PreferenceSectionHeader
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.database.entities.RecentlyPlayedEntity
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.ui.browser.recentlyplayed.toVideo
import xyz.mpv.rex.kang.recording.FlightHomeActions
import xyz.mpv.rex.kang.recording.FlightRecordsRoute
import xyz.mpv.rex.kang.ui.openRecentMedia
import org.koin.compose.koinInject
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
object NetworkStreamingScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val viewModel: NetworkStreamingViewModel =
      viewModel(factory = NetworkStreamingViewModel.factory(context.applicationContext as android.app.Application))

    val connections by viewModel.connections.collectAsState()
    val historyDao = koinInject<MpvExDatabase>().recentlyPlayedDao()
    val keepHistory by koinInject<PrivacyPreferences>().keepHistory.collectAsState()
    val recent by remember(historyDao) { historyDao.observeRecentlyPlayed(3) }.collectAsState(initial = emptyList())
    val connectionStatuses by viewModel.connectionStatuses.collectAsState()
    var showAddSheet by remember { mutableStateOf(false) }
    var editingConnection by remember { mutableStateOf<NetworkConnection?>(null) }
    val navigationBarHeight = xyz.mpv.rex.ui.browser.LocalNavigationBarHeight.current

    // LazyList state for scroll tracking
    val listState = remember { LazyListState() }
    LaunchedEffect(listState) {
      MainScreen.scrollToTopRequest.collect { tabId ->
        if (tabId == "home") listState.animateScrollToItem(0)
      }
    }

    // Track scroll direction to show/hide FAB
    var previousFirstVisibleItemIndex by remember { mutableIntStateOf(0) }
    var previousFirstVisibleItemScrollOffset by remember { mutableIntStateOf(0) }

    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()

    val isFabVisible by remember {
      derivedStateOf {
        val currentIndex = listState.firstVisibleItemIndex
        val currentOffset = listState.firstVisibleItemScrollOffset

        // Show FAB when at the top
        if (currentIndex == 0 && currentOffset == 0) {
          true
        } else {
          // Show when scrolling up, hide when scrolling down
          val isScrollingUp = currentIndex < previousFirstVisibleItemIndex ||
            (currentIndex == previousFirstVisibleItemIndex && currentOffset < previousFirstVisibleItemScrollOffset)

          previousFirstVisibleItemIndex = currentIndex
          previousFirstVisibleItemScrollOffset = currentOffset

          isScrollingUp
        }
      }
    }

    val canNavigateBack = remember { backstack.size > 1 }

    androidx.activity.compose.BackHandler(enabled = canNavigateBack) {
      backstack.navigateBack()
    }

    Scaffold(
      containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
          BrowserTopBar(
            title = "首页",
            isInSelectionMode = false,
            selectedCount = 0,
            totalCount = 0,
            onBackClick = if (canNavigateBack) { { backstack.navigateBack() } } else null,
            onCancelSelection = { },
          onSortClick = null,
          // Search functionality disabled for production
          onSearchClick = null,
          onSettingsClick = {
            if (backstack.lastOrNull() == MainScreen) MainScreen.requestSettings()
            else backstack.add(xyz.mpv.rex.kang.ui.KangSettingsRoute)
          },
          onDeleteClick = null,
          onRenameClick = null,
          isSingleSelection = false,
          onInfoClick = null,
          onPlayClick = null,
          onSelectAll = null,
          onInvertSelection = null,
          onDeselectAll = null,
        )
      },
      floatingActionButton = {
        val navigationBarHeight = xyz.mpv.rex.ui.browser.LocalNavigationBarHeight.current
        if (isFabVisible) {
          ExtendedFloatingActionButton(
            onClick = { showAddSheet = true },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.add_connection)) },
            modifier = Modifier.padding(bottom = navigationBarHeight)
          )
        }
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
          bottom = navigationBarHeight + 84.dp
        ),
      ) {
          item(key = "flight_actions") {
            FlightHomeActions { backstack.add(FlightRecordsRoute) }
          }
          if (keepHistory && recent.isNotEmpty()) {
            item(key = "recent_header") {
              Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text("最近播放", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { MainScreen.requestTab(1) }) { Text("全部历史") }
              }
            }
            items(recent, key = { "recent:${it.filePath}" }) { entry ->
              ListItem(
                headlineContent = { Text(entry.fileName, Modifier.basicMarquee(), maxLines = 1) },
                leadingContent = { RecentMediaThumbnail(entry) },
                modifier = Modifier.clickable { backstack.openRecentMedia(entry.filePath, context, "recently_played") },
              )
            }
          }

          // Section 2: Local Network header
          item(key = "local_network_header") {
            PreferenceSectionHeader(
              title = stringResource(R.string.network_local_network),
              modifier = Modifier.padding(top = 16.dp),
            )
          }

          // Show empty state or connection list
          if (connections.isEmpty()) {
            item(key = "connections_empty") {
              GroupedPreferenceCard(position = GroupPosition.ONLY) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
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
                  // Navigate to browser screen if connected
                  if (status?.isConnected == true) {
                    backstack.add(
                      NetworkBrowserScreen(
                        connectionId = conn.id,
                        connectionName = conn.name,
                        currentPath = if (conn.protocol == NetworkProtocol.SMB) conn.smbInitialPath.ifEmpty { "/" } else "/",
                      ),
                    )
                  }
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
private fun RecentMediaThumbnail(entry: RecentlyPlayedEntity) {
  val thumbnails = koinInject<ThumbnailRepository>()
  val width = with(LocalDensity.current) { 112.dp.roundToPx() }
  val height = with(LocalDensity.current) { 96.dp.roundToPx() }
  val cover by produceState<android.graphics.Bitmap?>(null, entry.filePath, entry.fileSize, width, height) {
    val video = withContext(Dispatchers.IO) { entry.toVideo() }
    value = thumbnails.getThumbnail(video, width, height)
  }
  Box(
    Modifier.size(width = 112.dp, height = 96.dp).clip(MaterialTheme.shapes.medium)
      .background(MaterialTheme.colorScheme.secondaryContainer),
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
