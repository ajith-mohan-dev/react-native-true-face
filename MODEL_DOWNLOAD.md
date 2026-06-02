# Model Download Guide

This guide provides direct links and instructions for downloading the required TFLite models.

## Required Models

You need **two TFLite models** for the Face SDK to work:

1. **MobileFaceNet** - Face recognition (generates embeddings)
2. **Silent-Face-Anti-Spoofing** - Liveness detection (detects fake faces)

---

## 1. MobileFaceNet (Face Recognition)

### Model Information
- **Purpose**: Generate 192-dimensional face embeddings
- **Input**: 112x112x3 RGB image
- **Output**: 192 float values (face embedding)
- **Size**: ~4MB
- **Accuracy**: High (comparable to FaceNet)

### Download Sources

#### Option A: Pre-converted TFLite (Recommended)
Search on Hugging Face for "mobilefacenet tflite":
- https://huggingface.co/models?search=mobilefacenet+tflite

#### Option B: GitHub Repositories
1. **InsightFace TFLite Conversions**
   - Search: "insightface tflite" on GitHub
   - Look for repositories with pre-converted models

2. **Popular Repos**
   - Search: "mobilefacenet android" or "mobilefacenet ios"
   - Many repos have `.tflite` files in releases

#### Option C: Convert Yourself
If you can't find pre-converted models:
1. Download PyTorch/ONNX MobileFaceNet
2. Use TFLite converter:
   ```python
   import tensorflow as tf
   
   converter = tf.lite.TFLiteConverter.from_saved_model('model_path')
   converter.optimizations = [tf.lite.Optimize.DEFAULT]
   tflite_model = converter.convert()
   
   with open('mobilefacenet.tflite', 'wb') as f:
       f.write(tflite_model)
   ```

### Expected Model Specs
```
Input shape: (1, 112, 112, 3)
Output shape: (1, 192)
Data type: float32
Pixel range: [0, 255]
```

---

## 2. Silent-Face-Anti-Spoofing (Liveness Detection)

### Model Information
- **Purpose**: Detect photo/screen spoofing
- **Input**: 80x80x3 RGB image
- **Output**: [fake_score, real_score]
- **Size**: ~2MB
- **Accuracy**: ~95% with good lighting

### Download Sources

#### Option A: Official Repository (Recommended)
1. Visit: https://github.com/minivision-ai/Silent-Face-Anti-Spoofing
2. Navigate to the releases or model directory
3. Look for `.tflite` or `.onnx` files
4. If only ONNX available, convert to TFLite (see below)

#### Option B: Community Conversions
Search GitHub for:
- "silent face anti spoofing tflite"
- "silent-face-anti-spoofing android"
- "anti spoofing tflite"

#### Option C: Convert from ONNX
If you have the ONNX model:
```python
import tf2onnx
import onnx
import tensorflow as tf

# Convert ONNX to TF
onnx_model = onnx.load('model.onnx')
tf_model = tf2onnx.convert.from_onnx(onnx_model)

# Convert TF to TFLite
converter = tf.lite.TFLiteConverter.from_saved_model('tf_model')
tflite_model = converter.convert()

with open('silent_face_anti_spoofing.tflite', 'wb') as f:
    f.write(tflite_model)
```

### Expected Model Specs
```
Input shape: (1, 80, 80, 3)
Output shape: (1, 2)  # [fake_score, real_score]
Data type: float32
Pixel range: [0, 255]
```

---

## Installation Instructions

### For iOS

1. Place models in `ios/facesdk/`:
   ```
   ios/facesdk/mobilefacenet.tflite
   ios/facesdk/silent_face_anti_spoofing.tflite
   ```

2. Add to Xcode project:
   - Open `facesdk.xcodeproj`
   - Right-click on `facesdk` folder
   - Select "Add Files to facesdk"
   - Select both `.tflite` files
   - Check "Copy items if needed"
   - Click "Add"

3. Verify in Build Phases:
   - Open "Build Phases" tab
   - Check "Copy Bundle Resources"
   - Both `.tflite` files should be listed

