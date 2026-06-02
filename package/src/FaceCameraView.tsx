import React from 'react';
import {requireNativeComponent, StyleSheet, View, type ViewStyle} from 'react-native';

interface NativeFaceCameraViewProps {
  style?: ViewStyle;
  cameraLens?: number;
  livenessLevel?: number;
}

const NativeFaceCameraView =
  requireNativeComponent<NativeFaceCameraViewProps>('FaceCameraView');

interface FaceCameraViewProps {
  style?: ViewStyle;
  /** 0 = front camera (default), 1 = back camera */
  cameraLens?: number;
  /** 0 = off, 1 = passive (default), 2 = active blink */
  livenessLevel?: number;
}

export const FaceCameraView: React.FC<FaceCameraViewProps> = ({
  style,
  cameraLens = 0,
  livenessLevel = 1,
}) => {
  return (
    <View style={[styles.camera, style]}>
      <NativeFaceCameraView
        style={styles.fill}
        cameraLens={cameraLens}
        livenessLevel={livenessLevel}
      />
    </View>
  );
};

const styles = StyleSheet.create({
  camera: {
    width: '100%',
    height: '100%',
  },
  fill: {
    flex: 1,
  },
});

export default FaceCameraView;
