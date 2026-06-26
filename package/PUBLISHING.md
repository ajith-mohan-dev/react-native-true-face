# Publishing `react-native-trueface`

## Prerequisites

- npm account with 2FA
- `npm login`
- Package name available (not too similar to `react-native-facesdk` on npm)

## Publish

```bash
cd package
yarn build
npm pack
npm publish --access public --otp=<your-2fa-code>
```

> **Private npm packages** must use a scoped name (e.g. `@ajith-mohan-dev/react-native-trueface` with `"access": "restricted"`). Unscoped `react-native-trueface` is published as **public**.

## Repository

- https://github.com/ajith-mohan-dev/react-native-true-face

## Verify tarball

```bash
tar -tzf react-native-trueface-*.tgz | grep mobilefacenet
```
