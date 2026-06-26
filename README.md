# react-native-trueface

React Native face recognition SDK with **liveness detection** and **offline identification**. Ships bundled TFLite models and native modules for iOS and Android.

**Repository:** [github.com/ajith-mohan-dev/react-native-true-face](https://github.com/ajith-mohan-dev/react-native-true-face)

## Features

- Liveness detection (Silent-Face-Anti-Spoofing — optional, when model is enabled)
- Face recognition via MobileFaceNet (192-dimensional embeddings, **bundled**)
- 100% on-device processing
- Vision Camera frame processors + legacy native `FaceSDK` / `FaceCameraView`

## Install

```bash
npm install react-native-trueface \
  react-native-vision-camera \
  react-native-fast-tflite \
  react-native-reanimated \
  react-native-worklets-core \
  react-native-worklets \
  @react-native-async-storage/async-storage
```

```bash
cd ios && pod install && cd ..
```

### Peer dependencies

| Package | Purpose |
|---------|---------|
| `react` / `react-native` | Core (tested on RN 0.84) |
| `react-native-vision-camera` | Camera + frame processors |
| `react-native-fast-tflite` | TFLite inference |
| `react-native-reanimated` | Worklets |
| `react-native-worklets-core` | Frame processor runtime |
| `@react-native-async-storage/async-storage` | Face library storage |

## Host app configuration

### Babel (`babel.config.js`)

```js
module.exports = {
  presets: ['module:@react-native/babel-preset'],
  plugins: [
    'react-native-worklets-core/plugin',
    'react-native-reanimated/plugin', // must be last
  ],
};
```

### Metro (`metro.config.js`)

Include `.tflite` as assets:

```js
const {getDefaultConfig, mergeConfig} = require('@react-native/metro-config');
const defaultConfig = getDefaultConfig(__dirname);

module.exports = mergeConfig(defaultConfig, {
  resolver: {
    assetExts: [...defaultConfig.resolver.assetExts, 'tflite', 'tfl'],
  },
});
```

### Permissions

**iOS** (`Info.plist`):

```xml
<key>NSCameraUsageDescription</key>
<string>Camera access is required for face recognition</string>
```

**Android** (`AndroidManifest.xml`):

```xml
<uses-permission android:name="android.permission.CAMERA" />
```

## Usage

### Modern API (Vision Camera + TFLite)

```tsx
import { FaceCamera, FaceStorage } from 'react-native-trueface';

<FaceCamera
  style={{ flex: 1 }}
  enableRecognition
  onFaceIdentified={(match) => {
    if (match) console.log('Hello', match.person.name);
  }}
/>
```

### Legacy native API

```tsx
import { FaceSDK, FaceCameraView } from 'react-native-trueface';

await FaceSDK.initSDK();

<FaceCameraView style={{ flex: 1 }} livenessLevel={1} />
```

See [SETUP.md](./SETUP.md) and [example/App.tsx](./example/App.tsx).

## Monorepo development

```bash
yarn install
yarn build
yarn example:start
yarn example:ios
yarn example:android
```

## Publish

See [package/PUBLISHING.md](./package/PUBLISHING.md).

## License

MIT — see [package/LICENSE](./package/LICENSE).
