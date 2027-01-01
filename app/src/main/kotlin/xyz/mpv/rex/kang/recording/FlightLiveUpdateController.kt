package xyz.mpv.rex.kang.recording

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import xyz.mpv.rex.MainActivity
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.player.PlayerActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android 16 Live Updates (OPPO ColorOS 16 流体云 / 原子岛, OriginOS, HyperOS, Pixel Live Updates)
 * controller for active flight sessions ("飞行中").
 *
 * Minimalist & privacy-safe:
 * - No progress bar (uses standard Android 16 promoted ongoing template instead of ProgressStyle).
 * - No extra action button — tapping the Fluid Cloud / Live Update card itself jumps straight back
 *   to the active player or main screen.
 * - Shows only "飞行中" + live chronometer + start timestamp (never exposes filenames).
 */
internal object FlightLiveUpdateController {
  private const val CHANNEL_ID = "kang_flight_live_updates_v2"
  private const val LEGACY_CHANNEL_ID = "kang_flight_live_updates_v1"
  private const val NOTIFICATION_ID = 41_809
  private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

  private fun ensureChannel(context: Context): NotificationManager {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
      val existing = nm.getNotificationChannel(CHANNEL_ID)
      if (existing == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "流体云 / 原子岛实时状态",
          NotificationManager.IMPORTANCE_DEFAULT, // Promoted Live Updates requires != IMPORTANCE_MIN
        ).apply {
          description = "飞行中时在系统状态栏与流体云 / 原子岛展示极简实时计时，点击卡片即可返回观看"
          setSound(null, null)
          enableVibration(false)
          setShowBadge(false)
          lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
      }
    }
    return nm
  }

  fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  fun canPostLiveUpdates(context: Context): Boolean {
    if (!hasNotificationPermission(context)) return false
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
      nm.canPostPromotedNotifications()
    } else {
      nm.areNotificationsEnabled()
    }
  }

  fun openLiveUpdateSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
      Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    } else {
      Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    }
    runCatching { context.startActivity(intent) }.onFailure {
      runCatching {
        context.startActivity(
          Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          },
        )
      }
    }
  }

  fun showOrUpdate(context: Context, clock: FlightClock) {
    if (!hasNotificationPermission(context)) return
    val nm = ensureChannel(context)

    val nowElapsed = SystemClock.elapsedRealtime()
    val elapsedMs = clock.pausedMs ?: (nowElapsed - clock.elapsedStart).coerceAtLeast(0L)
    val startedWallMs = (System.currentTimeMillis() - elapsedMs).coerceAtLeast(0L)
    val startedText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(startedWallMs))
    val subLine = if (clock.pausedMs != null) {
      "已暂停 · 开始于 $startedText"
    } else {
      "开始于 $startedText"
    }

    val returnTarget = if (PlayerActivity.activeInstance != null) {
      PlayerActivity::class.java
    } else {
      MainActivity::class.java
    }
    val returnIntent = Intent(context, returnTarget).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
    }
    val returnPendingIntent = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID,
      returnIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
      val extras = Bundle().apply {
        putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
      }

      Notification.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle("飞行中")
        .setContentText(subLine)
        .setShortCriticalText("飞行中")
        .setOngoing(true)
        .setAutoCancel(false)
        .setOnlyAlertOnce(true)
        .setShowWhen(true)
        .setWhen(startedWallMs)
        .setUsesChronometer(clock.pausedMs == null)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setCategory(Notification.CATEGORY_STATUS)
        .setContentIntent(returnPendingIntent)
        .addExtras(extras)
        .build()
    } else {
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle("飞行中")
        .setContentText(subLine)
        .setOngoing(true)
        .setAutoCancel(false)
        .setOnlyAlertOnce(true)
        .setShowWhen(true)
        .setWhen(startedWallMs)
        .setUsesChronometer(clock.pausedMs == null)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setCategory(Notification.CATEGORY_STATUS)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setContentIntent(returnPendingIntent)
        .build()
    }

    runCatching { nm.notify(NOTIFICATION_ID, notification) }
  }

  fun cancel(context: Context) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    runCatching { nm.cancel(NOTIFICATION_ID) }
  }
}

/**
 * Keeps the Android 16 Live Update / OPPO Fluid Cloud ("原子岛") notification synchronized with
 * the active flight state automatically.
 */
@Composable
internal fun FlightLiveUpdateHost() {
  val recording = koinInject<FlightRecording>()
  val clock by recording.clock.collectAsState()
  val context = LocalContext.current

  LaunchedEffect(clock?.elapsedStart, clock?.pausedMs != null) {
    val active = clock
    if (active == null) {
      FlightLiveUpdateController.cancel(context)
      return@LaunchedEffect
    }
    FlightLiveUpdateController.showOrUpdate(context, active)
    while (active.pausedMs == null) {
      delay(30_000L)
      val latest = recording.clock.value ?: break
      FlightLiveUpdateController.showOrUpdate(context, latest)
    }
  }
}
