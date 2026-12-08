Pod::Spec.new do |s|
  s.name = 'AftroRoomScan'
  s.version = '1.0.0'
  s.summary = 'RoomPlan scanner and live AR finish preview for Aftro'
  s.description = s.summary
  s.license = { :type => 'MIT' }
  s.author = 'Aftro'
  s.homepage = 'https://github.com/nurymyn/Aftro'
  s.source = { :git => 'https://github.com/nurymyn/Aftro.git' }
  s.platforms = { :ios => '16.4' }
  s.swift_version = '5.9'
  s.static_framework = true
  s.frameworks = 'RoomPlan', 'ARKit', 'SceneKit', 'UIKit'
  s.dependency 'ExpoModulesCore'
  s.source_files = '**/*.swift'
end
