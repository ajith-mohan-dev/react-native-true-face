# react-native-trueface

React Native face recognition SDK with **liveness detection** and **offline identification**.

**Repository:** [github.com/ajith-mohan-dev/react-native-true-face](https://github.com/ajith-mohan-dev/react-native-true-face)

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

## Usage

```tsx
import { FaceCamera, FaceSDK } from 'react-native-trueface';

<FaceCamera style={{ flex: 1 }} enableRecognition />
```

Full docs: [react-native-true-face on GitHub](https://github.com/ajith-mohan-dev/react-native-true-face)

## License

MIT
