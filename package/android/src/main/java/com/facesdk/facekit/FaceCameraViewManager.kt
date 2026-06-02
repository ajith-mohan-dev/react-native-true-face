package com.facesdk.facekit

import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp

class FaceCameraViewManager : SimpleViewManager<FaceCameraView>() {

    override fun getName(): String = "FaceCameraView"

    override fun createViewInstance(reactContext: ThemedReactContext): FaceCameraView {
        return FaceCameraView(reactContext)
    }

    @ReactProp(name = "cameraLens", defaultInt = 0)
    fun setCameraLens(view: FaceCameraView, lens: Int) {
        view.cameraLens = lens
    }

    @ReactProp(name = "livenessLevel", defaultInt = 1)
    fun setLivenessLevel(view: FaceCameraView, level: Int) {
        view.livenessLevel = level
    }

    override fun onDropViewInstance(view: FaceCameraView) {
        view.cleanup()
        super.onDropViewInstance(view)
    }
}
