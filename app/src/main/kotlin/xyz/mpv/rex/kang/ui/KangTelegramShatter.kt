package xyz.mpv.rex.kang.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Verbatim OpenGL ES 3.0 Transform Feedback particle disintegration shaders ported from
 * Telegram for Android (`DrKLO/Telegram`, `res/raw/thanos_vertex.glsl` & `thanos_fragment.glsl`).
 *
 * Renders up to ~90,000 real pixel-sampled dust particles directly on the GPU at 60–120fps.
 */
private const val TELEGRAM_THANOS_VERTEX_GLSL = """#version 300 es

precision highp float;

layout(location = 0) in vec2 inUV;
layout(location = 1) in vec2 inPosition;
layout(location = 2) in vec2 inVelocity;
layout(location = 3) in float inTime;

out vec2 outUV;
out vec2 outPosition;
out vec2 outVelocity;
out float outTime;

out vec2 uvcenter;
out vec2 uvsize;
out float alpha;

uniform mat3 matrix;
uniform vec2 rectSize;

uniform float reset;
uniform float time;
uniform float deltaTime;
uniform float particlesCount;
uniform vec2 size;
uniform vec3 gridSize;
uniform float seed;
uniform float longevity;
uniform float dp;
uniform vec2 offset;
uniform float scale;
uniform float uvOffset;

float rand(vec2 n) {
    return fract(sin(dot(n, vec2(12.9898, 4.1414 - seed * .42))) * 43758.5453);
}

void main() {
    vec2 uv = inUV;
    vec2 position = inPosition;
    vec2 velocity = inVelocity;
    float particleTime = inTime;

    float id = float(gl_VertexID);
    if (reset > 0.) {
        uv = vec2(
            mod(id, gridSize.x),
            floor(id / gridSize.x)
        ) / gridSize.xy;
        position = (matrix * vec3(uv + .5 / gridSize.xy, 1.0)).xy;
        float direction = rand(3. * uv) * (3.14159265 * 2.0);
        velocity = vec2(cos(direction), sin(direction)) * (0.1 + rand(5. * uv) * (0.2 - 0.1)) * 260.0 * scale * dp;
        particleTime = (0.7 + rand(uv) * (1.5 - 0.7)) / 1.15;
    }

    float effectFraction = max(0.0, min(0.35, time)) / 0.35;
    float particleFraction = max(0.0, min(0.2, .1 + time - uv.x * uvOffset)) / 0.2;
    position += velocity * deltaTime * particleFraction;
    velocity += vec2(19.0 * (velocity.x > 0.0 ? 1.0 : -1.0) * (1.0 - effectFraction), -65.0) * deltaTime * dp * particleFraction;
    particleTime = max(0.0, particleTime - 1.2 * deltaTime * particleFraction);

    outUV = uv;
    outPosition = position;
    outVelocity = velocity;
    outTime = particleTime;

    alpha = max(0.0, min(0.55, particleTime) / 0.55);
    gl_PointSize = (gridSize.z + 1.);
    position.y = size.y - position.y;
    gl_Position = vec4((position + offset) / size * 2.0 - vec2(1.0), 0.0, 1.0);
    uvcenter = uv;
    uvsize = (vec2(gridSize.z + 1.) / rectSize.xy);
}
"""

private const val TELEGRAM_THANOS_FRAGMENT_GLSL = """#version 300 es

precision highp float;

in vec2 uvcenter;
in vec2 uvsize;
in float alpha;

out vec4 fragColor;

uniform sampler2D tex;

void main() {
    if (alpha <= 0.0) {
        discard;
    }
    fragColor = texture(tex, uvcenter + gl_PointCoord * uvsize).rgba * alpha;
}
"""

internal data class ThanosRequest(
  val id: Long,
  val bitmap: Bitmap,
  val onFirstFrameDrawn: () -> Unit,
  val onFinished: () -> Unit,
)

