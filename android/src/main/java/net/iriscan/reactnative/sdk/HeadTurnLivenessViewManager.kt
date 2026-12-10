package net.iriscan.reactnative.sdk

import com.facebook.react.common.MapBuilder
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp

class HeadTurnLivenessViewManager : SimpleViewManager<HeadTurnLivenessView>() {
  override fun getName() = NAME

  override fun createViewInstance(context: ThemedReactContext) = HeadTurnLivenessView(context)

  @ReactProp(name = "camera")
  fun setCamera(view: HeadTurnLivenessView, value: String?) = view.setCamera(value)

  @ReactProp(name = "serverChallenge")
  fun setServerChallenge(view: HeadTurnLivenessView, value: String?) = view.setServerChallenge(value)

  @ReactProp(name = "active", defaultBoolean = false)
  fun setActive(view: HeadTurnLivenessView, value: Boolean) = view.setActive(value)

  override fun onDropViewInstance(view: HeadTurnLivenessView) {
    view.dispose()
    super.onDropViewInstance(view)
  }

  override fun getExportedCustomDirectEventTypeConstants(): Map<String, Any> = MapBuilder.of(
    HeadTurnLivenessView.EVENT_PROGRESS, MapBuilder.of("registrationName", "onProgress"),
    HeadTurnLivenessView.EVENT_RESULT, MapBuilder.of("registrationName", "onResult"),
  )

  companion object {
    const val NAME = "HeadTurnLivenessView"
  }
}
