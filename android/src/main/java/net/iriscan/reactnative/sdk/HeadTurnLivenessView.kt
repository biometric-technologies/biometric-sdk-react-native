package net.iriscan.reactnative.sdk

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.util.Size
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.WritableMap
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.UIManagerHelper
import com.facebook.react.uimanager.events.Event
import net.iriscan.sdk.BiometricSdkFactory
import net.iriscan.sdk.face.ColourChallenge
import net.iriscan.sdk.face.HeadTurnLivenessCheck
import net.iriscan.sdk.face.HeadTurnLivenessState
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The head-turn liveness check on the camera stream: a camera preview that runs the SDK's
 * [HeadTurnLivenessCheck] on every frame at the camera's own rate, fills itself with the colour of the light
 * sequence on the front camera and switches the torch on the back camera. JavaScript gets the prompt to show
 * (onProgress) and the outcome (onResult). The app must hold the camera permission.
 */
class HeadTurnLivenessView(private val context: ThemedReactContext) : FrameLayout(context) {
  private val preview = PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
  private val overlay = View(context).apply { visibility = GONE }
  private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
  private var provider: ProcessCameraProvider? = null
  private var camera: Camera? = null
  private var front = true
  private var active = false
  private var serverChallenge: String? = null

  // read and written on the analysis thread only
  private var check: HeadTurnLivenessCheck? = null
  private var lastProgress: String? = null
  private var lastTorch = false
  private var lastColour: ColourChallenge.Colour? = null
  private var frames = 0
  private var totalNanos = 0L
  private var maxNanos = 0L

