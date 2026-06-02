require "json"

package = JSON.parse(File.read(File.join(__dir__, "package.json")))

Pod::Spec.new do |s|
  s.name         = "ReactNativeTrueface"
  s.version      = package["version"]
  s.summary      = package["description"]
  s.homepage     = package["homepage"]
  s.license      = package["license"]
  s.authors      = package["author"]

  s.platforms    = { :ios => "16.0" }
  s.source       = { :git => package["repository"]["url"], :tag => "v#{s.version}" }

  s.source_files = "ios/**/*.{h,m,mm,swift}"
  s.resources = "assets/models/*.tflite"

  s.dependency "GoogleMLKit/FaceDetection", "~> 7.0.0"
  s.dependency "TensorFlowLiteSwift", "~> 2.17.0"

  install_modules_dependencies(s)
end
