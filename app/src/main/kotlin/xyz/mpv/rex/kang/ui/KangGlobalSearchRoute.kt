package xyz.mpv.rex.kang.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.domain.network.SmbMediaReference
import xyz.mpv.rex.kang.catalog.CatalogAvailability
import xyz.mpv.rex.kang.catalog.MediaKinds
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.browser.networkstreaming.NetworkBrowserScreen
import xyz.mpv.rex.ui.theme.KangGlassTier
import xyz.mpv.rex.ui.theme.KangLiquidButton
import xyz.mpv.rex.ui.theme.kangAmbientBackground
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.kangJellyClickable
import androidx.compose.material3.OutlinedTextFieldDefaults
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.media.MediaUtils

private enum class GlobalSearchScope(val label: String) {
  ALL("全部"),
  FOLDERS("文件夹"),
  VIDEOS("视频"),
  IMAGES("图片"),
}

@Serializable
internal object KangGlobalSearchRoute : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val database = koinInject<MpvExDatabase>()
    val repository = koinInject<NetworkRepository>()

    val connections by remember(repository) { repository.getAllConnections() }
      .collectAsState(initial = emptyList())
    val connectionMap = remember(connections) { connections.associateBy { it.id } }

    val catalogDirs by remember(database) { database.catalogDao().observeAll() }
      .collectAsState(initial = emptyList())
    val indexedMedia by remember(database) { database.shortsIndexDao().observeAllMedia() }
      .collectAsState(initial = emptyList())

    var query by rememberSaveable { mutableStateOf("") }
    var scopeFilter by rememberSaveable { mutableStateOf(GlobalSearchScope.ALL) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
      runCatching { focusRequester.requestFocus() }
    }

    val trimmed = query.trim()

    val matchedFolders = remember(catalogDirs, connectionMap, trimmed, scopeFilter) {
      if (trimmed.isEmpty() || (scopeFilter != GlobalSearchScope.ALL && scopeFilter != GlobalSearchScope.FOLDERS)) {
        emptyList()
      } else {
        catalogDirs
          .filter {
            it.availability == CatalogAvailability.AVAILABLE &&
              it.serverId in connectionMap &&
              (it.displayName.contains(trimmed, ignoreCase = true) || it.path.contains(trimmed, ignoreCase = true))
          }
          .take(60)
      }
    }

    val matchedVideos = remember(indexedMedia, connectionMap, trimmed, scopeFilter) {
      if (trimmed.isEmpty() || (scopeFilter != GlobalSearchScope.ALL && scopeFilter != GlobalSearchScope.VIDEOS)) {
        emptyList()
      } else {
        indexedMedia
          .asSequence()
          .filter {
            it.serverId in connectionMap &&
              !MediaKinds.isImage(it.name) &&
              (it.name.contains(trimmed, ignoreCase = true) || it.path.contains(trimmed, ignoreCase = true))
          }
          .distinctBy { it.serverId to it.path }
          .take(80)
          .toList()
      }
    }

    val matchedImages = remember(indexedMedia, connectionMap, trimmed, scopeFilter) {
      if (trimmed.isEmpty() || (scopeFilter != GlobalSearchScope.ALL && scopeFilter != GlobalSearchScope.IMAGES)) {
        emptyList()
      } else {
        indexedMedia
          .asSequence()
          .filter {
            it.serverId in connectionMap &&
              MediaKinds.isImage(it.name) &&
              (it.name.contains(trimmed, ignoreCase = true) || it.path.contains(trimmed, ignoreCase = true))
          }
          .distinctBy { it.serverId to it.path }
          .take(80)
          .toList()
      }
    }

    val totalIndexed = catalogDirs.size + indexedMedia.size

    xyz.mpv.rex.ui.theme.KangAmbientBackdropContainer {
      Scaffold(
        containerColor = Color.Transparent,
        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
        topBar = {
          TopAppBar(
            title = { Text("全局搜索", fontWeight = FontWeight.Bold) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            navigationIcon = {
              Box(
                modifier = Modifier
                  .padding(start = 10.dp, end = 6.dp)
                  .size(40.dp)
                  .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome)
                  .kangJellyClickable(targetScale = 0.90f) { backstack.navigateBack() },
                contentAlignment = Alignment.Center,
              ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", modifier = Modifier.size(20.dp))
              }
            },
          )
        },
      ) { padding ->
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(padding),
        ) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 4.dp)
              .kangGlass(CircleShape, emphasized = true, tier = KangGlassTier.Chrome),
          ) {
            OutlinedTextField(
              value = query,
              onValueChange = { query = it },
              placeholder = { Text("搜索 NAS 中的视频、图片或文件夹…") },
              leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
              trailingIcon = {
                if (query.isNotEmpty()) {
                  IconButton(onClick = { query = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = "清空")
                  }
                }
              },
              singleLine = true,
              shape = CircleShape,
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
              ),
              modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            )
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            GlobalSearchScope.entries.forEach { scope ->
              val selected = scopeFilter == scope
              KangLiquidButton(
                onClick = { scopeFilter = scope },
                tint = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified,
                height = 36.dp,
              ) {
                Text(
                  text = scope.label,
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                  color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }

          if (trimmed.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  Icons.Filled.Search,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                  modifier = Modifier.size(44.dp),
                )
                Text(
                  if (totalIndexed > 0) "已索引 ${catalogDirs.size} 个目录、${indexedMedia.size} 个媒体文件"
                  else "尚未建立媒体索引",
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                )
                Text(
                  if (totalIndexed > 0) "输入关键词即可跨目录直达视频、图片和文件夹"
                  else "先在首页或收藏页扫描一次服务器目录，即可全库秒搜",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else if (matchedFolders.isEmpty() && matchedVideos.isEmpty() && matchedImages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
              Text(
                "未找到与「$trimmed」匹配的内容",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            val imageDeck = remember(matchedImages) {
              matchedImages.map { KangImageItem(it.serverId, it.path) }
            }
            LazyColumn(
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              if (matchedFolders.isNotEmpty()) {
                item(key = "hdr_folders") {
                  Text(
                    "文件夹 (${matchedFolders.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                  )
                }
                items(matchedFolders, key = { "dir:${it.id}" }) { dir ->
                  val server = connectionMap[dir.serverId]
                  Box(
                    Modifier
                      .fillMaxWidth()
                      .kangGlass(RoundedCornerShape(20.dp))
                      .clickable(enabled = server != null, role = Role.Button) {
                        server?.let { backstack.add(NetworkBrowserScreen(it.id, it.name, dir.path)) }
                      },
                  ) {
                    ListItem(
                      leadingContent = {
                        Box(
                          Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)),
                          contentAlignment = Alignment.Center,
                        ) {
                          Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                      },
                      headlineContent = { Text(dir.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                      supportingContent = { Text("${server?.name.orEmpty()} · ${dir.path}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                      colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                  }
                }
              }

              if (matchedVideos.isNotEmpty()) {
                item(key = "hdr_videos") {
                  Text(
                    "视频 (${matchedVideos.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp, top = 8.dp),
                  )
                }
                items(matchedVideos, key = { "vid:${it.serverId}:${it.path}" }) { vid ->
                  val server = connectionMap[vid.serverId]
                  val uri = SmbMediaReference(vid.serverId, vid.path).toUri().toString()
                  Box(
                    Modifier
                      .fillMaxWidth()
                      .kangGlass(RoundedCornerShape(20.dp))
                      .clickable(role = Role.Button) {
                        MediaUtils.playFile(uri, context, "global_search")
                      },
                  ) {
                    ListItem(
                      leadingContent = {
                        Box(
                          Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)),
                          contentAlignment = Alignment.Center,
                        ) {
                          Icon(Icons.Default.Movie, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                        }
                      },
                      headlineContent = { Text(vid.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                      supportingContent = { Text("${server?.name.orEmpty()} · ${vid.path.substringBeforeLast('/', "/")}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                      trailingContent = { Icon(Icons.Default.PlayArrow, contentDescription = "播放", tint = MaterialTheme.colorScheme.primary) },
                      colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                  }
                }
              }

              if (matchedImages.isNotEmpty()) {
                item(key = "hdr_images") {
                  Text(
                    "图片 (${matchedImages.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 6.dp, top = 8.dp),
                  )
                }
                items(matchedImages, key = { "img:${it.serverId}:${it.path}" }) { img ->
                  val server = connectionMap[img.serverId]
                  val idx = matchedImages.indexOfFirst { it.serverId == img.serverId && it.path == img.path }
                  Box(
                    Modifier
                      .fillMaxWidth()
                      .kangGlass(RoundedCornerShape(20.dp))
                      .clickable(role = Role.Button) {
                        if (idx >= 0) backstack.openImageDeck(imageDeck, idx)
                      },
                  ) {
                    ListItem(
                      leadingContent = {
                        if (server != null) {
                          RemoteImage(
                            connection = server,
                            path = img.path,
                            repository = repository,
                            target = 256,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                              .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            lastModified = img.lastModified,
                            thumbnail = true,
                          )
                        } else {
                          Icon(Icons.Default.Image, contentDescription = null)
                        }
                      },
                      headlineContent = { Text(img.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium) },
                      supportingContent = { Text("${server?.name.orEmpty()} · ${img.path.substringBeforeLast('/', "/")}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                      colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
