const path = require('path');
const {getDefaultConfig, mergeConfig} = require('@react-native/metro-config');

/**
 * Metro configuration for the example app (monorepo)
 * https://reactnative.dev/docs/metro
 *
 * @type {import('@react-native/metro-config').MetroConfig}
 */
const defaultConfig = getDefaultConfig(__dirname);
const packageRoot = path.resolve(__dirname, '../package');

const config = {
  watchFolders: [packageRoot],
  resolver: {
    assetExts: [...defaultConfig.resolver.assetExts, 'tflite', 'tfl'],
    nodeModulesPaths: [
      path.resolve(__dirname, 'node_modules'),
      path.resolve(__dirname, '../node_modules'),
    ],
  },
};

module.exports = mergeConfig(defaultConfig, config);
