# ⚠️ Liveness Model Required

The liveness detection feature is currently **disabled** because the required model file is missing.

## What's Missing?

The **Silent Face Anti-Spoofing** model (`silent_face_anti_spoofing.tflite`) needs to be downloaded and added to your project.

## Why is it disabled?

Liveness detection requires a specialized TensorFlow Lite model (~2MB) that must be downloaded separately due to licensing and size considerations.

## How to Enable Liveness Detection

### Step 1: Download the Model

Choose one of these options:

#### Option A: Official Repository (Recommended)
1. Visit: https://github.com/minivision-ai/Silent-Face-Anti-Spoofing
2. Look for pre-trained models or releases
3. Download the `.tflite` file (or convert from ONNX if needed)

#### Option B: Search for Pre-converted Models
Search on these platforms:
- GitHub: "silent face anti spoofing tflite"
- Hugging Face: https://huggingface.co/models?search=anti+spoofing+tflite

#### Option C: Convert from ONNX
See detailed conversion instructions in [MODEL_DOWNLOAD.md](./MODEL_DOWNLOAD.md)

### Step 2: Place the Model Files

Once downloaded, place `silent_face_anti_spoofing.tflite` in:

**For iOS:**
```
ios/facesdk/silent_face_anti_spoofing.tflite
```

**For Android:**
```
android/app/src/main/assets/silent_face_anti_spoofing.tflite
```

### Step 3: Enable in Code

After placing the model files, uncomment the model loading code in:

1. **src/components/FaceCamera.tsx** - Line ~57-62
2. **src/processors/livenessProcessor.ts** - Line ~28-32  
3. **src/utils/modelLoader.ts** - Line ~35-41

Change from:
```typescript
const livenessModel = null; // Disabled
```

To:
```typescript
const livenessModel = useTensorflowModel(
  require('../../ios/facesdk/silent_face_anti_spoofing.tflite')
);
```

### Step 4: Test

Run your app and verify liveness detection is working:
```bash
npm run android
# or
npm run ios
```

## Model Specifications

Once enabled, the model expects:
- **Input**: 80x80x3 RGB image
- **Output**: [fake_score, real_score] (2 values)
- **Size**: ~2MB
- **Accuracy**: ~95% with good lighting

## Current Status

✅ Face Recognition (MobileFaceNet) - **Working**  
❌ Liveness Detection (Anti-Spoofing) - **Disabled - Model Required**

## Need Help?

See detailed instructions in:
- [MODEL_DOWNLOAD.md](./MODEL_DOWNLOAD.md) - Detailed download guide
- [SETUP.md](./SETUP.md) - Full setup instructions
