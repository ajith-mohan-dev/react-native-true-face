import { useTensorflowModel } from 'react-native-fast-tflite';
import { MobileFaceNetModel } from '../assets/models';

/**
 * Hook to load the MobileFaceNet recognition model (bundled with the package)
 */
export function useFaceRecognitionModel() {
  const model = useTensorflowModel(MobileFaceNetModel);
  return model;
}

/**
 * Hook to load the Silent Face Anti-Spoofing liveness model
 * 
 * NOTE: This model must be downloaded separately.
 * See MODEL_DOWNLOAD.md for instructions on downloading silent_face_anti_spoofing.tflite
 * Until the model is available, this returns null.
 */
export function useLivenessModel() {
  // TODO: Uncomment when model is downloaded and placed in correct directories
  // const model = useTensorflowModel(\n  //   Platform.OS === 'ios'
  //     ? require('../../ios/facesdk/silent_face_anti_spoofing.tflite')
  //     : { uri: `asset://${MODEL_PATHS.liveness}` }
  // );
  
  // return model;
  return null; // Disabled until model is available
}

/**
 * Model input/output specifications
 */
export const MODEL_SPECS = {
  mobileFaceNet: {
    inputShape: [1, 112, 112, 3], // [batch, height, width, channels]
    outputShape: [1, 192], // 192-dimensional embedding
    inputRange: [0, 255], // Pixel value range
  },
  liveness: {
    inputShape: [1, 80, 80, 3],
    outputShape: [1, 2], // [fake_score, real_score]
    inputRange: [0, 255],
  },
};

/**
 * Get model information
 */
export function getModelInfo(modelType: 'recognition' | 'liveness') {
  if (modelType === 'recognition') {
    return MODEL_SPECS.mobileFaceNet;
  }
  return MODEL_SPECS.liveness;
}
