import { useFrameProcessor } from 'react-native-vision-camera';
import { useTensorflowModel } from 'react-native-fast-tflite';
import { useSharedValue, runOnJS } from 'react-native-reanimated';
import type { DetectedFace } from '../utils/imageProcessing';

export interface LivenessResult {
  isLive: boolean;
  confidence: number;
  fakeScore: number;
  realScore: number;
}

/**
 * Use liveness detection on camera frames
 * 
 * @param threshold - Minimum confidence score to consider face as real (default: 0.85)
 * @param onResult - Callback when liveness is detected
 * @param skipFrames - Process every Nth frame (default: 3)
 */
export function useLivenessDetection(
  threshold: number = 0.85,
  onResult?: (result: LivenessResult) => void,
  skipFrames: number = 3
) {
  const frameCount = useSharedValue(0);
  
  // NOTE: Liveness model must be downloaded separately
  // See MODEL_DOWNLOAD.md for instructions on downloading silent_face_anti_spoofing.tflite
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const livenessModel: any = null; // Disabled until liveness model is bundled
  // const livenessModel = useTensorflowModel(
  //   require('../../ios/facesdk/silent_face_anti_spoofing.tflite')
  // );

  const frameProcessor = useFrameProcessor((frame) => {
    'worklet';
    
    // Skip frames for performance
    frameCount.value++;
    if (frameCount.value % skipFrames !== 0) {
      return;
    }

    // Check if model is loaded
    if (!livenessModel || !livenessModel.state || livenessModel.state !== 'loaded') {
      return;
    }

    try {
      // Get frame as RGB array
      const frameData = frame.toArrayBuffer();
      
      // TODO: Preprocess frame to 80x80x3 for liveness model
      // This requires native preprocessing or a JavaScript implementation
      // For now, we'll use a placeholder
      
      // Run liveness model
      const output = livenessModel.model.runSync([new Float32Array(frameData)]);
      
      if (output && output.length > 0) {
        // Model outputs [fake_score, real_score]
        const scores = output[0];
        const fakeScore = Number(scores[0]);
        const realScore = Number(scores[1]);
        
        // Higher real score means it's a real face
        const isLive = realScore > threshold && realScore > fakeScore;
        
        const result: LivenessResult = {
          isLive,
          confidence: realScore,
          fakeScore,
          realScore,
        };
        
        // Call the callback on JS thread
        if (onResult) {
          runOnJS(onResult)(result);
        }
      }
    } catch (error) {
      console.error('Liveness detection error:', error);
    }
  }, [livenessModel, threshold, skipFrames, onResult]);

  return {
    frameProcessor,
    modelState: livenessModel?.state,
  };
}

/**
 * Simple liveness check function for frame processor
 * Returns true if the face appears to be real
 */
export function checkLiveness(
  model: any,
  frameData: any,
  threshold: number = 0.85
): LivenessResult {
  'worklet';
  
  try {
    // Run the model
    const output = model.runSync([frameData]);
    
    if (output && output.length > 0) {
      const scores = output[0];
      const fakeScore = scores[0] || 0;
      const realScore = scores[1] || 0;
      
      const isLive = realScore > threshold && realScore > fakeScore;
      
      return {
        isLive,
        confidence: realScore,
        fakeScore,
        realScore,
      };
    }
  } catch (error) {
    console.error('Liveness check error:', error);
  }
  
  return {
    isLive: false,
    confidence: 0,
    fakeScore: 0,
    realScore: 0,
  };
}
