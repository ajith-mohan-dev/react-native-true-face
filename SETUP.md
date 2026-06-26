# Setup & architecture

## Layout

| Path | Role |
|------|------|
| `package/` | npm library (`react-native-trueface`) — [GitHub](https://github.com/ajith-mohan-dev/react-native-true-face) |
| `example/` | React Native demo app consuming the local package |

## Stack

| Component | Technology |
|-----------|------------|
| Camera | [react-native-vision-camera](https://react-native-vision-camera.com/) |
| ML | [react-native-fast-tflite](https://github.com/mrousavy/react-native-fast-tflite) |
| Recognition | MobileFaceNet (`assets/models/mobilefacenet.tflite`, bundled) |
| Native SDK | Kotlin / Swift (`FaceSDKModule`, `FaceCameraView`) |

## Models

**MobileFaceNet** is included in the package at `package/assets/models/mobilefacenet.tflite` and loaded via:

```ts
Models are bundled internally; consumers do not import model assets directly.
```

Consumers do not need to download recognition weights.

**Liveness** (Silent-Face-Anti-Spoofing) is not bundled in v1.0.0; JS hooks keep liveness disabled until a model is added to `package/assets/models/`.

## Native linking

Autolinking registers:

- **Android**: `com.facesdk.facekit.FaceSDKPackage`
- **iOS**: `ReactNativeTrueface` pod (ML Kit + TensorFlowLiteSwift)

Run `pod install` after `npm install`.

## Example app

```bash
yarn install
yarn build
cd example/ios && pod install && cd ../..
yarn example:start
```

In another terminal: `yarn example:ios` or `yarn example:android`.
