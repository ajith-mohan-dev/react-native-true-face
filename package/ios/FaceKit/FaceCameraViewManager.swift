import React

@objc(FaceCameraViewManager)
class FaceCameraViewManager: RCTViewManager {
    
    static var shared: FaceCameraViewManager?
    private var currentView: FaceCameraViewIOS?
    
    override init() {
        super.init()
        FaceCameraViewManager.shared = self
    }
    
    override func view() -> UIView! {
        let view = FaceCameraViewIOS()
        currentView = view
        
        view.onFaceDetected = { [weak self] faces in
            self?.emitFaceEvent(faces)
        }
        
        return view
    }
    
    override static func requiresMainQueueSetup() -> Bool {
        return true
    }
    
    func getView() -> FaceCameraViewIOS? {
        return currentView
    }
    
    private func emitFaceEvent(_ faces: [[String: Any]]) {
        guard let bridge = self.bridge,
              let module = bridge.module(for: FaceSDKModule.self) as? FaceSDKModule else {
            return
        }
        module.sendEvent(withName: "onFaceDetected", body: faces)
    }
}
