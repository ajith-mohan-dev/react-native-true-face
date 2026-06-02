module.exports = {
  dependency: {
    platforms: {
      android: {
        sourceDir: './android',
        packageImportPath: 'import com.facesdk.facekit.FaceSDKPackage;',
        packageInstance: 'new FaceSDKPackage()',
      },
      ios: {
        podspecPath: './react-native-trueface.podspec',
      },
    },
  },
};