@Stable
internal class TelegramShatterController(
  private val scope: CoroutineScope,
  internal val captureLayer: GraphicsLayer,
) {
  internal var activeRequest by mutableStateOf<ThanosRequest?>(null)
    private set

  var isShattering by mutableStateOf(false)
    private set

  private var seq = 0L

  /**
   * Captures the live Compose frame as an ARGB_8888 texture, mounts Telegram's OpenGL ES 3.0
   * Transform Feedback [TextureView] directly above the viewport, triggers [onCommitHide] the
   * instant GL Frame #0 covers the viewport (zero blank flash), and dissolves into tens of
   * thousands of true-color pixel dust particles.
   */
  fun shatter(
    @Suppress("UNUSED_PARAMETER") fallbackTint: Color = Color(0xFFE2E8F0),
    onCommitHide: () -> Unit,
  ) {
    if (isShattering) return
    scope.launch {
      isShattering = true
      val softwareBitmap = runCatching {
        val raw = captureLayer.toImageBitmap().asAndroidBitmap()
        if (raw.config == Bitmap.Config.ARGB_8888) {
          raw.copy(Bitmap.Config.ARGB_8888, false)
        } else {
          raw.copy(Bitmap.Config.ARGB_8888, false)
        }
      }.getOrNull()

      if (softwareBitmap == null || softwareBitmap.width <= 1 || softwareBitmap.height <= 1) {
        onCommitHide()
        isShattering = false
        return@launch
      }

      val committed = AtomicBoolean(false)
      val reqId = ++seq
      activeRequest = ThanosRequest(
        id = reqId,
        bitmap = softwareBitmap,
        onFirstFrameDrawn = {
          if (committed.compareAndSet(false, true)) {
            onCommitHide()
          }
        },
        onFinished = {
          if (committed.compareAndSet(false, true)) {
            onCommitHide()
          }
          if (activeRequest?.id == reqId) {
            activeRequest = null
            isShattering = false
          }
        },
      )
    }
  }
}

@Composable
internal fun rememberTelegramShatterController(): TelegramShatterController {
  val scope = rememberCoroutineScope()
  val layer = rememberGraphicsLayer()
  return remember(scope, layer) { TelegramShatterController(scope, layer) }
}

/**
 * Wraps any media viewport (随心划, Shorts, Image Gallery) to run Telegram's genuine
 * OpenGL ES 3.0 Transform Feedback Thanos disintegration effect on top of live content.
 */
@Composable
internal fun TelegramShatterHost(
  controller: TelegramShatterController,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(modifier = modifier) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .drawWithContent {
          controller.captureLayer.record {
            this@drawWithContent.drawContent()
          }
          drawLayer(controller.captureLayer)
        },
      content = content,
    )

    val req = controller.activeRequest
    if (req != null) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
          TelegramThanosTextureView(ctx).apply {
            startRequest(req)
          }
        },
        update = { view ->
          view.startRequest(req)
        },
        onRelease = { view ->
          view.shutdown()
        },
      )
    }
  }
}

/**
 * Genuine OpenGL ES 3.0 Transform Feedback particle renderer modeled directly on
 * `org.telegram.ui.Components.ThanosEffect`.
 */
private class TelegramThanosTextureView(context: Context) : TextureView(context) {
  private val mainHandler = Handler(Looper.getMainLooper())
  private var currentRequestId: Long = -1L
  private var pendingRequest: ThanosRequest? = null
  private var glThread: ThanosGlThread? = null
  private var choreographerActive = false

  private val frameCallback = object : Choreographer.FrameCallback {
    override fun doFrame(frameTimeNanos: Long) {
      val thread = glThread
      if (thread != null && thread.isAliveAndRunning()) {
        thread.requestDraw()
        Choreographer.getInstance().postFrameCallback(this)
      } else {
        choreographerActive = false
      }
    }
  }

  init {
    isOpaque = false
    surfaceTextureListener = object : SurfaceTextureListener {
      override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        val req = pendingRequest ?: return
        launchGlThread(surface, width, height, req)
      }

      override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        glThread?.resize(width, height)
      }

