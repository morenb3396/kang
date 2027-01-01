package xyz.mpv.rex.kang.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Native zero-latency pure-black "隐私保护" curtain pre-attached to an Activity's DecorView.
 *
 * Why pre-attached + onWindowFocusChanged(false):
 * - On Android 14–16 / OPPO ColorOS 16 gesture navigation, SystemUI often captures the Recents
 *   snapshot at the very start of the swipe-up gesture—BEFORE onPause() or onUserLeaveHint() fires.
 * - Pre-attaching the curtain during onCreate (already measured & laid out, just INVISIBLE) and
 *   flipping it synchronously on onWindowFocusChanged(false) guarantees the pure-black "隐私保护"
 *   frame is already committed to SurfaceFlinger before ColorOS snapshots the task.
 * - Uses Android's public WindowInspector.getGlobalWindowViews() (API 29+) to distinguish true
 *   Recents/Home/SystemUI focus loss from in-app dialogs, bottom sheets, and dropdown menus so
 *   opening an in-app popup never triggers a false blackout.
 */
internal class KangPrivacyCurtain(private val activity: Activity) {
  private var overlayView: FrameLayout? = null
  private var pendingFocusLossCheck: Runnable? = null

  fun prepareWindowForRecentsPrivacy() {
    // Clear FLAG_SECURE / setRecentsScreenshotEnabled(false) so ColorOS captures our real
    // pure-black "隐私保护" curtain instead of drawing a white light-theme placeholder card.
    activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      runCatching { activity.setRecentsScreenshotEnabled(true) }
    }
    runCatching {
      @Suppress("DEPRECATION")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val desc = ActivityManager.TaskDescription.Builder()
          .setPrimaryColor(Color.parseColor("#FF090C12"))
          .setBackgroundColor(Color.BLACK)
          .build()
        activity.setTaskDescription(desc)
      } else {
        val desc = ActivityManager.TaskDescription(null, 0, Color.parseColor("#FF090C12"))
        activity.setTaskDescription(desc)
      }
    }
    // Pre-attach the overlay right away so showing it later requires ZERO view inflation/layout pass.
    ensureAttached()
  }

  private fun ensureAttached(): FrameLayout? {
    val root = activity.window?.decorView as? FrameLayout ?: return null
    val existing = overlayView
    if (existing != null && existing.parent === root) return existing
    val created = buildCurtainView(activity)
    overlayView = created
    root.addView(
      created,
      FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      ),
    )
    return created
  }

  /**
   * Called from Activity.onWindowFocusChanged(hasFocus).
   * - When losing focus with no other app window shown -> shows curtain synchronously (0ms) so it
   *   beats ColorOS gesture-start Recents snapshotting.
   * - When another app window (Dialog / BottomSheet / DropdownMenu) is visible -> waits 1 frame
   *   and shows only if NONE of our app's windows hold focus (user swiped to Recents while a dialog was open).
   */
  fun onWindowFocusChanged(
    hasFocus: Boolean,
    privacyEnabled: Boolean,
    suppress: Boolean = false,
    onShowExtra: (() -> Unit)? = null,
    onHideExtra: (() -> Unit)? = null,
  ) {
    cancelPendingCheck()
    if (hasFocus || !privacyEnabled || suppress) {
      hide()
      onHideExtra?.invoke()
      return
    }
    if (!hasOtherVisibleAppWindow()) {
      // Zero other app windows exist -> this focus loss is guaranteed to be Recents / Home / SystemUI!
      show()
      onShowExtra?.invoke()
      return
    }
    // An in-app Dialog / BottomSheet / PopupMenu is visible: verify on the next frame whether focus
    // moved to that in-app window or left the entire app process.
    val decor = activity.window?.decorView ?: return
    val check = Runnable {
      pendingFocusLossCheck = null
      if (!privacyEnabled || suppress || activity.hasWindowFocus()) return@Runnable
      if (!anyAppWindowHasFocus()) {
        show()
        onShowExtra?.invoke()
      }
    }
    pendingFocusLossCheck = check
    decor.postDelayed(check, 24L)
  }

  private fun hasOtherVisibleAppWindow(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val myDecor = activity.window?.decorView ?: return false
    return runCatching {
      WindowInspector.getGlobalWindowViews().any { v ->
        v !== myDecor && v.isShown && v.visibility == View.VISIBLE
      }
    }.getOrDefault(false)
  }

  private fun anyAppWindowHasFocus(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return activity.hasWindowFocus()
    return runCatching {
      WindowInspector.getGlobalWindowViews().any { v ->
        v.isShown && v.hasWindowFocus()
      }
    }.getOrDefault(activity.hasWindowFocus())
  }

  private fun cancelPendingCheck() {
    val task = pendingFocusLossCheck ?: return
    pendingFocusLossCheck = null
    activity.window?.decorView?.removeCallbacks(task)
  }

  fun show() {
    cancelPendingCheck()
    val view = ensureAttached() ?: return
    view.bringToFront()
    if (view.visibility != View.VISIBLE) {
      view.visibility = View.VISIBLE
    }
    view.alpha = 1f
    view.invalidate()
    activity.window?.decorView?.invalidate()
  }

  fun hide() {
    cancelPendingCheck()
    val view = overlayView ?: return
    if (view.visibility != View.INVISIBLE) {
      view.visibility = View.INVISIBLE
    }
    view.alpha = 0f
  }

  private fun buildCurtainView(context: Context): FrameLayout {
    val density = context.resources.displayMetrics.density
    fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    return FrameLayout(context).apply {
      setBackgroundColor(Color.BLACK)
      isClickable = false
      isFocusable = false
      elevation = 9999f
      visibility = View.INVISIBLE
      alpha = 0f

      val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
      }

      val badge = LockShieldIconView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(72f), dp(72f))
      }
      val label = TextView(context).apply {
        text = "隐私保护"
        setTextColor(Color.parseColor("#FFE8EDF5"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.08f
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT,
          ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
          topMargin = dp(18f)
        }
      }

      column.addView(badge)
      column.addView(label)
      addView(
        column,
        FrameLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT,
          ViewGroup.LayoutParams.WRAP_CONTENT,
          Gravity.CENTER,
        ),
      )
    }
  }

  private class LockShieldIconView(context: Context) : View(context) {
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#1AFFFFFF")
      style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#33FFFFFF")
      style = Paint.Style.STROKE
      strokeWidth = context.resources.displayMetrics.density * 1.1f
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#FFEFF4FC")
      style = Paint.Style.STROKE
      strokeWidth = context.resources.displayMetrics.density * 2.2f
      strokeCap = Paint.Cap.ROUND
      strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.parseColor("#FFEFF4FC")
      style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val shacklePath = Path()

    override fun onDraw(canvas: Canvas) {
      val cx = width / 2f
      val cy = height / 2f
      val radius = minOf(width, height) / 2f - rimPaint.strokeWidth
      canvas.drawCircle(cx, cy, radius, circlePaint)
      canvas.drawCircle(cx, cy, radius, rimPaint)

      val s = minOf(width, height) * 0.42f
      val bodyW = s * 0.86f
      val bodyH = s * 0.66f
      val bodyTop = cy - bodyH * 0.28f
      rect.set(cx - bodyW / 2f, bodyTop, cx + bodyW / 2f, bodyTop + bodyH)
      val corner = s * 0.16f
      canvas.drawRoundRect(rect, corner, corner, strokePaint)

      val shackleR = bodyW * 0.27f
      shacklePath.reset()
      shacklePath.moveTo(cx - shackleR, bodyTop)
      shacklePath.lineTo(cx - shackleR, bodyTop - shackleR * 0.55f)
      rect.set(
        cx - shackleR,
        bodyTop - shackleR * 1.55f,
        cx + shackleR,
        bodyTop + shackleR * 0.45f,
      )
      shacklePath.arcTo(rect, 180f, 180f, false)
      shacklePath.lineTo(cx + shackleR, bodyTop)
      canvas.drawPath(shacklePath, strokePaint)

      canvas.drawCircle(cx, bodyTop + bodyH * 0.50f, s * 0.085f, fillPaint)
    }
  }
}
