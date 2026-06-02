// Polyfills
import './polyfills';

// Legacy exports (original implementation)
export {FaceSDK} from './FaceSDKModule';
export {FaceCameraView} from './FaceCameraView';
export type {
  FaceData,
  StoredPerson,
  RecognitionResult,
  FaceCameraViewProps,
} from './types';

// Modern Vision Camera implementation
export { FaceCamera } from './components/FaceCamera';
export { FaceStorage, faceLibrary } from './storage/FaceLibrary';
export { useLivenessDetection } from './processors/livenessProcessor';
export { useFaceRecognition } from './processors/recognitionProcessor';

// Utilities
export {
  cosineSimilarity,
  euclideanDistance,
  embeddingToBase64,
  base64ToEmbedding,
  validateFacePose,
} from './utils/imageProcessing';
export type {
  FacePoseThresholds,
  FacePoseValidation,
} from './utils/imageProcessing';

// Additional types
export type { LivenessResult } from './processors/livenessProcessor';
export type { FaceEmbedding } from './processors/recognitionProcessor';
export type { StoredPerson as StoredPersonV2, MatchResult } from './storage/FaceLibrary';
export type { DetectedFace, FaceBox } from './utils/imageProcessing';

