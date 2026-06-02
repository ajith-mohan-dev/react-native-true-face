import type { Frame } from 'react-native-vision-camera';
import { Buffer } from 'buffer';

// Declare global functions that may not be in React Native
declare const btoa: ((data: string) => string) | undefined;
declare const atob: ((data: string) => string) | undefined;

/**
 * Face bounding box
 */
export interface FaceBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

/**
 * Detected face with metadata
 */
export interface DetectedFace {
  box: FaceBox;
  confidence: number;
  landmarks?: {
    leftEye: { x: number; y: number };
    rightEye: { x: number; y: number };
    nose: { x: number; y: number };
    leftMouth: { x: number; y: number };
    rightMouth: { x: number; y: number };
  };
}

/**
 * Preprocess frame for model input
 * Resize and normalize pixel values
 */
export function preprocessFrame(
  frameData: number[],
  targetWidth: number,
  targetHeight: number,
  normalize: boolean = false
): number[] {
  'worklet';
  
  // Simple resize (bilinear interpolation would be better but more complex)
  // This is a placeholder - actual implementation would need native preprocessing
  const processed = frameData;
  
  if (normalize) {
    // Normalize to [0, 1] range
    return processed.map(val => val / 255.0);
  }
  
  return processed;
}

/**
 * Extract face region from frame
 */
export function extractFaceRegion(
  frameData: number[],
  frameWidth: number,
  frameHeight: number,
  face: FaceBox,
  targetSize: number = 112
): number[] {
  'worklet';
  
  const { x, y, width, height } = face;
  const facePixels: number[] = [];
  
  // Extract and resize face region
  // This is a simplified version - real implementation would need proper interpolation
  const scaleX = width / targetSize;
  const scaleY = height / targetSize;
  
  for (let dy = 0; dy < targetSize; dy++) {
    for (let dx = 0; dx < targetSize; dx++) {
      const srcX = Math.floor(x + dx * scaleX);
      const srcY = Math.floor(y + dy * scaleY);
      
      if (srcX >= 0 && srcX < frameWidth && srcY >= 0 && srcY < frameHeight) {
        const idx = (srcY * frameWidth + srcX) * 4; // Assuming RGBA
        facePixels.push(frameData[idx]); // R
        facePixels.push(frameData[idx + 1]); // G
        facePixels.push(frameData[idx + 2]); // B
      } else {
        facePixels.push(0, 0, 0);
      }
    }
  }
  
  return facePixels;
}

/**
 * Align face using landmarks (simple version)
 */
export function alignFace(
  faceRegion: number[],
  landmarks?: DetectedFace['landmarks']
): number[] {
  'worklet';
  
  // Simple alignment based on eye positions
  // Real implementation would use affine transformation
  return faceRegion;
}

/**
 * Calculate Intersection over Union (IoU) for face boxes
 */
export function calculateIoU(box1: FaceBox, box2: FaceBox): number {
  'worklet';
  
  const x1 = Math.max(box1.x, box2.x);
  const y1 = Math.max(box1.y, box2.y);
  const x2 = Math.min(box1.x + box1.width, box2.x + box2.width);
  const y2 = Math.min(box1.y + box1.height, box2.y + box2.height);
  
  const intersection = Math.max(0, x2 - x1) * Math.max(0, y2 - y1);
  const area1 = box1.width * box1.height;
  const area2 = box2.width * box2.height;
  const union = area1 + area2 - intersection;
  
  return union > 0 ? intersection / union : 0;
}

/**
 * Non-maximum suppression to filter overlapping detections
 */
export function nonMaxSuppression(
  faces: DetectedFace[],
  iouThreshold: number = 0.5
): DetectedFace[] {
  'worklet';
  
  if (faces.length === 0) return [];
  
  // Sort by confidence
  const sorted = faces.sort((a, b) => b.confidence - a.confidence);
  const keep: DetectedFace[] = [];
  
  for (const face of sorted) {
    let shouldKeep = true;
    
    for (const kept of keep) {
      const iou = calculateIoU(face.box, kept.box);
      if (iou > iouThreshold) {
        shouldKeep = false;
        break;
      }
    }
    
    if (shouldKeep) {
      keep.push(face);
    }
  }
  
  return keep;
}

/**
 * Convert embedding array to base64 string
 */
export function embeddingToBase64(embedding: number[]): string {
  // Convert float array to bytes
  const buffer = new Float32Array(embedding);
  const bytes = new Uint8Array(buffer.buffer);
  
  // Convert to base64 (React Native compatible)
  const binary = String.fromCharCode(...Array.from(bytes));
  
  // Use Buffer for React Native
  if (Buffer) {
    return Buffer.from(binary, 'binary').toString('base64');
  }
  
  // Fallback for environments with btoa
  if (typeof btoa !== 'undefined') {
    return btoa(binary);
  }
  
  throw new Error('No base64 encoding available');
}

