package xyz.mpv.rex.ui.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.browser.networkstreaming.NetworkStreamingScreen
import xyz.mpv.rex.ui.browser.recentlyplayed.RecentlyPlayedScreen
import xyz.mpv.rex.ui.browser.selection.SelectionManager
import xyz.mpv.rex.kang.ui.KangCatalogScreen
import xyz.mpv.rex.kang.ui.KangSettingsScreen
import xyz.mpv.rex.kang.ui.KangShortsScreen
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerDefaults
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerStateManager
import xyz.mpv.rex.ui.theme.KangGlassMode
import xyz.mpv.rex.ui.theme.KangLiquidBottomTab
import xyz.mpv.rex.ui.theme.KangLiquidBottomTabs
import xyz.mpv.rex.ui.theme.LocalKangChromeBackdrop
import xyz.mpv.rex.ui.theme.LocalKangGlassMode
import xyz.mpv.rex.ui.theme.LocalKangLayerBackdrop
import xyz.mpv.rex.ui.theme.kangAmbientBackground
import xyz.mpv.rex.ui.theme.kangGlass
import xyz.mpv.rex.ui.theme.recordKangBackdrop
import xyz.mpv.rex.ui.theme.rememberKangBackdrop
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject

@Serializable
object MainScreen : Screen {
  // Use a companion object to store state more persistently
  private var persistentSelectedTab: Int = 0
  private var persistentPreviousTab: Int = 0
  
  private val _tabRequest = MutableSharedFlow<Int>(extraBufferCapacity = 1)
  val tabRequest = _tabRequest.asSharedFlow()

  private val _scrollToTopRequest = MutableSharedFlow<String>(extraBufferCapacity = 1)
  val scrollToTopRequest = _scrollToTopRequest.asSharedFlow()

  fun requestTab(tab: Int) {
    _tabRequest.tryEmit(tab)
  }

  fun requestSettings() = requestTab(3)

  fun requestShorts() = requestTab(4)
  
  fun requestPreviousTab() {
    _tabRequest.tryEmit(persistentPreviousTab)
  }

  // Shared state that can be updated by FileSystemBrowserScreen
  private val _isInSelectionModeShared = MutableStateFlow(false)
  val isInSelectionModeShared = _isInSelectionModeShared.asStateFlow()
  
  private val _shouldHideNavigationBar = MutableStateFlow(false)
  val shouldHideNavigationBar = _shouldHideNavigationBar.asStateFlow()
  
  private val _isBrowserBottomBarVisible = MutableStateFlow(false)
  val isBrowserBottomBarVisible = _isBrowserBottomBarVisible.asStateFlow()
  
  private val _sharedVideoSelectionManager = MutableStateFlow<Any?>(null)
  val sharedVideoSelectionManager = _sharedVideoSelectionManager.asStateFlow()
  
  // Check if the selection contains only videos and update navigation bar visibility accordingly
  private val _onlyVideosSelected = MutableStateFlow(false)
  val onlyVideosSelected = _onlyVideosSelected.asStateFlow()
  
  // Track when permission denied screen is showing to hide FAB
  private val _isPermissionDenied = MutableStateFlow(false)
  val isPermissionDenied = _isPermissionDenied.asStateFlow()

  private val _isShortsTabActive = MutableStateFlow(false)
  val isShortsTabActive = _isShortsTabActive.asStateFlow()
  
  /**
   * Update selection state and navigation bar visibility
   * This method should be called whenever selection changes
   */
  fun updateSelectionState(
    isInSelectionMode: Boolean,
    isOnlyVideosSelected: Boolean,
    selectionManager: Any?
  ) {
    _isInSelectionModeShared.value = isInSelectionMode
    _onlyVideosSelected.value = isOnlyVideosSelected
    _sharedVideoSelectionManager.value = selectionManager
    
    // Only hide navigation bar when videos are selected AND in selection mode
    // This fixes the issue where bottom bar disappears when only videos are selected
    _shouldHideNavigationBar.value = isInSelectionMode && isOnlyVideosSelected
  }
  
  /**
   * Update permission state to control FAB visibility
   */
  fun updatePermissionState(isDenied: Boolean) {
    _isPermissionDenied.value = isDenied
  }

