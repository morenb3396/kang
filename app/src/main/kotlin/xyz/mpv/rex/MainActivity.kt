package xyz.mpv.rex

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.PrivacyPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.utils.update.UpdateDialog
import xyz.mpv.rex.utils.update.UpdateManager
import xyz.mpv.rex.utils.update.UpdateViewModel
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.ui.theme.DarkMode
import xyz.mpv.rex.ui.theme.MpvexTheme
import xyz.mpv.rex.ui.theme.recordKangBackdrop
import xyz.mpv.rex.ui.theme.rememberKangBackdrop
import xyz.mpv.rex.kang.recording.FlightClockOverlay
import xyz.mpv.rex.kang.sync.KangSmbSyncHost
import xyz.mpv.rex.kang.update.KangUpdateHost
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import xyz.mpv.rex.utils.permission.PermissionUtils
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayer
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerDefaults
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerStateManager
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.welcome.WelcomeScreen
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.ui.theme.kangAmbientBackground
import xyz.mpv.rex.ui.theme.kangGlass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import androidx.compose.runtime.staticCompositionLocalOf

val LocalUpdateViewModel = staticCompositionLocalOf<UpdateViewModel?> { null }

/**
 * Main entry point for the application
 */
class MainActivity : FragmentActivity() {
  private val appearancePreferences by inject<AppearancePreferences>()
  private val networkRepository by inject<NetworkRepository>()
  private val miniPlayerStateManager by inject<MiniPlayerStateManager>()
  private val privacyPreferences by inject<PrivacyPreferences>()
  private val flightRecording by inject<xyz.mpv.rex.kang.recording.FlightRecording>()
  private val bossKeyDetector = xyz.mpv.rex.kang.player.KangBossKeyDetector()
  private val privacyCurtain by lazy(LazyThreadSafetyMode.NONE) {
    xyz.mpv.rex.kang.ui.KangPrivacyCurtain(this)
  }
  private val privacyUnlocked = MutableStateFlow(false)
  private val privacyAuthHint = MutableStateFlow<String?>(null)
  private val privacyDeviceAuthUnavailable = MutableStateFlow(false)
  private var isAuthenticating = false
  private var autoPromptSuppressed = false
  private var resetSuppressOnNextStart = false
  private var promptSessionId = 0
  private var pendingAuthRunnable: Runnable? = null
  private val appBackgroundListener: () -> Unit = {
    cancelPendingPrivacyAuth()
    if (privacyPreferences.biometricLock.get()) {
      privacyUnlocked.value = false
      if (!isAuthenticating) {
        autoPromptSuppressed = false
        resetSuppressOnNextStart = true
        privacyAuthHint.value = null
      }
    }
  }
  
  // Create a coroutine scope tied to the activity lifecycle
  private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  // Register the ActivityResultLauncher at class level
  private val mediaAccessLauncher = registerForActivityResult(
    ActivityResultContracts.StartIntentSenderForResult()
  ) { result ->
    PermissionUtils.handleMediaAccessResult(result.resultCode)
  }

