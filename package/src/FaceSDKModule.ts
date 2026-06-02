import {NativeModules, NativeEventEmitter} from 'react-native';
import type {FaceData} from './types';

const {FaceSDKModule: NativeFaceSDK} = NativeModules;

if (!NativeFaceSDK) {
  throw new Error(
    'FaceSDKModule native module is not linked. Make sure you ran pod install (iOS) or rebuilt the app.',
  );
}

const eventEmitter = new NativeEventEmitter(NativeFaceSDK);

export const FaceSDK = {
  initSDK: (): Promise<number> => NativeFaceSDK.initSDK(),

  extractFaces: (imageUri: string): Promise<FaceData[]> =>
    NativeFaceSDK.extractFaces(imageUri),

  similarityCalculation: (
    template1: string,
    template2: string,
  ): Promise<number> =>
    NativeFaceSDK.similarityCalculation(template1, template2),

  startCamera: (): Promise<number> => NativeFaceSDK.startCamera(),

  stopCamera: (): Promise<number> => NativeFaceSDK.stopCamera(),

  setLivenessLevel: (level: number): Promise<number> =>
    NativeFaceSDK.setLivenessLevel(level),

  /**
   * Validates and captures the face currently visible in the camera.
   * Call this when the user taps the register/enroll button.
   *
   * Resolves with FaceData on success.
   * Rejects with code "ENROLLMENT_REJECTED" and a reason string — display it to the user:
   *   - "lower_face_occluded"    → "Please remove any hand or mask covering your face"
   *   - "eye_occluded"           → "Please uncover your eyes"
   *   - "face_occluded"          → "Please uncover your face"
   *   - "eyes_not_open"          → "Please open your eyes"
   *   - "face_turned_left/right" → "Please look straight at the camera"
   *   - "face_tilted_up/down"    → "Please level your head"
   *   - "head_leaning"           → "Please keep your head upright"
   *   - "face_too_small"         → "Please move closer to the camera"
   *   - "face_too_close_to_edge" → "Please centre your face in the frame"
   *   - "eyes_not_detected"      → "Eyes not visible — please face the camera"
   *   - "liveness_check_failed"  → "Liveness check failed — please try again"
   */
  captureEnrollmentFrame: (): Promise<FaceData> =>
    NativeFaceSDK.captureEnrollmentFrame(),

  onFaceDetected: (callback: (faces: FaceData[]) => void) => {
    console.log('FaceSDK: Setting up onFaceDetected listener');
    const subscription = eventEmitter.addListener(
      'onFaceDetected',
      (event: {faces: FaceData[]}) => {
        const faces = event?.faces ?? [];
        console.log('FaceSDK: onFaceDetected event received, faces:', faces.length);
        callback(faces);
      },
    );
    return subscription;
  },
};

export default FaceSDK;
