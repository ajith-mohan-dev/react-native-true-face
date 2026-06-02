# Migration Guide - Vision Camera Implementation

This guide helps you migrate from the old ML Kit implementation to the new Vision Camera + Fast TFLite implementation.

## What Changed?

The SDK now provides two implementations:

1. **Legacy** - Original ML Kit based (iOS native implementation)
2. **Modern** - Vision Camera + Fast TFLite (recommended)

## New Stack Benefits

✅ **Better Accuracy** - MobileFaceNet vs ML Kit  
✅ **Liveness Detection** - Anti-spoofing included  
✅ **Offline First** - No cloud dependencies  
✅ **GPU Accelerated** - Faster processing  
✅ **Cross-Platform** - Same API for iOS/Android  

## Component Changes

### Old: `<FaceCameraView>`

```typescript
// Old implementation (still works)
import { FaceCameraView, FaceSDK } from 'react-native-trueface';

<FaceCameraView 
  cameraLens={0}
  livenessLevel={1}
/>

FaceSDK.onFaceDetected((faces) => {
  console.log(faces);
});
```

### New: `<FaceCamera>`

```typescript
// New implementation (recommended)
import { FaceCamera, FaceStorage } from 'react-native-trueface';

<FaceCamera
  cameraFacing="front"
  enableLiveness={true}
  enableRecognition={true}
  onLivenessDetected={(result) => {
    console.log('Liveness:', result.isLive);
  }}
  onFaceIdentified={(match) => {
    if (match) {
      console.log('Person:', match.person.name);
    }
  }}
/>
```

## API Comparison

### Face Detection

**Old:**
```typescript
const faces = await FaceSDK.extractFaces(imageUri);
```

**New:**
```typescript
<FaceCamera
  onFaceEmbedding={(result) => {
    console.log('Embedding:', result.embedding);
  }}
/>
```

### Face Storage

**Old:**
```typescript
// Manual implementation needed
const similarity = await FaceSDK.similarityCalculation(template1, template2);
```

**New:**
```typescript
// Built-in library management
await FaceStorage.registerPerson(id, name, embedding);
const match = await FaceStorage.identifyPerson(embedding);
```

### Liveness

**Old:**
```typescript
await FaceSDK.setLivenessLevel(2); // Active blink
```

**New:**
```typescript
<FaceCamera
  enableLiveness={true}
  livenessThreshold={0.85}
  onLivenessDetected={(result) => {
    // result.isLive, result.confidence
  }}
/>
```

## Migration Steps

### 1. Download Models

You need the TFLite models:

```bash
# MobileFaceNet (Recognition)
# Place in: ios/facesdk/mobilefacenet.tflite

# Silent-Face-Anti-Spoofing (Liveness)
# Place in: ios/facesdk/silent_face_anti_spoofing.tflite
```

See [SETUP.md](SETUP.md) for download links.

### 2. Update Imports

```diff
- import { FaceCameraView, FaceSDK } from 'react-native-trueface';
+ import { FaceCamera, FaceStorage } from 'react-native-trueface';
```

### 3. Replace Component

```diff
- <FaceCameraView 
-   cameraLens={0}
-   livenessLevel={1}
- />
+ <FaceCamera
+   cameraFacing="front"
+   enableLiveness={true}
+   onLivenessDetected={(result) => { /* ... */ }}
+ />
```

### 4. Update Event Handlers

```diff
- FaceSDK.onFaceDetected((faces) => {
-   console.log(faces);
- });
+ <FaceCamera
+   onFaceEmbedding={(result) => {
+     console.log(result.embedding);
+   }}
+ />
```

### 5. Use Built-in Library

```diff
- // Manual storage implementation
- const similarity = await FaceSDK.similarityCalculation(t1, t2);
+ // Use built-in library
+ await FaceStorage.registerPerson(id, name, embedding);
+ const match = await FaceStorage.identifyPerson(embedding);
```

## Feature Mapping

| Old Feature | New Feature | Notes |
|-------------|-------------|-------|
| `FaceCameraView` | `FaceCamera` | New component with more features |
| `extractFaces()` | `onFaceEmbedding` | Callback-based |
| `similarityCalculation()` | `FaceStorage.identifyPerson()` | Built-in library |
| `setLivenessLevel()` | `enableLiveness` prop | Real-time detection |
| `onFaceDetected` | `onFaceIdentified` | Includes matching |

## Backward Compatibility

The old `FaceCameraView` and `FaceSDK` are still exported and work as before. You can migrate gradually:

```typescript
// Both work in the same project
import { 
  FaceCameraView,  // Old
  FaceCamera,      // New
  FaceSDK,         // Old
  FaceStorage      // New
} from 'react-native-trueface';
```

## Performance Comparison

| Metric | Old (ML Kit) | New (Vision Camera) |
|--------|--------------|---------------------|
| Accuracy | Medium | High |
| Liveness | Basic | Advanced |
| Speed | ~30ms/frame | ~20ms/frame (GPU) |
| Offline | Partial | Fully offline |
| Platform | iOS native | Cross-platform |

## Recommended Migration Path

### Phase 1: Test New Implementation
1. Keep existing `FaceCameraView` working
2. Add new `FaceCamera` for testing
3. Compare results side-by-side

### Phase 2: Migrate Feature by Feature
1. Start with liveness detection
2. Add face registration
3. Enable identification
4. Test thoroughly

### Phase 3: Remove Old Code
1. Replace all `FaceCameraView` with `FaceCamera`
2. Remove old event listeners
3. Update documentation
4. Clean up imports

## Example: Complete Migration

**Before:**
```typescript
import { FaceCameraView, FaceSDK } from 'react-native-trueface';

// Component
<FaceCameraView cameraLens={0} livenessLevel={1} />

// Detection
FaceSDK.onFaceDetected((faces) => {
  if (faces.length > 0) {
    const embedding = faces[0].embedding;
    // Manual storage logic
  }
});
```

**After:**
```typescript
import { FaceCamera, FaceStorage } from 'react-native-trueface';

// Component
<FaceCamera
  cameraFacing="front"
  enableLiveness={true}
  enableRecognition={true}
  onFaceIdentified={(match) => {
    if (match) {
      console.log('Identified:', match.person.name);
    } else {
      console.log('Unknown person');
    }
  }}
/>

// No manual storage needed - built-in!
```

## Troubleshooting

### "Models not loading"
- Ensure `.tflite` files are in correct locations
- Check file names match exactly
- Rebuild app after adding models

### "Slower than ML Kit"
- Adjust `skipFrames` prop (try 3-5)
- Check GPU acceleration is enabled
- Ensure models are optimized versions

### "Different recognition results"
- New models are more accurate
- Adjust `recognitionThreshold` (try 0.75-0.85)
- Re-register faces with new system

## Need Help?

- See [README.md](README.md) for full API docs
- Check [SETUP.md](SETUP.md) for installation
- Review [App.example.tsx](App.example.tsx) for examples

## Questions?

**Q: Can I use both implementations?**  
A: Yes! They are fully compatible and can coexist.

**Q: Do I need to re-register all faces?**  
A: Yes, embeddings are different between ML Kit and MobileFaceNet.

**Q: Is the new implementation slower?**  
A: No, it's typically faster with GPU acceleration.

**Q: What about Android?**  
A: Full Android support is included with the same API.