  override fun attachBaseContext(newBase: android.content.Context) {
    super.attachBaseContext(xyz.mpv.rex.utils.locale.LocaleHelper.wrapContext(newBase))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    applyPrivacyWindowFlags(privacyPreferences.enabled.get())
    AppBackgroundListeners.register(appBackgroundListener)
    
    PermissionUtils.setMediaAccessLauncher(mediaAccessLauncher)

    // Register proxy lifecycle observer for network streaming
    lifecycle.addObserver(xyz.mpv.rex.ui.browser.networkstreaming.proxy.ProxyLifecycleObserver())

    setContent {
      // Set up theme and edge-to-edge display
      val dark by appearancePreferences.darkMode.collectAsState()
      val isSystemInDarkTheme = isSystemInDarkTheme()
      val isDarkMode = dark == DarkMode.Dark || (dark == DarkMode.System && isSystemInDarkTheme)
      val privacyEnabled by privacyPreferences.enabled.collectAsState()
      val biometricLock by privacyPreferences.biometricLock.collectAsState()
      val unlocked by privacyUnlocked.collectAsState()
      val authHint by privacyAuthHint.collectAsState()
      val deviceAuthUnavailable by privacyDeviceAuthUnavailable.collectAsState()
      LaunchedEffect(privacyEnabled) {
        applyPrivacyWindowFlags(privacyEnabled)
      }
      enableEdgeToEdge(
        SystemBarStyle.auto(
          lightScrim = Color.Transparent.toArgb(),
          darkScrim = Color.Transparent.toArgb(),
        ) { isDarkMode },
      )

      // Auto-connect to saved network connections
      LaunchedEffect(Unit) {
        autoConnectToNetworks()
      }

      MpvexTheme {
        Surface(
          color = Color.Transparent,
          contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
          if (biometricLock && !unlocked) {
            xyz.mpv.rex.ui.theme.KangAmbientBackdropContainer {
              Box(
                Modifier
                  .fillMaxSize()
                  .padding(24.dp),
                contentAlignment = Alignment.Center,
              ) {
                Column(
                  modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .kangGlass(
                      RoundedCornerShape(32.dp),
                      emphasized = true,
                      tier = xyz.mpv.rex.ui.theme.KangGlassTier.Chrome,
                    )
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  Box(
                    modifier = Modifier
                      .size(56.dp)
                      .clip(CircleShape)
                      .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)),
                    contentAlignment = Alignment.Center,
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Lock,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onPrimaryContainer,
                      modifier = Modifier.size(26.dp),
                    )
                  }
                  Text(
                    text = "kang 已锁定",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = authHint ?: "请验证设备身份后继续访问",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                  )
                  xyz.mpv.rex.ui.theme.KangLiquidButton(
                    onClick = { authenticatePrivacyLock(force = true) },
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(top = 6.dp),
                    height = 48.dp,
                  ) {
                    Text("点击验证解锁", fontWeight = FontWeight.SemiBold, color = Color.White)
                  }
                  if (deviceAuthUnavailable) {
                    TextButton(
                      onClick = {
                        privacyPreferences.biometricLock.set(false)
                        privacyDeviceAuthUnavailable.value = false
                        privacyAuthHint.value = null
                        privacyUnlocked.value = true
                      },
                    ) {
                      Text("设备无锁屏密码，关闭锁定并进入")
                    }
                  }
                }
              }
            }
          } else {
            val isShortsTabActive by MainScreen.isShortsTabActive.collectAsState()
            val rootAmbientBackdrop = rememberKangBackdrop()
            val rootOverlayBackdrop = rememberKangBackdrop()
            Box(Modifier.fillMaxSize()) {
              Box(
                Modifier
                  .fillMaxSize()
                  .then(
                    if (!isShortsTabActive) {
                      Modifier.recordKangBackdrop(rootOverlayBackdrop)
                    } else {
                      Modifier
                    },
                  ),
              ) {
                // Global root luminous iOS 26 aurora backdrop so EVERY route in Navigator()
                // (SMB browser, Flight records, Search, Settings & all sub-screens) gets live
                // Kyant0 AGSL optical refraction automatically.
                Box(
                  Modifier
                    .fillMaxSize()
                    .recordKangBackdrop(rootAmbientBackdrop)
                    .then(
                      if (isShortsTabActive) Modifier.background(Color.Black)
                      else Modifier.kangAmbientBackground(),
                    ),
                )
                CompositionLocalProvider(
                  xyz.mpv.rex.ui.theme.LocalKangLayerBackdrop provides rootAmbientBackdrop.layer.takeUnless { isShortsTabActive },
                  xyz.mpv.rex.ui.theme.LocalKangChromeBackdrop provides rootAmbientBackdrop.layer.takeUnless { isShortsTabActive },
                ) {
                  Navigator()
                }
              }
              CompositionLocalProvider(
                xyz.mpv.rex.ui.theme.LocalKangLayerBackdrop provides rootOverlayBackdrop.layer.takeUnless { isShortsTabActive },
                xyz.mpv.rex.ui.theme.LocalKangChromeBackdrop provides rootOverlayBackdrop.layer.takeUnless { isShortsTabActive },
              ) {
                FlightClockOverlay(showIdleTakeoff = isShortsTabActive)
              }
              xyz.mpv.rex.kang.recording.FlightLiveUpdateHost()
              KangUpdateHost()
              KangSmbSyncHost()
            }
          }
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    if (!privacyPreferences.biometricLock.get()) {
      privacyUnlocked.value = true
      privacyAuthHint.value = null
      autoPromptSuppressed = false
      resetSuppressOnNextStart = false
    } else if (resetSuppressOnNextStart) {
      resetSuppressOnNextStart = false
      autoPromptSuppressed = false
      isAuthenticating = false
      privacyAuthHint.value = null
    }
  }

