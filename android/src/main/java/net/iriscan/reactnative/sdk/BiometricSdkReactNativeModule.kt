package net.iriscan.reactnative.sdk

import android.graphics.BitmapFactory
import android.util.Base64
import com.facebook.react.bridge.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.iriscan.sdk.BiometricSdkFactory
import net.iriscan.sdk.core.io.HashMethod
import net.iriscan.sdk.face.*

class BiometricSdkReactNativeModule(reactContext: ReactApplicationContext) :
  ReactContextBaseJavaModule(reactContext) {

  override fun getName(): String {
    return NAME
  }

  @ReactMethod
  fun configure(config: ReadableMap, promise: Promise) {
    CoroutineScope(Dispatchers.IO).launch {
      try {
        var configBuilder = BiometricSdkFactory.configBuilder()
          .withContext(reactApplicationContext)
        if (config.hasKey("withFace")) {
          val encoderFaceNetConfig = config.getMap("withFace")!!.getMap("encoder")!!.getMap("tfModel")!!
          val matcherConfig = config.getMap("withFace")!!.getMap("matcher")!!
          val modelChecksum = encoderFaceNetConfig.getString("modelChecksum")
          val encoderProperties = FaceEncodeProperties(
            tfModel = FaceNetModelConfiguration(
              path = encoderFaceNetConfig.getString("path")!!,
              inputHeight = encoderFaceNetConfig.getInt("inputHeight"),
              inputWidth = encoderFaceNetConfig.getInt("inputWidth"),
              outputLength = encoderFaceNetConfig.getInt("outputLength"),
              modelChecksum = modelChecksum,
              modelChecksumMethod = if (modelChecksum != null) HashMethod.SHA256 else null,
              overrideCacheOnWrongChecksum = true
            )
          )
          var livenessProperties: FaceLivenessDetectionProperties? = null
          val livenessPhotoConfig = config.getMap("withFace")!!.getMap("liveness")?.getMap("photo")
          if (livenessPhotoConfig != null) {
            val livenessModelChecksum = livenessPhotoConfig.getString("modelChecksum")
            livenessProperties = FaceLivenessDetectionProperties(
              photo = LivenessModelPhotoConfiguration(
                path = livenessPhotoConfig.getString("path")!!,
                inputHeight = livenessPhotoConfig.getInt("inputHeight"),
                inputWidth = livenessPhotoConfig.getInt("inputWidth"),
                threshold = livenessPhotoConfig.getDouble("threshold"),
                modelChecksum = livenessModelChecksum,
                modelChecksumMethod = if (livenessModelChecksum != null) HashMethod.SHA256 else null,
                overrideCacheOnWrongChecksum = true
              ),
              position = livenessProperties?.position
            )
          }
          val livenessDirectionConfig = config.getMap("withFace")!!.getMap("liveness")?.getMap("direction")
          if (livenessDirectionConfig != null) {
            livenessProperties = FaceLivenessDetectionProperties(
              photo = livenessProperties?.photo,
              position = LivenessModelPositionConfiguration(threshold = livenessDirectionConfig.getDouble("threshold"))
            )
          }
          val headTurnConfig = config.getMap("withFace")!!.getMap("liveness")?.getMap("headTurn")
          if (headTurnConfig != null) {
            livenessProperties = FaceLivenessDetectionProperties(
              photo = livenessProperties?.photo,
              position = livenessProperties?.position,
              headTurn = headTurnProperties(headTurnConfig)
            )
          }
          configBuilder = configBuilder
            .withFace(
              extractor = FaceExtractProperties(),
              encoder = encoderProperties,
              matcher = FaceMatchProperties(threshold = matcherConfig.getDouble("threshold")),
              liveness = livenessProperties
            )
        }
        BiometricSdkFactory.initialize(config = configBuilder.build())
        promise.resolve(null)
      } catch (ex: Exception) {
        promise.reject(ex)
      }
    }
  }

  @ReactMethod
  fun faceExtractAndEncode(b64Img: String, promise: Promise) {
    val instance = BiometricSdkFactory.getInstance()!!
    val imageData = Base64.decode(b64Img, Base64.DEFAULT)
    val bitmap = BitmapFactory.decodeByteArray(imageData, 0, imageData.size)
    val template = instance.face().encoder().extractAndEncode(bitmap)
    if (template != null) {
      val templateStr = Base64.encodeToString(template, Base64.DEFAULT)
      promise.resolve(templateStr)
    } else {
      promise.reject("FACE_EXTRACT_ERROR", "No biometrics were found on image")
    }
  }

  @ReactMethod
  fun faceCompare(b64Template1: String, b64Template2: String, promise: Promise) {
    val instance = BiometricSdkFactory.getInstance()!!
    val template1 = Base64.decode(b64Template1, Base64.DEFAULT)
    val template2 = Base64.decode(b64Template2, Base64.DEFAULT)
    val match = instance.face().matcher().matches(template1, template2)
    promise.resolve(match)
  }

  @ReactMethod
  fun faceScore(b64Template1: String, b64Template2: String, promise: Promise) {
    val instance = BiometricSdkFactory.getInstance()!!
    val template1 = Base64.decode(b64Template1, Base64.DEFAULT)
    val template2 = Base64.decode(b64Template2, Base64.DEFAULT)
    val score = instance.face().matcher().matchScore(template1, template2)
    promise.resolve(score)
  }

  @ReactMethod
  fun livenessValidate(b64Img: String, promise: Promise) {
    val instance = BiometricSdkFactory.getInstance()!!
    val imageData = Base64.decode(b64Img, Base64.DEFAULT)
    val bitmap = BitmapFactory.decodeByteArray(imageData, 0, imageData.size)
    val result = instance.face().livenessPhoto().extractAndValidate(bitmap)
    promise.resolve(result)
  }

  @ReactMethod
  fun livenessScore(b64Img: String, promise: Promise) {
    val instance = BiometricSdkFactory.getInstance()!!
    val imageData = Base64.decode(b64Img, Base64.DEFAULT)
    val bitmap = BitmapFactory.decodeByteArray(imageData, 0, imageData.size)
    val score = instance.face().livenessPhoto().extractAndScore(bitmap)
    promise.resolve(score)
  }

  @ReactMethod
  fun livenessGetDirection(b64Img: String, promise: Promise) {
    val instance = BiometricSdkFactory.getInstance()!!
    val imageData = Base64.decode(b64Img, Base64.DEFAULT)
    val bitmap = BitmapFactory.decodeByteArray(imageData, 0, imageData.size)
    val direction = instance.face().livenessPosition().detectPosition(bitmap)
    promise.resolve(direction)
  }

  companion object {
    const val NAME = "BiometricSdkReactNative"

    /** withFace.liveness.headTurn of the JavaScript configuration (HeadTurnConfig in src/index.tsx). */
    fun headTurnProperties(c: ReadableMap): HeadTurnLivenessProperties {
      val mesh = c.getMap("faceMesh") ?: throw IllegalArgumentException("headTurn.faceMesh is required")
      val meshChecksum = if (mesh.hasKey("modelChecksum")) mesh.getString("modelChecksum") else null
      val light = if (c.hasKey("light")) c.getMap("light") else null
      val integrity = if (c.hasKey("integrity")) c.getMap("integrity") else null
      fun flag(name: String) = integrity != null && integrity.hasKey(name) && integrity.getBoolean(name)
      return HeadTurnLivenessProperties(
        faceMesh = FaceMeshModelConfiguration(
          path = mesh.getString("path")!!,
          modelChecksum = meshChecksum,
          modelChecksumMethod = if (meshChecksum != null) HashMethod.SHA256 else null,
          overrideCacheOnWrongChecksum = if (meshChecksum != null) true else null
        ),
        parallaxThreshold = c.getDouble("parallaxThreshold"),
        turnDegrees = if (c.hasKey("turnDegrees")) c.getDouble("turnDegrees") else 20.0,
        steps = if (c.hasKey("steps")) c.getInt("steps") else 3,
        stepTimeoutMillis = if (c.hasKey("stepTimeoutMillis")) c.getDouble("stepTimeoutMillis").toLong() else 4000L,
        light = light?.let {
          HeadTurnLightProperties(
            source = when (it.getString("source")) {
              "screenColour" -> HeadTurnLightSource.SCREEN_COLOUR
              "torch" -> HeadTurnLightSource.TORCH
              else -> throw IllegalArgumentException("headTurn.light.source must be screenColour or torch")
            },
            threshold = it.getDouble("threshold")
          )
        },
        integrity = CaptureIntegrityProperties(
          rejectCompromisedDevice = flag("rejectCompromisedDevice"),
          rejectIrregularFrames = flag("rejectIrregularFrames")
        )
      )
    }
  }
}