      override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopChoreographer()
        glThread?.kill()
        glThread = null
        return false // GL thread releases the SurfaceTexture cleanly after eglDestroySurface
      }

      override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }
  }

  fun startRequest(request: ThanosRequest) {
    if (currentRequestId == request.id) return
    currentRequestId = request.id
    pendingRequest = request
    val st = surfaceTexture
    if (isAvailable && st != null && width > 0 && height > 0) {
      launchGlThread(st, width, height, request)
    }
  }

  private fun launchGlThread(surface: SurfaceTexture, w: Int, h: Int, request: ThanosRequest) {
    stopChoreographer()
    glThread?.kill()
    val density = resources.displayMetrics.density
    val thread = ThanosGlThread(
      surfaceTexture = surface,
      surfaceWidth = w.coerceAtLeast(1),
      surfaceHeight = h.coerceAtLeast(1),
      density = density,
      request = request,
      onMain = { block -> mainHandler.post(block) },
    )
    glThread = thread
    thread.startAndInit()
    startChoreographer()
  }

  private fun startChoreographer() {
    if (!choreographerActive) {
      choreographerActive = true
      Choreographer.getInstance().postFrameCallback(frameCallback)
    }
  }

  private fun stopChoreographer() {
    if (choreographerActive) {
      choreographerActive = false
      Choreographer.getInstance().removeFrameCallback(frameCallback)
    }
  }

  fun shutdown() {
    stopChoreographer()
    glThread?.kill()
    glThread = null
  }
}