  init {
    addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  fun setCamera(value: String?) {
    val f = value != "back"
    if (f == front) return
    front = f
    if (active) bindCamera()
  }

  /** Carried into the check's summary; set it before active becomes true. */
  fun setServerChallenge(value: String?) {
    serverChallenge = value
  }

  fun setActive(value: Boolean) {
    if (value == active) return
    active = value
    if (value) start() else stop()
  }

  private fun start() {
    val c = try {
      val sdk = BiometricSdkFactory.getInstance() ?: throw IllegalStateException("configure the SDK first")
      sdk.face().livenessHeadTurn().start(serverChallenge)
    } catch (e: Exception) {
      active = false
      emitResult("ERROR", e.message)
      return
    }
    // the light sequence and the turns run for several seconds without a touch: keep the screen on meanwhile
    keepScreenOn = true
    analysisExecutor.execute {
      check = c
      lastProgress = null
      lastTorch = false
      lastColour = null
      frames = 0
      totalNanos = 0L
      maxNanos = 0L
    }
    bindCamera()
  }

  private fun stop() {
    analysisExecutor.execute { check = null }
    showLight(null, false)
    keepScreenOn = false
    provider?.unbindAll()
    camera = null
  }

  private fun bindCamera() {
    val owner = context.currentActivity as? LifecycleOwner
    if (owner == null) {
      emitResult("ERROR", "the activity is not a LifecycleOwner")
      return
    }
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      if (!active) return@addListener
      val p = future.get()
      provider = p
      p.unbindAll()
      // the evaluation used frames of about 640 x 480; DenseFlow's cost grows with the area
      val resolution = ResolutionSelector.Builder()
        .setResolutionStrategy(
          ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
        )
        .build()
      val analysis = ImageAnalysis.Builder()
        .setResolutionSelector(resolution)
        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
      analysis.setAnalyzer(analysisExecutor) { analyze(it) }
      val previewUseCase = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
      val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
      try {
        camera = p.bindToLifecycle(owner, selector, previewUseCase, analysis)
      } catch (e: Exception) {
        emitResult("ERROR", e.message)
      }
    }, ContextCompat.getMainExecutor(context))
  }

  private fun analyze(image: ImageProxy) {
    val c = check
    if (c == null) {
      image.close()
      return
    }
    val started = System.nanoTime()
    val bitmap: Bitmap
    val timestampMillis: Long
    try {
      bitmap = upright(image.toBitmap(), image.imageInfo.rotationDegrees)
      timestampMillis = image.imageInfo.timestamp / 1_000_000
    } finally {
      image.close()
    }
    val state = try {
      c.onFrame(bitmap, timestampMillis)
    } catch (e: Exception) {
      check = null
      post { showLight(null, false) }
      emitResult("ERROR", e.message)
      return
    }
    // conversion and the check on this thread, for the time per frame on the phone (L7)
    val spent = System.nanoTime() - started
    frames++
    totalNanos += spent
    if (spent > maxNanos) maxNanos = spent
    val colour = c.screenColour
    val torch = c.torchOn
    if (colour != lastColour || torch != lastTorch) {
      lastColour = colour
      lastTorch = torch
      post { showLight(colour, torch) }
    }
    if (state != HeadTurnLivenessState.IN_PROGRESS) {
      check = null
      post { showLight(null, false) }
      emitResult(state.name, null, timing(), scores(c), integrity(c))
      return
    }
    val direction = c.currentDirection
    val key = "$direction ${c.waitingForStraight} ${c.inLightPhase}"
    if (key != lastProgress) {
      lastProgress = key
      emitProgress(direction, c.waitingForStraight, c.inLightPhase)
    }
  }

  /** Main thread: the light of the sequence, or none. */
  private fun showLight(colour: ColourChallenge.Colour?, torch: Boolean) {
    if (colour == null) {
      overlay.visibility = GONE
    } else {
      overlay.setBackgroundColor(
        when (colour) {
          ColourChallenge.Colour.RED -> Color.RED
          ColourChallenge.Colour.GREEN -> Color.GREEN
          ColourChallenge.Colour.BLUE -> Color.BLUE
        }
      )
      overlay.visibility = VISIBLE
    }
    context.currentActivity?.window?.let { window ->
      val attributes = window.attributes
      attributes.screenBrightness =
        if (colour != null) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
      window.attributes = attributes
    }
    camera?.let { if (it.cameraInfo.hasFlashUnit()) it.cameraControl.enableTorch(torch) }
  }

  private fun emitProgress(direction: Int?, waitingForStraight: Boolean, inLightPhase: Boolean) {
    val map = Arguments.createMap()
    if (direction == null) map.putNull("direction") else map.putString("direction", DIRECTIONS[direction])
    map.putBoolean("waitingForStraight", waitingForStraight)
    map.putBoolean("inLightPhase", inLightPhase)
    emit(EVENT_PROGRESS, map)
  }

  /** Frames analysed in this check and the time each took on the analysis thread. */
  private fun timing(): WritableMap = Arguments.createMap().apply {
    putInt("frames", frames)
    putDouble("meanFrameMillis", if (frames == 0) 0.0 else totalNanos / 1e6 / frames)
    putDouble("maxFrameMillis", maxNanos / 1e6)
  }

  /** The scores behind the decision, for setting thresholds from own captures; null for a missing score. */
  private fun scores(c: HeadTurnLivenessCheck): WritableMap = Arguments.createMap().apply {
    val parallax = Arguments.createArray()
    for (s in c.parallaxScores) if (s.isNaN()) parallax.pushNull() else parallax.pushDouble(s)
    putArray("parallax", parallax)
    val light = c.lightScore
    if (light == null || light.isNaN()) putNull("light") else putDouble("light", light)
  }

  /** The integrity signals, and the summary with its SHA-256 for a platform attestation. */
  private fun integrity(c: HeadTurnLivenessCheck): WritableMap = Arguments.createMap().apply {
    val signals = Arguments.createArray()
    for (s in c.integritySignals) signals.pushString(s)
    putArray("signals", signals)
    val summary = c.summary()
    putString("summary", summary)
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(summary.toByteArray(Charsets.UTF_8))
    putString("summarySha256", digest.joinToString("") { "%02x".format(it) })
  }

  private fun emitResult(
    result: String,
    message: String?,
    timing: WritableMap? = null,
    scores: WritableMap? = null,
    integrity: WritableMap? = null,
  ) {
    val map = Arguments.createMap()
    map.putString("result", result)
    if (message != null) map.putString("message", message)
    if (timing != null) map.putMap("timing", timing)
    if (scores != null) map.putMap("scores", scores)
    if (integrity != null) map.putMap("integrity", integrity)
    emit(EVENT_RESULT, map)
  }

  private fun emit(name: String, data: WritableMap) {
    val tag = id
    val dispatcher = UIManagerHelper.getEventDispatcherForReactTag(context, tag) ?: return
    dispatcher.dispatchEvent(HeadTurnEvent(UIManagerHelper.getSurfaceId(context), tag, name, data))
  }

  override fun onDetachedFromWindow() {
    super.onDetachedFromWindow()
    if (active) {
      active = false
      stop()
    }
  }

  /** Releases the analysis thread; the view cannot be used after this. */
  fun dispose() {
    stop()
    analysisExecutor.shutdown()
  }

  private class HeadTurnEvent(surfaceId: Int, viewTag: Int, private val name: String, private val data: WritableMap) :
    Event<HeadTurnEvent>(surfaceId, viewTag) {
    override fun getEventName() = name
    override fun getEventData() = data
  }

  companion object {
    const val EVENT_PROGRESS = "topHeadTurnProgress"
    const val EVENT_RESULT = "topHeadTurnResult"
    private val DIRECTIONS = arrayOf("STRAIGHT", "LEFT", "RIGHT", "UP", "DOWN")

    private fun upright(bitmap: Bitmap, degrees: Int): Bitmap {
      if (degrees == 0) return bitmap
      val m = Matrix().apply { postRotate(degrees.toFloat()) }
      return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }
  }
}
