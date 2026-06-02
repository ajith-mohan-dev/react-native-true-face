import { useFrameProcessor } from 'react-native-vision-camera';
import { useTensorflowModel } from 'react-native-fast-tflite';
import { useSharedValue, runOnJS } from 'react-native-reanimated';
import type { DetectedFace } from '../utils/imageProcessing';
import { MobileFaceNetModel } from '../assets/models';

export interface FaceEmbedding {
  embedding: number[]; // 192-dimensional vector
  confidence: number;
  face: DetectedFace;
}

/**
 * Use face recognition on camera frames
 * Generates face embeddings for identification
 * 
 * @param onEmbedding - Callback when embedding is generated
 * @param skipFrames - Process every Nth frame (default: 5)
 */
export function useFaceRecognition(
  onEmbedding?: (result: FaceEmbedding) => void,
  skipFrames: number = 5
) {
  const frameCount = useSharedValue(0);
  const recognitionModel = useTensorflowModel(MobileFaceNetModel);

  const frameProcessor = useFrameProcessor((frame) => {
    'worklet';
    
    // Skip frames for performance
    frameCount.value++;
    if (frameCount.value % skipFrames !== 0) {
      return;
    }

    // Check if model is loaded
    if (!recognitionModel || !recognitionModel.state || recognitionModel.state !== 'loaded') {
      return;
    }

    try {
      // Get frame data
      const frameData = frame.toArrayBuffer();
      
      // TODO: Preprocess frame to 112x112x3 for MobileFaceNet
      // This requires native preprocessing or a JavaScript implementation
      
      // Run recognition model
      const output = recognitionModel.model.runSync([new Float32Array(frameData)]);
      
      if (output && output.length > 0) {
        // Model outputs 192-dimensional embedding
        const embedding = Array.from(output[0] as Float32Array).map(Number);
        
        const result: FaceEmbedding = {
          embedding,
          confidence: 1.0, // MobileFaceNet doesn't output confidence
          face: {
            box: {
              x: 0,
              y: 0,
              width: frame.width,
              height: frame.height,
            },
            confidence: 1.0,
          },
        };
        
        // Call the callback on JS thread
        if (onEmbedding) {
          runOnJS(onEmbedding)(result);
        }
      }
    } catch (error) {
      console.error('Face recognition error:', error);
    }
  }, [recognitionModel, skipFrames, onEmbedding]);

  return {
    frameProcessor,
    modelState: recognitionModel?.state,
  };
}

/**
 * Extract face embedding from preprocessed face data
 */
export function extractEmbedding(
  model: any,
  faceData: any
): number[] | null {
  'worklet';
  
  try {
    // Run the model
    const output = model.runSync([faceData]);
    
    if (output && output.length > 0) {
      return Array.from(output[0]);
    }
  } catch (error) {
    console.error('Embedding extraction error:', error);
  }
  
  return null;
}

/**
 * Normalize embedding vector (L2 normalization)
 */
export function normalizeEmbedding(embedding: number[]): number[] {
  'worklet';
  
  let sum = 0;
  for (let i = 0; i < embedding.length; i++) {
    sum += embedding[i] * embedding[i];
  }
  
  const norm = Math.sqrt(sum);
  
  if (norm === 0) {
    return embedding;
  }
  
  return embedding.map(val => val / norm);
}