  private fun applyPrivacyWindowFlags(enabled: Boolean) {
    privacyCurtain.prepareWindowForRecentsPrivacy(enabled)
    if (!enabled) {
      privacyCurtain.hide()
    }
  }

  override fun onResume() {
    super.onResume()
    privacyCurtain.syncRecentsPrivacyPolicy(privacyPreferences.enabled.get())
    privacyCurtain.hide()
    schedulePrivacyAuthIfNeeded()
  }

  override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
    super.onTopResumedActivityChanged(isTopResumedActivity)
    if (isTopResumedActivity) {
      privacyCurtain.hide()
    } else if (privacyPreferences.enabled.get() && !isAuthenticating) {
      privacyCurtain.show()
    }
  }

  override fun onUserLeaveHint() {
    super.onUserLeaveHint()
    if (privacyPreferences.enabled.get() && !isAuthenticating) {
      privacyCurtain.show()
    }
  }

  override fun onPause() {
    if (privacyPreferences.enabled.get() && !isAuthenticating) {
      privacyCurtain.show()
    }
    super.onPause()
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    privacyCurtain.onWindowFocusChanged(
      hasFocus = hasFocus,
      privacyEnabled = privacyPreferences.enabled.get(),
      suppress = isAuthenticating,
    )
    if (hasFocus) {
      schedulePrivacyAuthIfNeeded()
    }
  }

  override fun onStop() {
    cancelPendingPrivacyAuth()
    super.onStop()
  }

  override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
    if (privacyPreferences.volumeDownBossKey.get()) {
      when (event.action) {
        android.view.KeyEvent.ACTION_DOWN -> {
          if (bossKeyDetector.onKeyDown(event.keyCode, event.repeatCount)) {
            xyz.mpv.rex.kang.player.KangAudioSafety.executeEmergencyBossKey(
              activity = this,
              onImmediatePauseAndMute = {
                runCatching {
                  `is`.xyz.mpv.MPVLib.setPropertyBoolean("mute", true)
                  `is`.xyz.mpv.MPVLib.setPropertyBoolean("pause", true)
                }
                flightRecording.pauseActiveSession()
              },
              onShowPrivacyCurtain = {
                privacyCurtain.show()
              },
            )
            return true
          }
        }
        android.view.KeyEvent.ACTION_UP -> {
          bossKeyDetector.onKeyUp(event.keyCode)
        }
      }
    }
    return super.dispatchKeyEvent(event)
  }

  private fun cancelPendingPrivacyAuth() {
    pendingAuthRunnable?.let { window.decorView.removeCallbacks(it) }
    pendingAuthRunnable = null
  }

  private fun schedulePrivacyAuthIfNeeded() {
    if (!privacyPreferences.biometricLock.get()) {
      privacyUnlocked.value = true
      return
    }
    if (privacyUnlocked.value || autoPromptSuppressed) return
    cancelPendingPrivacyAuth()
    val task = Runnable {
      pendingAuthRunnable = null
      if (
        !isFinishing &&
        !isDestroyed &&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
        hasWindowFocus() &&
        !privacyUnlocked.value &&
        !autoPromptSuppressed
      ) {
        // Having window focus after resume confirms no system biometric/PIN prompt is active.
        isAuthenticating = false
        authenticatePrivacyLock(force = false)
      }
    }
    pendingAuthRunnable = task
    // Post slightly after resume/focus so Android SystemUI reliably presents BiometricPrompt.
    window.decorView.postDelayed(task, 180L)
  }

  private fun authenticatePrivacyLock(force: Boolean = false) {
    if (!privacyPreferences.biometricLock.get()) {
      privacyUnlocked.value = true
      return
    }
    if (privacyUnlocked.value) return
    if (!force && (isAuthenticating || autoPromptSuppressed)) return
    cancelPendingPrivacyAuth()

    val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
      BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val canAuth = BiometricManager.from(this).canAuthenticate(authenticators)
    if (canAuth != BiometricManager.BIOMETRIC_SUCCESS && canAuth != BiometricManager.BIOMETRIC_STATUS_UNKNOWN) {
      isAuthenticating = false
      privacyDeviceAuthUnavailable.value =
        canAuth == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ||
        canAuth == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
        canAuth == BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED
      privacyAuthHint.value = "未检测到可用的生物识别或锁屏密码，请在系统设置中启用后重试。"
      autoPromptSuppressed = true
      return
    }
    privacyDeviceAuthUnavailable.value = false

    val sessionId = ++promptSessionId
    isAuthenticating = true
    autoPromptSuppressed = false
    resetSuppressOnNextStart = false
    privacyAuthHint.value = null

    val prompt = BiometricPrompt(
      this,
      androidx.core.content.ContextCompat.getMainExecutor(this),
      object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
          if (sessionId != promptSessionId) return
          isAuthenticating = false
          autoPromptSuppressed = false
          resetSuppressOnNextStart = false
          privacyAuthHint.value = null
          privacyUnlocked.value = true
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
          if (sessionId != promptSessionId) return
          isAuthenticating = false
          val isForeground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
          if (!isForeground && errorCode == BiometricPrompt.ERROR_CANCELED) {
            // Cancelled because the app moved to background; allow automatic re-prompt on return.
            autoPromptSuppressed = false
            resetSuppressOnNextStart = true
            privacyAuthHint.value = null
            return
          }
          autoPromptSuppressed = true
          resetSuppressOnNextStart = false
          privacyAuthHint.value = if (
            errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
            errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
            errorCode == BiometricPrompt.ERROR_CANCELED
          ) {
            "验证已取消，点击下方按钮重新验证"
          } else {
            errString.toString().ifBlank { "验证未完成，点击下方按钮重试" }
          }
        }

        override fun onAuthenticationFailed() {
          if (sessionId != promptSessionId) return
          privacyAuthHint.value = "身份验证未通过，请重试"
        }
      },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle("解锁 kang")
      .setSubtitle("验证身份后查看你的媒体库")
      .setAllowedAuthenticators(authenticators)
      .build()
    try {
      prompt.authenticate(info)
    } catch (e: Exception) {
      Log.w("MainActivity", "Failed to launch BiometricPrompt", e)
      isAuthenticating = false
      autoPromptSuppressed = true
      privacyAuthHint.value = "无法唤起系统验证，请点击下方按钮重试"
    }
  }

  override fun onDestroy() {
    cancelPendingPrivacyAuth()
    AppBackgroundListeners.unregister(appBackgroundListener)
    try {
      super.onDestroy()
    } catch (e: Exception) {
      Log.e("MainActivity", "Error during onDestroy", e)
    }
  }

  /**
   * Silently warm up all saved network connections in the background when the app opens so
   * covers, folders, and playback are ready immediately without requiring a manual "Connect" tap.
   */
  private suspend fun autoConnectToNetworks() {
    kotlinx.coroutines.delay(250)
    withContext(Dispatchers.IO) {
      try {
        val savedConnections = networkRepository.getAllConnectionsList()
        kotlinx.coroutines.coroutineScope {
          savedConnections.forEach { connection ->
            launch {
              networkRepository.connect(connection, silent = true)
                .onSuccess {
                  Log.d("MainActivity", "Auto-warmed connection: ${connection.name}")
                }
                .onFailure { e ->
                  Log.d("MainActivity", "Background warm-up skipped for ${connection.name}: ${e.message}")
                }
            }
          }
        }
      } catch (e: Exception) {
        Log.e("MainActivity", "Error during background network warm-up", e)
      }
    }
  }

  /**
   * Navigator that handles screen transitions and provides shared states
   */
  @Composable
  fun Navigator() {
    val context = LocalContext.current
    // Kang is a Samba/SMB player and does not require local file-management permissions on launch.
    if (!appearancePreferences.onboardingCompleted.get()) {
      appearancePreferences.onboardingCompleted.set(true)
    }
    val initialScreen = remember { MainScreen }
    val backstack = rememberNavBackStack(initialScreen)

    @Suppress("UNCHECKED_CAST")
    val typedBackstack = backstack as NavBackStack<Screen>

    val currentVersion = BuildConfig.VERSION_NAME.replace("-dev", "")

    // Conditionally initialize update feature based on build config
    val updateViewModel: UpdateViewModel? = if (BuildConfig.ENABLE_UPDATE_FEATURE) {
      viewModel(context as ComponentActivity)
    } else {
      null
    }
    val updateState by (updateViewModel?.updateState ?: MutableStateFlow(UpdateViewModel.UpdateState.Idle)).collectAsState()
    val miniPlayerState by miniPlayerStateManager.state.collectAsState()
    val hideNavigationBar by MainScreen.shouldHideNavigationBar.collectAsState()
    val currentRoute = typedBackstack.lastOrNull()
    val isMainScreen = currentRoute == MainScreen
    val isWelcomeScreen = currentRoute == WelcomeScreen
    
    val targetBottomPadding = if (isMainScreen && !hideNavigationBar) {
      if (miniPlayerState.isExpanded) 8.dp else 72.dp
    } else 8.dp
    val animatedBottomPadding by androidx.compose.animation.core.animateDpAsState(
      targetValue = targetBottomPadding,
      animationSpec = tween(220),
      label = "miniPlayerBottomPadding"
    )

    val targetMiniPlayerHeight = if (miniPlayerState.isPlaybackActive) MiniPlayerDefaults.CompactHeight else 0.dp
    val miniPlayerHeight by androidx.compose.animation.core.animateDpAsState(
      targetValue = targetMiniPlayerHeight,
      animationSpec = tween(220),
      label = "miniPlayerHeight"
    )
    val navBarHeight = if (isMainScreen && !hideNavigationBar) 64.dp else 0.dp
    val totalNavigationBarHeight = navBarHeight + miniPlayerHeight

    // System back: pop one entry while a screen is on top of the root, otherwise send the
    // task to the background. Popping the root entry is never allowed, because NavDisplay
    // throws "backstack cannot be empty".
    BackHandler(enabled = typedBackstack.size > 1 || isMainScreen || isWelcomeScreen) {
      if (!typedBackstack.navigateBack()) {
        (context as? Activity)?.moveTaskToBack(true)
      }
    }

    // Provide shared states to all screens
    CompositionLocalProvider(
      LocalBackStack provides typedBackstack,
      LocalUpdateViewModel provides updateViewModel,
      LocalNavigationBarHeight provides totalNavigationBarHeight
    ) {
      Box(modifier = Modifier.fillMaxSize()) {
        NavDisplay(
          backStack = typedBackstack,
          onBack = { typedBackstack.navigateBack() },
          entryProvider = { route -> NavEntry(route) { route.Content() } },
          popTransitionSpec = {
            (
              fadeIn(animationSpec = tween(220)) +
                slideIn(animationSpec = tween(220)) { IntOffset(-it.width / 2, 0) }
            ) togetherWith (
                fadeOut(animationSpec = tween(220)) +
                  slideOut(animationSpec = tween(220)) { IntOffset(it.width / 2, 0) }
            )
          },
          transitionSpec = {
            (
              fadeIn(animationSpec = tween(220)) +
                slideIn(animationSpec = tween(220)) { IntOffset(it.width / 2, 0) }
            ) togetherWith (
                fadeOut(animationSpec = tween(220)) +
                  slideOut(animationSpec = tween(220)) { IntOffset(-it.width / 2, 0) }
            )
          },
          predictivePopTransitionSpec = {
            (
              fadeIn(animationSpec = tween(220)) +
                scaleIn(
                  animationSpec = tween(220, delayMillis = 30),
                  initialScale = .9f,
                  TransformOrigin(-1f, .5f),
                )
            ) togetherWith (
                fadeOut(animationSpec = tween(220)) +
                  scaleOut(
                    animationSpec = tween(220, delayMillis = 30),
                    targetScale = .9f,
                    TransformOrigin(-1f, .5f),
                  )
            )
          },
        )

        MiniPlayer(
          stateManager = miniPlayerStateManager,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = animatedBottomPadding)
        )
      }

      // Display Update Dialog when appropriate (only if update feature is enabled)
      if (BuildConfig.ENABLE_UPDATE_FEATURE && updateViewModel != null) {
        when (updateState) {
          is UpdateViewModel.UpdateState.Available -> {
            val release = (updateState as UpdateViewModel.UpdateState.Available).release
            UpdateDialog(
              release = release,
              actionLabel = "Download",
              currentVersion = currentVersion,
              onDismiss = { updateViewModel.dismiss() },
              onAction = {
                // Hand off to the releases page; the app never downloads or
                // installs APKs itself. Every build tracks the same release feed.
                context.startActivity(
                  Intent(
                    Intent.ACTION_VIEW,
                    (release.htmlUrl ?: "https://github.com/mpvRex/REX-Player/releases/latest").toUri()
                  )
                )
              },
              onIgnore = { updateViewModel.ignoreVersion(release.tagName.removePrefix("v")) }
            )
          }
          else -> {}
        }
      }
    }
  }
}
