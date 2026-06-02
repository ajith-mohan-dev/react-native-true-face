import React, { useCallback, useEffect, useState } from 'react';
import { StyleSheet, View, Text, type ViewStyle } from 'react-native';
import { Camera, useCameraDevice, useFrameProcessor } from 'react-native-vision-camera';
import { useTensorflowModel } from 'react-native-fast-tflite';
import { useSharedValue, runOnJS } from 'react-native-reanimated';
import type { LivenessResult } from '../processors/livenessProcessor';
import type { FaceEmbedding } from '../processors/recognitionProcessor';
import type { MatchResult } from '../storage/FaceLibrary';
import { faceLibrary } from '../storage/FaceLibrary';
import { MobileFaceNetModel } from '../assets/models';

export interface FaceCameraProps {
  style?: ViewStyle;
  /** Enable or disable liveness detection (default: true) */
  enableLiveness?: boolean;
  /** Enable or disable face recognition (default: true) */
  enableRecognition?: boolean;
  /** Liveness threshold (0-1, default: 0.85) */
  livenessThreshold?: number;
  /** Recognition threshold (0-1, default: 0.75) */
  recognitionThreshold?: number;
  /** Camera facing: 'front' or 'back' (default: 'front') */
  cameraFacing?: 'front' | 'back';
  /** Process every Nth frame (default: 3) */
  skipFrames?: number;
  /** Callback when liveness is detected */
  onLivenessDetected?: (result: LivenessResult) => void;
  /** Callback when face embedding is extracted */
  onFaceEmbedding?: (result: FaceEmbedding) => void;
  /** Callback when face is identified from library */
  onFaceIdentified?: (match: MatchResult | null) => void;
  /** Show debug overlay (default: false) */
  showDebug?: boolean;
}

export const FaceCamera: React.FC<FaceCameraProps> = ({
  style,
  enableLiveness = true,
  enableRecognition = true,
  livenessThreshold = 0.85,
  recognitionThreshold = 0.75,
  cameraFacing = 'front',
  skipFrames = 3,
  onLivenessDetected,
  onFaceEmbedding,
  onFaceIdentified,
  showDebug = false,
}) => {
  const [hasPermission, setHasPermission] = useState(false);
  const [isActive, setIsActive] = useState(true);
  const [debugInfo, setDebugInfo] = useState('Initializing...');

  const device = useCameraDevice(cameraFacing);
  const frameCount = useSharedValue(0);

  // Load models
  // NOTE: Liveness model must be downloaded separately
  // See MODEL_DOWNLOAD.md for instructions
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const livenessModel: any = null; // Disabled until liveness model is bundled
  // const livenessModel = useTensorflowModel(
  //   enableLiveness
  //     ? require('../../ios/facesdk/silent_face_anti_spoofing.tflite')
  //     : null
  // );

  const recognitionModel = useTensorflowModel(
    enableRecognition ? MobileFaceNetModel : null
  );

  // Request camera permissions
  useEffect(() => {
    (async () => {
      const status = await Camera.requestCameraPermission();
      setHasPermission(status === 'granted');
    })();
  }, []);

  // Initialize face library
  useEffect(() => {
    faceLibrary.initialize().catch(console.error);
  }, []);

  // Handle liveness result
  const handleLivenessResult = useCallback((result: LivenessResult) => {
    if (showDebug) {
      setDebugInfo(
        `Liveness: ${result.isLive ? 'REAL' : 'FAKE'} (${result.confidence.toFixed(2)})`
      );
    }
    onLivenessDetected?.(result);
  }, [onLivenessDetected, showDebug]);

  // Handle face embedding
  const handleFaceEmbedding = useCallback(async (result: FaceEmbedding) => {
    onFaceEmbedding?.(result);

    // Try to identify the face if recognition is enabled
    if (enableRecognition && onFaceIdentified) {
      try {
        const match = await faceLibrary.identifyFace(
          result.embedding,
          recognitionThreshold
        );
        
        if (showDebug) {
          setDebugInfo(
            match
              ? `Identified: ${match.person.name} (${match.similarity.toFixed(2)})`
              : 'Unknown face'
          );
        }
        
        onFaceIdentified(match);
      } catch (error) {
        console.error('Face identification error:', error);
      }
    }
  }, [enableRecognition, onFaceIdentified, recognitionThreshold, showDebug]);

  // Frame processor
  const frameProcessor = useFrameProcessor((frame) => {
    'worklet';
    
    // Skip frames for performance
    frameCount.value++;
    if (frameCount.value % skipFrames !== 0) {
      return;
    }

    try {
      // Pass 1: Liveness Check (if enabled)
      if (enableLiveness && livenessModel && livenessModel.state === 'loaded') {
        // TODO: Preprocess frame for liveness model (80x80x3)
        // For now, this is a placeholder
        // const livenessResult = checkLiveness(livenessModel.model, frameData, livenessThreshold);
        
        // if (!livenessResult.isLive) {
        //   // Stop processing if liveness check fails
        //   return;
        // }
        
        // runOnJS(handleLivenessResult)(livenessResult);
      }

      // Pass 2: Face Recognition (if enabled and liveness passed)
      if (enableRecognition && recognitionModel && recognitionModel.state === 'loaded') {
        // TODO: Preprocess frame for recognition model (112x112x3)
        // const embedding = extractEmbedding(recognitionModel.model, faceData);
        
        // if (embedding) {
        //   const result: FaceEmbedding = {
        //     embedding,
        //     confidence: 1.0,
        //     face: {
        //       box: { x: 0, y: 0, width: frame.width, height: frame.height },
        //       confidence: 1.0,
        //     },
        //   };
        //   runOnJS(handleFaceEmbedding)(result);
        // }
      }
    } catch (error) {
      console.error('Frame processing error:', error);
    }
  }, [
    enableLiveness,
    enableRecognition,
    livenessModel,
    recognitionModel,
    livenessThreshold,
    skipFrames,
  ]);

  // Show permission message
  if (!hasPermission) {
    return (
      <View style={[styles.container, style]}>
        <Text style={styles.message}>Camera permission required</Text>
      </View>
    );
  }

  // Show loading message if device not ready
  if (!device) {
    return (
      <View style={[styles.container, style]}>
        <Text style={styles.message}>Loading camera...</Text>
      </View>
    );
  }

  return (
    <View style={[styles.container, style]}>
      <Camera
        style={StyleSheet.absoluteFill}
        device={device}
        isActive={isActive}
        frameProcessor={frameProcessor}
      />
      
      {showDebug && (
        <View style={styles.debugOverlay}>
          <Text style={styles.debugText}>{debugInfo}</Text>
          <Text style={styles.debugText}>
            Liveness: {livenessModel?.state || 'not loaded'}
          </Text>
          <Text style={styles.debugText}>
            Recognition: {recognitionModel?.state || 'not loaded'}
          </Text>
        </View>
      )}
    </View>
  );
};

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: 'black',
  },
  message: {
    color: 'white',
    textAlign: 'center',
    marginTop: 20,
    fontSize: 16,
  },
  debugOverlay: {
    position: 'absolute',
    top: 40,
    left: 20,
    right: 20,
    padding: 10,
    backgroundColor: 'rgba(0, 0, 0, 0.7)',
    borderRadius: 8,
  },
  debugText: {
    color: 'white',
    fontSize: 12,
    marginVertical: 2,
  },
});

export default FaceCamera;