private class ThanosGlThread(
  private val surfaceTexture: SurfaceTexture,
  private var surfaceWidth: Int,
  private var surfaceHeight: Int,
  private val density: Float,
  private val request: ThanosRequest,
  private val onMain: (() -> Unit) -> Unit,
) : HandlerThread("KangTelegramThanosGL") {

  private val alive = AtomicBoolean(true)
  private val finishedNotified = AtomicBoolean(false)
  private val startedNotified = AtomicBoolean(false)
  @Volatile private var running = false
  @Volatile private var handler: Handler? = null

  private var egl: EGL10? = null
  private var eglDisplay: EGLDisplay = EGL10.EGL_NO_DISPLAY
  private var eglSurface: EGLSurface = EGL10.EGL_NO_SURFACE
  private var eglContext: EGLContext = EGL10.EGL_NO_CONTEXT

  private var drawProgram = 0
  private var matrixHandle = 0
  private var rectSizeHandle = 0
  private var resetHandle = 0
  private var timeHandle = 0
  private var deltaTimeHandle = 0
  private var particlesCountHandle = 0
  private var sizeHandle = 0
  private var gridSizeHandle = 0
  private var textureHandle = 0
  private var seedHandle = 0
  private var densityHandle = 0
  private var longevityHandle = 0
  private var offsetHandle = 0
  private var scaleHandle = 0
  private var uvOffsetHandle = 0

  private val texture = IntArray(1)
  private val buffers = IntArray(2)
  private var currentBuffer = 0
  private var particlesCount = 0
  private var gridWidth = 1
  private var gridHeight = 1
  private var gridSize = 2f
  private val glMatrixValues = FloatArray(9)
  private val seed = (Math.random() * 2.0).toFloat()

  private var firstDraw = true
  private var lastDrawNanos = -1L
  private var time = 0f
  private val longevity = 1.25f
  private val timeScale = 1.38f

  fun isAliveAndRunning(): Boolean = alive.get() && running

  fun startAndInit() {
    start()
    val h = Handler(looper)
    handler = h
    running = true
    h.post {
      if (!initGl()) {
        notifyStarted()
        notifyFinished()
        killInternal()
      } else {
        drawFrame()
      }
    }
  }

  fun requestDraw() {
    val h = handler ?: return
    if (!alive.get() || !running) return
    h.removeMessages(MSG_DRAW)
    h.post { drawFrame() }
  }

  fun resize(w: Int, h: Int) {
    val hdl = handler ?: return
    if (!alive.get()) return
    hdl.post {
      if (!alive.get()) return@post
      surfaceWidth = w.coerceAtLeast(1)
      surfaceHeight = h.coerceAtLeast(1)
      GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
      GLES30.glUniform2f(sizeHandle, surfaceWidth.toFloat(), surfaceHeight.toFloat())
      updateMatrix()
    }
  }

  fun kill() {
    val hdl = handler
    if (!alive.get()) return
    if (hdl != null) {
      hdl.post { killInternal() }
    } else {
      alive.set(false)
      running = false
    }
  }

  private fun initGl(): Boolean {
    return try {
      val eglInstance = javax.microedition.khronos.egl.EGLContext.getEGL() as EGL10
      egl = eglInstance
      eglDisplay = eglInstance.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
      if (eglDisplay == EGL10.EGL_NO_DISPLAY) return false
      val version = IntArray(2)
      if (!eglInstance.eglInitialize(eglDisplay, version)) return false

      val configAttribs = intArrayOf(
        EGL14.EGL_RED_SIZE, 8,
        EGL14.EGL_GREEN_SIZE, 8,
        EGL14.EGL_BLUE_SIZE, 8,
        EGL14.EGL_ALPHA_SIZE, 8,
        EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
        EGL14.EGL_NONE,
      )
      val configs = arrayOfNulls<EGLConfig>(1)
      val numConfigs = IntArray(1)
      if (!eglInstance.eglChooseConfig(eglDisplay, configAttribs, configs, 1, numConfigs) || configs[0] == null) {
        return false
      }
      val config = configs[0]!!

      val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
      eglContext = eglInstance.eglCreateContext(eglDisplay, config, EGL10.EGL_NO_CONTEXT, ctxAttribs)
      if (eglContext == EGL10.EGL_NO_CONTEXT) return false

      eglSurface = eglInstance.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, null)
      if (eglSurface == EGL10.EGL_NO_SURFACE) return false

      if (!eglInstance.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false

      val vs = compileShader(GLES30.GL_VERTEX_SHADER, TELEGRAM_THANOS_VERTEX_GLSL)
      val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, TELEGRAM_THANOS_FRAGMENT_GLSL)
      if (vs == 0 || fs == 0) return false

      drawProgram = GLES30.glCreateProgram()
      if (drawProgram == 0) return false
      GLES30.glAttachShader(drawProgram, vs)
      GLES30.glAttachShader(drawProgram, fs)
      GLES30.glTransformFeedbackVaryings(
        drawProgram,
        arrayOf("outUV", "outPosition", "outVelocity", "outTime"),
        GLES30.GL_INTERLEAVED_ATTRIBS,
      )
      GLES30.glLinkProgram(drawProgram)
      GLES30.glDeleteShader(vs)
      GLES30.glDeleteShader(fs)

      val linkStatus = IntArray(1)
      GLES30.glGetProgramiv(drawProgram, GLES30.GL_LINK_STATUS, linkStatus, 0)
      if (linkStatus[0] != GLES30.GL_TRUE) {
        Log.e(TAG, "Link error: ${GLES30.glGetProgramInfoLog(drawProgram)}")
        return false
      }

      matrixHandle = GLES30.glGetUniformLocation(drawProgram, "matrix")
      rectSizeHandle = GLES30.glGetUniformLocation(drawProgram, "rectSize")
      resetHandle = GLES30.glGetUniformLocation(drawProgram, "reset")
      timeHandle = GLES30.glGetUniformLocation(drawProgram, "time")
      deltaTimeHandle = GLES30.glGetUniformLocation(drawProgram, "deltaTime")
      particlesCountHandle = GLES30.glGetUniformLocation(drawProgram, "particlesCount")
      sizeHandle = GLES30.glGetUniformLocation(drawProgram, "size")
      gridSizeHandle = GLES30.glGetUniformLocation(drawProgram, "gridSize")
      textureHandle = GLES30.glGetUniformLocation(drawProgram, "tex")
      seedHandle = GLES30.glGetUniformLocation(drawProgram, "seed")
      densityHandle = GLES30.glGetUniformLocation(drawProgram, "dp")
      longevityHandle = GLES30.glGetUniformLocation(drawProgram, "longevity")
      offsetHandle = GLES30.glGetUniformLocation(drawProgram, "offset")
      scaleHandle = GLES30.glGetUniformLocation(drawProgram, "scale")
      uvOffsetHandle = GLES30.glGetUniformLocation(drawProgram, "uvOffset")

      // Upload captured ARGB_8888 texture
      GLES30.glGenTextures(1, texture, 0)
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
      GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
      GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
      GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
      GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
      GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, request.bitmap, 0)
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
      if (!request.bitmap.isRecycled) {
        request.bitmap.recycle()
      }

      // Compute authentic Telegram dense pixel particle grid (up to 90,000 real pixel particles)
      val maxParticles = 90_000
      val p = max(density * 0.45f, 1.25f)
      val rawCount = (surfaceWidth.toFloat() * surfaceHeight.toFloat() / (p * p)).toInt()
      particlesCount = rawCount.coerceIn(256, maxParticles)
      val aspectRatio = surfaceWidth.toFloat() / surfaceHeight.coerceAtLeast(1).toFloat()
      gridHeight = sqrt(particlesCount / aspectRatio).roundToInt().coerceAtLeast(1)
      gridWidth = (particlesCount.toFloat() / gridHeight).roundToInt().coerceAtLeast(1)
      while (gridWidth * gridHeight < particlesCount) {
        if (gridWidth.toFloat() / gridHeight < aspectRatio) gridWidth++ else gridHeight++
      }
      particlesCount = gridWidth * gridHeight
      gridSize = max(surfaceWidth.toFloat() / gridWidth, surfaceHeight.toFloat() / gridHeight)

      GLES30.glGenBuffers(2, buffers, 0)
      val byteSize = particlesCount * 28 // 7 floats per particle: UV(2), Pos(2), Vel(2), Time(1)
      for (i in 0 until 2) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[i])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, byteSize, null, GLES30.GL_DYNAMIC_DRAW)
      }
      GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

      updateMatrix()

      GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
      GLES30.glEnable(GLES30.GL_BLEND)
      GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
      GLES30.glClearColor(0f, 0f, 0f, 0f)
      GLES30.glUseProgram(drawProgram)
      GLES30.glUniform2f(sizeHandle, surfaceWidth.toFloat(), surfaceHeight.toFloat())
      true
    } catch (t: Throwable) {
      Log.e(TAG, "Telegram Thanos GLES3 init failed", t)
      false
    }
  }

  private fun updateMatrix() {
    val m = Matrix()
    m.postScale(surfaceWidth.toFloat(), surfaceHeight.toFloat())
    val values = FloatArray(9)
    m.getValues(values)
    glMatrixValues[0] = values[0]
    glMatrixValues[1] = values[3]
    glMatrixValues[2] = values[6]
    glMatrixValues[3] = values[1]
    glMatrixValues[4] = values[4]
    glMatrixValues[5] = values[7]
    glMatrixValues[6] = values[2]
    glMatrixValues[7] = values[5]
    glMatrixValues[8] = values[8]
  }

  private fun compileShader(type: Int, source: String): Int {
    val shader = GLES30.glCreateShader(type)
    if (shader == 0) return 0
    GLES30.glShaderSource(shader, source)
    GLES30.glCompileShader(shader)
    val compiled = IntArray(1)
    GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
    if (compiled[0] != GLES30.GL_TRUE) {
      Log.e(TAG, "Shader compile error ($type): ${GLES30.glGetShaderInfoLog(shader)}")
      GLES30.glDeleteShader(shader)
      return 0
    }
    return shader
  }

  private fun drawFrame() {
    if (!alive.get() || !running) return
    val eglInstance = egl ?: return

    val now = System.nanoTime()
    val dt = if (lastDrawNanos < 0L) 0.0 else ((now - lastDrawNanos) / 1_000_000_000.0).coerceIn(0.0, 0.05)
    lastDrawNanos = now
    time += (dt * timeScale).toFloat()

    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    GLES30.glUseProgram(drawProgram)

    GLES30.glUniformMatrix3fv(matrixHandle, 1, false, glMatrixValues, 0)
    GLES30.glUniform1f(resetHandle, if (firstDraw) 1f else 0f)
    GLES30.glUniform1f(timeHandle, time)
    GLES30.glUniform1f(deltaTimeHandle, (dt * timeScale).toFloat())
    GLES30.glUniform1f(particlesCountHandle, particlesCount.toFloat())
    GLES30.glUniform3f(gridSizeHandle, gridWidth.toFloat(), gridHeight.toFloat(), gridSize)
    GLES30.glUniform2f(offsetHandle, 0f, 0f)
    GLES30.glUniform1f(scaleHandle, 1.0f)
    GLES30.glUniform1f(uvOffsetHandle, 0.62f)
    GLES30.glUniform2f(rectSizeHandle, surfaceWidth.toFloat(), surfaceHeight.toFloat())
    GLES30.glUniform1f(seedHandle, seed)
    GLES30.glUniform1f(densityHandle, density)
    GLES30.glUniform1f(longevityHandle, longevity)

    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
    GLES30.glUniform1i(textureHandle, 0)

    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[currentBuffer])
    GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 28, 0)
    GLES30.glEnableVertexAttribArray(0)
    GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 28, 8)
    GLES30.glEnableVertexAttribArray(1)
    GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 28, 16)
    GLES30.glEnableVertexAttribArray(2)
    GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, 28, 24)
    GLES30.glEnableVertexAttribArray(3)

    GLES30.glBindBufferBase(GLES30.GL_TRANSFORM_FEEDBACK_BUFFER, 0, buffers[1 - currentBuffer])
    GLES30.glBeginTransformFeedback(GLES30.GL_POINTS)
    GLES30.glDrawArrays(GLES30.GL_POINTS, 0, particlesCount)
    GLES30.glEndTransformFeedback()

    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    GLES30.glBindBuffer(GLES30.GL_TRANSFORM_FEEDBACK_BUFFER, 0)

    val wasFirst = firstDraw
    firstDraw = false
    currentBuffer = 1 - currentBuffer

    val swapped = runCatching { eglInstance.eglSwapBuffers(eglDisplay, eglSurface) }.getOrDefault(false)
    if (!swapped) {
      notifyStarted()
      notifyFinished()
      killInternal()
      return
    }
    if (wasFirst) {
      notifyStarted()
    }

    if (time > longevity + 0.85f) {
      notifyFinished()
      killInternal()
    }
  }

  private fun notifyStarted() {
    if (startedNotified.compareAndSet(false, true)) {
      onMain { request.onFirstFrameDrawn() }
    }
  }

  private fun notifyFinished() {
    if (finishedNotified.compareAndSet(false, true)) {
      onMain { request.onFinished() }
    }
  }

  private fun killInternal() {
    if (!alive.compareAndSet(true, false)) return
    running = false
    runCatching {
      if (buffers[0] != 0 || buffers[1] != 0) GLES30.glDeleteBuffers(2, buffers, 0)
      if (texture[0] != 0) GLES30.glDeleteTextures(1, texture, 0)
      if (drawProgram != 0) {
        GLES30.glDeleteProgram(drawProgram)
        drawProgram = 0
      }
      egl?.let { e ->
        if (eglDisplay != EGL10.EGL_NO_DISPLAY) {
          e.eglMakeCurrent(eglDisplay, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
          if (eglSurface != EGL10.EGL_NO_SURFACE) e.eglDestroySurface(eglDisplay, eglSurface)
          if (eglContext != EGL10.EGL_NO_CONTEXT) e.eglDestroyContext(eglDisplay, eglContext)
          e.eglTerminate(eglDisplay)
        }
      }
    }
    runCatching { surfaceTexture.release() }
    notifyStarted()
    notifyFinished()
    quitSafely()
  }

  companion object {
    private const val TAG = "KangTelegramThanos"
    private const val MSG_DRAW = 1
  }
}
