export interface FaceData {
  x1: number;
  y1: number;
  x2: number;
  y2: number;
  liveness: number;
  isLive: boolean;
  livenessStatus: string;
  /** Anti-spoof combined score (0=spoof, 1=real). Same value as `liveness`. */
  antiSpoofScore: number;
  yaw: number;
  pitch: number;
  roll: number;
  /** Base64-encoded 192-d float embedding vector */
  embedding: string;
  /** Base64-encoded JPEG of the aligned face crop */
  faceJpg: string;
  frameWidth: number;
  frameHeight: number;
  leftEyeOpenProb?: number;
  rightEyeOpenProb?: number;
  /**
   * Base64-encoded little-endian float32 array of 468×3 FaceMesh 3D coordinates
   * [x0,y0,z0, x1,y1,z1, …] in the 256×256 enrollment-crop pixel space.
   * Present only on enrollment frames (captureEnrollmentFrame). ~7.5 KB.
   */
  meshData?: string;
}

export interface StoredPerson {
  id: string;
  name: string;
  embedding: string;
  faceJpg: string;
  createdAt: number;
}

export interface RecognitionResult {
  person: StoredPerson | null;
  similarity: number;
  face: FaceData;
}

export interface FaceCameraViewProps {
  style?: object;
  cameraLens?: number;
  livenessLevel?: number;
}