### For Android

1. Create assets directory:
   ```bash
   mkdir -p android/app/src/main/assets
   ```

2. Place models:
   ```
   android/app/src/main/assets/mobilefacenet.tflite
   android/app/src/main/assets/silent_face_anti_spoofing.tflite
   ```

3. Verify in build.gradle:
   The assets folder is automatically included in the build.

---

## Verification

### Check Model Existence

**iOS:**
```bash
ls -lh ios/facesdk/*.tflite
```

Expected output:
```
-rw-r--r--  mobilefacenet.tflite (~4MB)
-rw-r--r--  silent_face_anti_spoofing.tflite (~2MB)
```

**Android:**
```bash
ls -lh android/app/src/main/assets/*.tflite
```

Expected output:
```
-rw-r--r--  mobilefacenet.tflite (~4MB)
-rw-r--r--  silent_face_anti_spoofing.tflite (~2MB)
```

### Test Model Loading

Run this in your app:
```typescript
import { useTensorflowModel } from 'react-native-fast-tflite';

// Test loading
const livenessModel = useTensorflowModel(
  require('./ios/facesdk/silent_face_anti_spoofing.tflite')
);

const recognitionModel = useTensorflowModel(
  require('./ios/facesdk/mobilefacenet.tflite')
);

console.log('Liveness model:', livenessModel?.state);
console.log('Recognition model:', recognitionModel?.state);
```

Expected console output:
```
Liveness model: loaded
Recognition model: loaded
```

---

## Alternative Models

If you can't find the exact models, these alternatives work:

### For Recognition (instead of MobileFaceNet)
1. **FaceNet (Inception ResNet)**
   - More accurate but larger (~90MB)
   - Search: "facenet tflite"
   
2. **ArcFace**
   - Industry standard for large databases
   - Search: "arcface tflite"

3. **SphereFace**
   - Good balance of speed and accuracy
   - Search: "sphereface tflite"

### For Liveness (instead of Silent-Face)
1. **FaceNet Anti-Spoofing**
   - Search: "facenet anti spoofing"
   
2. **Custom Lightweight Models**
   - Search: "face liveness detection tflite"

---

## Troubleshooting

### "Model not found" Error

**iOS:**
- Verify file is in Xcode project
- Check "Copy Bundle Resources" in Build Phases
- Clean build: `cd ios && rm -rf build && cd ..`
- Reinstall pods: `cd ios && pod install && cd ..`

**Android:**
- Verify file is in `assets` folder
- Clean build: `cd android && ./gradlew clean && cd ..`
- Rebuild: `npm run android`

### "Invalid model format" Error

The model might be corrupted or wrong format:
- Re-download the model
- Verify file size matches expected size
- Try a different source
- Ensure it's TFLite format (not ONNX or PyTorch)

### "Model loading timeout" Error

Model is too large or device is slow:
- Try quantized version (smaller)
- Increase timeout
- Test on a different device

---

## Model Optimization (Optional)

To make models smaller and faster:

### Quantization
```python
import tensorflow as tf

converter = tf.lite.TFLiteConverter.from_saved_model(model_path)
converter.optimizations = [tf.lite.Optimize.DEFAULT]
converter.target_spec.supported_types = [tf.float16]
tflite_quant_model = converter.convert()
```

This reduces model size by ~50% with minimal accuracy loss.

---

## Quick Reference

| Model | Size | Input | Output | Purpose |
|-------|------|-------|--------|---------|
| MobileFaceNet | ~4MB | 112x112x3 | 192 floats | Face recognition |
| Silent-Face | ~2MB | 80x80x3 | 2 floats | Liveness detection |

---

## Need Help?

If you can't find the models:
1. Check the [InsightFace GitHub](https://github.com/deepinsight/insightface)
2. Search Hugging Face for "face recognition tflite"
3. Look for React Native face recognition projects
4. Ask in React Native or ML communities

**Note:** Some models may require conversion from other formats. If you need help with conversion, create an issue in the repository.
