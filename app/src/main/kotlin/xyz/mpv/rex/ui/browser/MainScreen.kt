package xyz.mpv.rex.ui.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import xyz.mpv.rex.ui.theme.LocalKangGlassMode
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

    // Intercept back button when on Shorts tab to return to Home or previous tab
    val shortsIdx = visibleTabs.indexOfFirst { it.id == "shorts" }
    val homeIdx = visibleTabs.indexOfFirst { it.id == "home" }
    androidx.activity.compose.BackHandler(enabled = shortsIdx != -1 && selectedTab == shortsIdx) {
      val targetTab = when {
        previousTab != shortsIdx && previousTab in visibleTabs.indices -> previousTab
        homeIdx != -1 -> homeIdx
        else -> visibleTabs.indices.firstOrNull { it != shortsIdx } ?: 0
      }
      selectedTab = targetTab
    }

    // Shared state (across the app) collected reactively via StateFlow
    val hideNavigationBar by _shouldHideNavigationBar.collectAsState()
    val glassEnabled = LocalKangGlassMode.current != KangGlassMode.Off
    val navigationBackdrop = rememberKangBackdrop()
    val isShortsTab = shortsIdx != -1 && selectedTab == shortsIdx
    // The native video surface already has its own presentation path.
    val frostNavigation = glassEnabled && !hideNavigationBar && !isShortsTab && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    // Force light-on-dark system bar icons on the immersive black Shorts tab, and restore on leave.
    val view = LocalView.current
    val themeIsLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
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
              targetValue = if (isShortsTab) Color.White.copy(alpha = 0.56f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
              animationSpec = tween(200),
              label = "navInactiveTint",
            )
            Box(Modifier.fillMaxWidth().then(barFrame), contentAlignment = Alignment.Center) {
              val dockContent: @Composable () -> Unit = {
                BoxWithConstraints(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 8.dp),
                ) {
                  val count = visibleTabs.size.coerceAtLeast(1)
                  val slotWidth = maxWidth / count
                  val indicatorWidth = 20.dp
                  val indicatorOffset by animateDpAsState(
                    targetValue = slotWidth * selectedTab + (slotWidth - indicatorWidth) / 2f,
                    animationSpec = spring(
                      dampingRatio = 0.80f,
                      stiffness = Spring.StiffnessMedium,
                    ),
                    label = "navIndicatorOffset",
                  )
                  Box(
                    modifier = Modifier
                      .align(Alignment.BottomStart)
                      .offset(x = indicatorOffset, y = (-5).dp)
                      .width(indicatorWidth)
                      .height(3.dp)
                      .background(activeAccent, CircleShape),
                  )
                  Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    visibleTabs.forEachIndexed { index, tab ->
                      val isSelected = selectedTab == index
                      val interactionSource = remember { MutableInteractionSource() }
                      val pressed by interactionSource.collectIsPressedAsState()
                      val tint by animateColorAsState(
                        targetValue = if (isSelected) activeAccent else inactiveTint,
                        animationSpec = tween(durationMillis = 180),
                        label = "navTabTint",
                      )
                      val scale by animateFloatAsState(
                        targetValue = when {
                          pressed -> 0.90f
                          isSelected -> 1.07f
                          else -> 1f
                        },
                        animationSpec = spring(
                          dampingRatio = Spring.DampingRatioMediumBouncy,
                          stiffness = Spring.StiffnessMedium,
                        ),
                        label = "navTabScale",
                      )
                      val lift by animateDpAsState(
                        targetValue = if (isSelected) (-1).dp else 0.dp,
                        animationSpec = spring(stiffness = Spring.StiffnessMedium),
                        label = "navTabLift",
                      )
                      Column(
                        modifier = Modifier
                          .weight(1f)
                          .fillMaxHeight()
                          .semantics { selected = isSelected }
                          .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Tab,
                          ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (selectedTab == index) {
                              _scrollToTopRequest.tryEmit(tab.id)
                            } else {
                              selectedTab = index
                            }
                          }
                          .padding(bottom = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                      ) {
                        Icon(
                          imageVector = tab.icon,
                          contentDescription = null,
                          tint = tint,
                          modifier = Modifier
                            .size(22.dp)
                            .offset(y = lift)
                            .graphicsLayer {
                              scaleX = scale
                              scaleY = scale
                            },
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
              if (glassEnabled) {
                Box(
                  modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .kangGlass(
                      shape = RoundedCornerShape(30.dp),
                      base = if (isShortsTab) Color(0xFF141418) else MaterialTheme.colorScheme.surfaceContainer,
                      backdrop = navigationBackdrop.takeIf { frostNavigation },
                      darkSurface = isShortsTab,
                    ),
                ) {
                  dockContent()
                }
              } else {
                Surface(
                  modifier = Modifier.fillMaxWidth(),
                  color = if (isShortsTab) Color(0xFF101014) else MaterialTheme.colorScheme.surfaceContainer,
                  tonalElevation = if (isShortsTab) 0.dp else 2.dp,
                ) {
                  Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                    Box(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                      dockContent()
                    }
                  }
                }
              }
            }
          }
        }
    ) { _ ->
      val recordBackdrop = if (frostNavigation) Modifier.recordKangBackdrop(navigationBackdrop) else Modifier
      val rootBg = if (isShortsTab) Modifier.background(Color.Black) else Modifier.kangAmbientBackground()
      Box(modifier = Modifier.fillMaxSize().then(recordBackdrop).then(rootBg)) {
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

// CompositionLocal for navigation bar height
val LocalNavigationBarHeight = compositionLocalOf { 0.dp }

private data class VisibleTab(
  val id: String,
  val label: String,
  val icon: androidx.compose.ui.graphics.vector.ImageVector,
  val content: @Composable () -> Unit
)