/**
 * Convert base64 string to embedding array
 */
export function base64ToEmbedding(base64: string): number[] {
  let bytes: Uint8Array;
  
  // Use Buffer for React Native
  if (Buffer) {
    const buffer = Buffer.from(base64, 'base64');
    bytes = new Uint8Array(buffer);
  } else if (typeof atob !== 'undefined') {
    // Fallback for environments with atob
    const binary = atob(base64);
    bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
  } else {
    throw new Error('No base64 decoding available');
  }
  
  const buffer = new Float32Array(bytes.buffer);
  return Array.from(buffer);
}

/**
 * Calculate cosine similarity between two embeddings
 */
export function cosineSimilarity(embedding1: number[], embedding2: number[]): number {
  if (embedding1.length !== embedding2.length) {
    throw new Error('Embeddings must have the same length');
  }
  
  let dotProduct = 0;
  let norm1 = 0;
  let norm2 = 0;
  
  for (let i = 0; i < embedding1.length; i++) {
    dotProduct += embedding1[i] * embedding2[i];
    norm1 += embedding1[i] * embedding1[i];
    norm2 += embedding2[i] * embedding2[i];
  }
  
  norm1 = Math.sqrt(norm1);
  norm2 = Math.sqrt(norm2);
  
  if (norm1 === 0 || norm2 === 0) {
    return 0;
  }
  
  return dotProduct / (norm1 * norm2);
}

/**
 * Calculate Euclidean distance between two embeddings
 */
export function euclideanDistance(embedding1: number[], embedding2: number[]): number {
  if (embedding1.length !== embedding2.length) {
    throw new Error('Embeddings must have the same length');
  }
  
  let sum = 0;
  for (let i = 0; i < embedding1.length; i++) {
    const diff = embedding1[i] - embedding2[i];
    sum += diff * diff;
  }
  
  return Math.sqrt(sum);
}

// ─── Face pose validation for registration ────────────────────────────────────

export interface FacePoseThresholds {
  /** Maximum allowed absolute yaw (left/right turn) in degrees. Default 15. */
  maxYaw?: number;
  /** Maximum allowed absolute pitch (up/down tilt) in degrees. Default 15. */
  maxPitch?: number;
  /** Maximum allowed absolute roll (head lean) in degrees. Default 20. */
  maxRoll?: number;
}

export interface FacePoseValidation {
  isAcceptable: boolean;
  reason: string | null;
  yaw: number;
  pitch: number;
  roll: number;
}

/**
 * Validates that a face is sufficiently frontal for reliable registration.
 * Pass the `yaw`, `pitch`, and `roll` fields from a `FaceData` object.
 *
 * @example
 * const faces = await FaceSDK.extractFaces(imageUri);
 * const face = faces[0];
 * const pose = validateFacePose(face);
 * if (!pose.isAcceptable) {
 *   Alert.alert('Please look straight at the camera', pose.reason ?? '');
 *   return;
 * }
 * // safe to register
 */
export function validateFacePose(
  face: { yaw: number; pitch: number; roll: number },
  thresholds: FacePoseThresholds = {},
): FacePoseValidation {
  const maxYaw   = thresholds.maxYaw   ?? 15;
  const maxPitch = thresholds.maxPitch ?? 15;
  const maxRoll  = thresholds.maxRoll  ?? 20;

  const { yaw, pitch, roll } = face;

  if (Math.abs(yaw) > maxYaw) {
    return {
      isAcceptable: false,
      reason: `Face is turned too far ${yaw > 0 ? 'right' : 'left'} (${Math.abs(yaw).toFixed(1)}° > ${maxYaw}°). Please look straight at the camera.`,
      yaw, pitch, roll,
    };
  }
  if (Math.abs(pitch) > maxPitch) {
    return {
      isAcceptable: false,
      reason: `Face is tilted too far ${pitch > 0 ? 'up' : 'down'} (${Math.abs(pitch).toFixed(1)}° > ${maxPitch}°). Please level your head.`,
      yaw, pitch, roll,
    };
  }
  if (Math.abs(roll) > maxRoll) {
    return {
      isAcceptable: false,
      reason: `Head is leaning too far ${roll > 0 ? 'right' : 'left'} (${Math.abs(roll).toFixed(1)}° > ${maxRoll}°). Please keep your head upright.`,
      yaw, pitch, roll,
    };
  }

  return { isAcceptable: true, reason: null, yaw, pitch, roll };
}