  /**
   * Get current permission denied state
   */
  fun getPermissionDeniedState(): Boolean = _isPermissionDenied.value

  /**
   * Update bottom navigation bar visibility based on floating bottom bar state
   */
  fun updateBottomBarVisibility(shouldShow: Boolean) {
    // Hide bottom navigation when floating bottom bar is visible
    _shouldHideNavigationBar.value = !shouldShow
  }

  @Composable
  @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
  override fun Content() {
    var selectedTab by remember {
      mutableIntStateOf(persistentSelectedTab)
    }
    
    var previousTab by remember {
      mutableIntStateOf(persistentPreviousTab)
    }

    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val miniPlayerStateManager = koinInject<MiniPlayerStateManager>()
    val miniPlayerState by miniPlayerStateManager.state.collectAsState()

    val visibleTabs = remember {
      listOf(
        VisibleTab("home", "首页", Icons.Filled.Home) { NetworkStreamingScreen.Content() },
        VisibleTab("history", "历史", Icons.Filled.History) { RecentlyPlayedScreen.Content() },
        VisibleTab("favorites", "收藏", Icons.Filled.Favorite) { KangCatalogScreen() },
        VisibleTab("settings", "设置", Icons.Filled.Settings) { KangSettingsScreen() },
        VisibleTab("shorts", "shorts", Icons.Outlined.VideoLibrary) { KangShortsScreen() },
      )
    }

    // Ensure selectedTab is always clamped within active tabs range
    LaunchedEffect(visibleTabs) {
      if (selectedTab >= visibleTabs.size) {
        selectedTab = 0
      }
    }

    // Back gesture behavior:
    // - On any non-Home tab (History / Favorites / Settings / Shorts), a single back swipe jumps straight back to Home.
    // - On Home, require two back swipes within 2 seconds to exit the app, preventing accidental exits.
    val shortsIdx = visibleTabs.indexOfFirst { it.id == "shorts" }
    val homeIdx = visibleTabs.indexOfFirst { it.id == "home" }.coerceAtLeast(0)
    val context = LocalContext.current
    val backstack = xyz.mpv.rex.ui.utils.LocalBackStack.current
    var lastExitSwipeMs by remember { mutableLongStateOf(0L) }
    val isAtMainRoot = backstack.lastOrNull() == MainScreen
    androidx.activity.compose.BackHandler(enabled = isAtMainRoot) {
      if (selectedTab != homeIdx) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        lastExitSwipeMs = 0L
        selectedTab = homeIdx
      } else {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastExitSwipeMs <= 2_000L) {
          lastExitSwipeMs = 0L
          (context as? Activity)?.finish()
        } else {
          lastExitSwipeMs = now
          haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          Toast.makeText(context, "再滑一次退出应用", Toast.LENGTH_SHORT).show()
        }
      }
    }

    // Shared state (across the app) collected reactively via StateFlow
    val hideNavigationBar by _shouldHideNavigationBar.collectAsState()
    val glassEnabled = LocalKangGlassMode.current != KangGlassMode.Off
    val ambientBackdrop = rememberKangBackdrop()
    val navigationBackdrop = rememberKangBackdrop()
    val isShortsTab = shortsIdx != -1 && selectedTab == shortsIdx
    // Enable live Kyant0 AGSL Liquid Glass refraction on the floating dock (on Shorts keep dark glass without capturing native SurfaceView).
    val frostNavigation = glassEnabled && !hideNavigationBar && !isShortsTab && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    // Force light-on-dark system bar icons on the immersive black Shorts tab, and restore on leave.
    val view = LocalView.current
    val themeIsLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    DisposableEffect(isShortsTab) {
      _isShortsTabActive.value = isShortsTab
      onDispose {
        if (isShortsTab) _isShortsTabActive.value = false
      }
    }
    DisposableEffect(isShortsTab, themeIsLight, view) {
      val window = (view.context as? Activity)?.window
      if (window != null) {
        val controller = WindowCompat.getInsetsController(window, view)
        val wantLightBars = !isShortsTab && themeIsLight
        controller.isAppearanceLightStatusBars = wantLightBars
        controller.isAppearanceLightNavigationBars = wantLightBars
      }
      onDispose {
        if (isShortsTab && window != null) {
          val controller = WindowCompat.getInsetsController(window, view)
          controller.isAppearanceLightStatusBars = themeIsLight
          controller.isAppearanceLightNavigationBars = themeIsLight
        }
      }
    }

    // Update persistent state whenever tab changes
    LaunchedEffect(selectedTab) {
      if (selectedTab != persistentSelectedTab) {
        previousTab = persistentSelectedTab
        persistentPreviousTab = previousTab
      }
      android.util.Log.d("MainScreen", "selectedTab changed to: $selectedTab (was ${persistentSelectedTab}), previousTab is $previousTab")
      persistentSelectedTab = selectedTab
    }

    // Handle tab requests from other screens
    LaunchedEffect(Unit) {
      tabRequest.collect { tab ->
        selectedTab = tab
      }
    }

    // Scaffold with bottom navigation bar
    Scaffold(
      modifier = Modifier.fillMaxSize().then(if (isShortsTab) Modifier.background(Color.Black) else Modifier),
      containerColor = if (isShortsTab) Color.Black else Color.Transparent,
      contentColor = if (isShortsTab) Color.White else MaterialTheme.colorScheme.onBackground,
      bottomBar = {
        // Animated bottom navigation bar with slide animations
        AnimatedVisibility(
            visible = !hideNavigationBar,
            enter = slideInVertically(
              animationSpec = tween(durationMillis = 300),
              initialOffsetY = { fullHeight -> fullHeight }
            ),
            exit = slideOutVertically(
              animationSpec = tween(durationMillis = 300),
              targetOffsetY = { fullHeight -> fullHeight }
            )
          ) {
            val barFrame = if (glassEnabled) {
              Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            } else Modifier
            val activeAccent by animateColorAsState(
              targetValue = if (isShortsTab) Color.White else MaterialTheme.colorScheme.primary,
              animationSpec = tween(200),
              label = "navActiveAccent",
            )
            val inactiveTint by animateColorAsState(
              targetValue = if (isShortsTab) Color.White.copy(alpha = 0.62f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
              animationSpec = tween(200),
              label = "navInactiveTint",
            )
            Box(Modifier.fillMaxWidth().then(barFrame), contentAlignment = Alignment.Center) {
              if (glassEnabled) {
                KangLiquidBottomTabs(
                  selectedTabIndex = { selectedTab },
                  onTabSelected = { index ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (selectedTab == index) {
                      _scrollToTopRequest.tryEmit(visibleTabs[index].id)
                    } else {
                      selectedTab = index
                    }
                  },
                  tabsCount = visibleTabs.size,
                  backdrop = navigationBackdrop.layer.takeIf { frostNavigation },
                  darkOverride = isShortsTab,
                  modifier = Modifier
                    .widthIn(max = 540.dp)
                    .fillMaxWidth(),
                ) {
                  visibleTabs.forEachIndexed { index, tab ->
                    val isSelected = selectedTab == index
                    val tint by animateColorAsState(
                      targetValue = if (isSelected) activeAccent else inactiveTint,
                      animationSpec = tween(durationMillis = 160),
                      label = "navLiquidTabTint",
                    )
                    KangLiquidBottomTab(
                      onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (selectedTab == index) {
                          _scrollToTopRequest.tryEmit(tab.id)
                        } else {
                          selectedTab = index
                        }
                      },
                      modifier = Modifier.semantics { selected = isSelected },
                    ) {
                      Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                      )
                      Text(
                        text = tab.label,
                        color = tint,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                }
              } else {
                Surface(
                  modifier = Modifier.fillMaxWidth(),
                  color = if (isShortsTab) Color(0xFF101014) else MaterialTheme.colorScheme.surfaceContainer,
                  tonalElevation = if (isShortsTab) 0.dp else 2.dp,
                ) {
                  Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                    Row(
                      modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .height(62.dp)
                        .padding(horizontal = 6.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      visibleTabs.forEachIndexed { index, tab ->
                        val isSelected = selectedTab == index
                        val tint = if (isSelected) activeAccent else inactiveTint
                        Column(
                          modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics { selected = isSelected }
                            .clickable(
                              interactionSource = remember { MutableInteractionSource() },
                              indication = null,
                              role = Role.Tab,
                            ) {
                              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                              if (selectedTab == index) {
                                _scrollToTopRequest.tryEmit(tab.id)
                              } else {
                                selectedTab = index
                              }
                            },
                          horizontalAlignment = Alignment.CenterHorizontally,
                          verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                        ) {
                          Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(21.dp),
                          )
                          Text(
                            text = tab.label,
                            color = tint,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
    ) { _ ->
      val recordDockBackdrop = if (frostNavigation) Modifier.recordKangBackdrop(navigationBackdrop) else Modifier
      val rootBg = if (isShortsTab) Modifier.background(Color.Black) else Modifier.kangAmbientBackground()
      Box(modifier = Modifier.fillMaxSize().then(recordDockBackdrop)) {
        // Non-recursive sibling ambient aurora backdrop recorded for ALL scrolling cards on every tab!
        Box(
          modifier = Modifier
            .fillMaxSize()
            .recordKangBackdrop(ambientBackdrop)
            .then(rootBg),
        )
        CompositionLocalProvider(
          LocalKangLayerBackdrop provides ambientBackdrop.layer.takeUnless { isShortsTab },
          LocalKangChromeBackdrop provides ambientBackdrop.layer.takeUnless { isShortsTab },
        ) {
          AnimatedContent(
          targetState = selectedTab,
          transitionSpec = {
            val slideDistance = with(density) { 48.dp.roundToPx() }
            val animationDuration = 250
            
            if (targetState > initialState) {
              (slideInHorizontally(
                animationSpec = tween(
                  durationMillis = animationDuration,
                  easing = FastOutSlowInEasing
                ),
                initialOffsetX = { slideDistance }
              ) + fadeIn(
                animationSpec = tween(
                  durationMillis = animationDuration,
                  easing = FastOutSlowInEasing
                )
              )) togetherWith (slideOutHorizontally(
                animationSpec = tween(
                  durationMillis = animationDuration,
                  easing = FastOutSlowInEasing
                ),
                targetOffsetX = { -slideDistance }
              ) + fadeOut(
                animationSpec = tween(
                  durationMillis = animationDuration / 2,
                  easing = FastOutSlowInEasing
                )
              ))
            } else {
              (slideInHorizontally(
                animationSpec = tween(
                  durationMillis = animationDuration,
                  easing = FastOutSlowInEasing
                ),
                initialOffsetX = { -slideDistance }
              ) + fadeIn(
                animationSpec = tween(
                  durationMillis = animationDuration,
                  easing = FastOutSlowInEasing
                )
              )) togetherWith (slideOutHorizontally(
                animationSpec = tween(
                  durationMillis = animationDuration,
                  easing = FastOutSlowInEasing
                ),
                targetOffsetX = { slideDistance }
              ) + fadeOut(
                animationSpec = tween(
                  durationMillis = animationDuration / 2,
                  easing = FastOutSlowInEasing
                )
              ))
            }
          },
          label = "tab_animation"
        ) { targetTab ->
          val isNavBarVisible = !hideNavigationBar
          
          val navBarHeight = if (!isNavBarVisible) 0.dp else if (glassEnabled) 76.dp else 62.dp
          val miniPlayerHeight = if (miniPlayerState.isPlaybackActive) MiniPlayerDefaults.CompactHeight else 0.dp
          val totalBottomPadding = navBarHeight + miniPlayerHeight
          
          CompositionLocalProvider(
            LocalNavigationBarHeight provides totalBottomPadding
          ) {
            if (targetTab in visibleTabs.indices && (targetTab != shortsIdx || targetTab == selectedTab)) {
              visibleTabs[targetTab].content()
            }
          }
        }
        }
      }
    }

  }
}

// CompositionLocal for navigation bar height
val LocalNavigationBarHeight = compositionLocalOf { 0.dp }

private data class VisibleTab(
  val id: String,
  val label: String,
  val icon: androidx.compose.ui.graphics.vector.ImageVector,
  val content: @Composable () -> Unit
)
