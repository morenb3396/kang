package xyz.mpv.rex.ui.browser.shorts

import android.util.Xml
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import xyz.mpv.rex.ui.player.HeadlessPlaybackController
import xyz.mpv.rex.ui.player.MPVView
import xyz.mpv.rex.ui.player.MpvConfigSync
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import org.xmlpull.v1.XmlPullParser
import org.koin.compose.koinInject

@Composable
fun ShortsPlayerHost(
    modifier: Modifier = Modifier,
    onReady: (MPVView) -> Unit,
    onPlayerReadyChange: (Boolean) -> Unit,
    onProgressUpdate: (timePos: Double, duration: Long) -> Unit = { _, _ -> },
    onPauseUpdate: (Boolean) -> Unit = {},
    onPlaybackEnd: () -> Unit = {},
    onPlaybackError: () -> Unit = {},
    verticalPageOffset: () -> Float = { 0f },
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val headless = koinInject<HeadlessPlaybackController>()
    val tearingDown by MPVLifecycleLock.isTearingDown.collectAsState()

    // Fix critical bug: pause & mute Shorts immediately if Bluetooth or wired headphones disconnect!
    xyz.mpv.rex.kang.player.BecomingNoisyEffect(enabled = !tearingDown) {
        runCatching {
            MPVLib.setPropertyBoolean("pause", true)
            MPVLib.setPropertyBoolean("mute", true)
        }
        onPauseUpdate(true)
    }
    
    val mpvView = remember {
        val parser = context.resources.getLayout(R.layout.shorts_dummy_layout)
        var type: Int
        while (parser.next().also { type = it } != XmlPullParser.START_TAG && type != XmlPullParser.END_DOCUMENT) {
        }
        val attrs = Xml.asAttributeSet(parser)
        
        MPVView(context, attrs).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }.also { parser.close() }
    }

    DisposableEffect(tearingDown, lifecycle, mpvView) {
        if (tearingDown) return@DisposableEffect onDispose {}
        val canAttach = headless.ownsNativeSession && !headless.isSessionActive
        if (MPVLifecycleLock.isNativeInitialized && !canAttach) {
            onPlaybackError()
            return@DisposableEffect onDispose {}
        }
        var ownsView = true
        var fileLoadedJob: Job? = null
        val observer = object : MPVLib.EventObserver {
            private var lastTimePos = 0.0
            private var lastDuration = 0L

            override fun event(eventId: Int, data: MPVNode) {
                when (eventId) {
                    MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
                        fileLoadedJob?.cancel()
                        fileLoadedJob = null
                        coroutineScope.launch { if (ownsView) onPlayerReadyChange(false) }
                        lastTimePos = 0.0
                        lastDuration = 0L
                        coroutineScope.launch { if (ownsView) onProgressUpdate(0.0, 0L) }
                    }
                    MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                        fileLoadedJob?.cancel()
                        fileLoadedJob = coroutineScope.launch {
                            delay(150)
                            if (ownsView) onPlayerReadyChange(true)
                        }
                    }
                    MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
                        if (data["reason"]?.asString() == "error") {
                            coroutineScope.launch { if (ownsView) onPlaybackError() }
                        }
                    }
                }
            }
            override fun eventProperty(property: String) {}
            override fun eventProperty(property: String, value: Long) {
                if (property == "duration") {
                    lastDuration = value
                    val seconds = lastTimePos
                    coroutineScope.launch { if (ownsView) onProgressUpdate(seconds, value) }
                }
            }
            override fun eventProperty(property: String, value: Boolean) {
                when (property) {
                    "pause" -> {
                        coroutineScope.launch { if (ownsView) onPauseUpdate(value) }
                    }
                    "eof-reached" -> {
                        if (value) {
                            onPlaybackEnd()
                        }
                    }
                }
            }
            override fun eventProperty(property: String, value: String) {}
            override fun eventProperty(property: String, value: Double) {
                if (property == "time-pos") {
                    lastTimePos = value
                    val duration = lastDuration
                    coroutineScope.launch { if (ownsView) onProgressUpdate(value, duration) }
                }
            }
            override fun eventProperty(property: String, value: MPVNode) {}
        }

        if (canAttach) {
            headless.detachForHandoff()
            mpvView.attachToExistingSession()
        } else {
            MpvConfigSync.prepare(context)
            mpvView.initialize(context.filesDir.path, context.cacheDir.path)
        }
        mpvView.isExiting = false
        val previousLoop = MPVLib.getPropertyString("loop-file") ?: "no"
        MPVLib.setPropertyString("idle", "yes")
        MPVLib.setPropertyString("loop-file", "inf")
        MPVLib.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        MPVLib.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        MPVLib.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
        MPVLib.addObserver(observer)
        fun release() {
            if (!ownsView) return
            ownsView = false
            mpvView.isExiting = true
            fileLoadedJob?.cancel()
            fileLoadedJob = null
            MPVLib.removeObserver(observer)
            mpvView.holder.removeCallback(mpvView)
            MPVLib.setPropertyString("loop-file", previousLoop)
            headless.retainAfterPlayerExit()
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) release()
        }
        lifecycle.addObserver(lifecycleObserver)
        onReady(mpvView)

        onDispose {
            lifecycle.removeObserver(lifecycleObserver)
            release()
        }
    }

    AndroidView(
        factory = {
            FrameLayout(context).apply {
                (mpvView.parent as? ViewGroup)?.removeView(mpvView)
                addView(mpvView)
            }
        },
        update = { frame ->
            // Move the Android SurfaceView itself; drawing-layer offsets only move Compose content.
            mpvView.translationY = verticalPageOffset() * frame.height
        },
        modifier = modifier
    )
}
