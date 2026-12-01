import ARKit
import ExpoModulesCore
import SceneKit
import simd
import UIKit

/// A finish the user can switch to while walking around the room.
/// Without wall and floor colors the room is shown as it is (the "before" view).
struct LiveFinish {
  let id: String
  let name: String
  let wall: UIColor?
  let floor: UIColor?
  let ceiling: UIColor?

  var paints: Bool { wall != nil && floor != nil }
}

enum LiveSurface: Hashable {
  case wall
  case floor
  case ceiling
}

/// Full-screen live preview: walls, floor and ceiling are repainted in the chosen finish
/// while the user walks around the room with the phone.
@MainActor
final class LiveCameraController: UIViewController {
  private let sceneView = ARSCNView(frame: .zero)
  private let coaching = ARCoachingOverlayView()
  private let painter = LivePlanePainter()
  private let statusBox = UIView()
  private let status = UILabel()
  private let photoButton = UIButton(type: .system)
  private let finishes: [LiveFinish]
  private let labels: [String: String]
  private var finishButtons: [(LiveFinish, UIButton)] = []
  private var selected: String
  private var photos: [String] = []
  private var promise: Promise?
  private var timer: Timer?
  private var started = false

  init(config: String, promise: Promise) {
    let parsed = LiveCameraController.parse(config)
    finishes = parsed.finishes
    labels = parsed.labels
    selected = parsed.selected
    self.promise = promise
    super.init(nibName: nil, bundle: nil)
  }

  required init?(coder: NSCoder) { nil }

  override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .portrait }

  override func viewDidLoad() {
    super.viewDidLoad()
    view.backgroundColor = .black
    sceneView.delegate = painter
    sceneView.automaticallyUpdatesLighting = true
    sceneView.autoenablesDefaultLighting = false
    sceneView.translatesAutoresizingMaskIntoConstraints = false
    view.addSubview(sceneView)

    coaching.session = sceneView.session
    coaching.goal = .verticalPlane
    coaching.activatesAutomatically = true
    coaching.translatesAutoresizingMaskIntoConstraints = false
    view.addSubview(coaching)

    status.text = label("hint", "Move the phone slowly so the camera can see the walls and floor.")
    status.textColor = .white
    status.font = .preferredFont(forTextStyle: .subheadline)
    status.numberOfLines = 0
    status.textAlignment = .center
    status.translatesAutoresizingMaskIntoConstraints = false
    statusBox.backgroundColor = UIColor.black.withAlphaComponent(0.55)
    statusBox.layer.cornerRadius = 14
    statusBox.translatesAutoresizingMaskIntoConstraints = false
    statusBox.addSubview(status)
    view.addSubview(statusBox)

    let chips = UIStackView()
    chips.axis = .horizontal
    chips.spacing = 8
    chips.translatesAutoresizingMaskIntoConstraints = false
    for finish in finishes {
      let button = UIButton(type: .system)
      button.addAction(UIAction { [weak self] _ in self?.select(finish.id) }, for: .touchUpInside)
      finishButtons.append((finish, button))
      chips.addArrangedSubview(button)
    }
    let scroll = UIScrollView()
    scroll.showsHorizontalScrollIndicator = false
    scroll.translatesAutoresizingMaskIntoConstraints = false
    scroll.addSubview(chips)

    let compare = actionButton(label("compare", "Hold: before"))
    compare.addTarget(self, action: #selector(startCompare), for: .touchDown)
    compare.addTarget(self, action: #selector(endCompare), for: [.touchUpInside, .touchUpOutside, .touchCancel])
    photoButton.configuration = .gray()
    photoButton.addTarget(self, action: #selector(takePhoto), for: .touchUpInside)
    updatePhotoTitle()
    let done = actionButton(label("done", "Done"))
    done.configuration = .filled()
    done.configuration?.title = label("done", "Done")
    done.addTarget(self, action: #selector(complete), for: .touchUpInside)
    let actions = UIStackView(arrangedSubviews: [compare, photoButton, done])
    actions.axis = .horizontal
    actions.spacing = 8
    actions.distribution = .fillEqually

    let panel = UIStackView(arrangedSubviews: [scroll, actions])
    panel.axis = .vertical
    panel.spacing = 10
    panel.isLayoutMarginsRelativeArrangement = true
    panel.directionalLayoutMargins = NSDirectionalEdgeInsets(top: 12, leading: 12, bottom: 12, trailing: 12)
    panel.backgroundColor = UIColor.black.withAlphaComponent(0.55)
    panel.translatesAutoresizingMaskIntoConstraints = false
    view.addSubview(panel)

    let safe = view.safeAreaLayoutGuide
    NSLayoutConstraint.activate([
      sceneView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      sceneView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      sceneView.topAnchor.constraint(equalTo: view.topAnchor),
      sceneView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
      coaching.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      coaching.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      coaching.topAnchor.constraint(equalTo: view.topAnchor),
      coaching.bottomAnchor.constraint(equalTo: view.bottomAnchor),
      statusBox.leadingAnchor.constraint(equalTo: safe.leadingAnchor, constant: 12),
      statusBox.trailingAnchor.constraint(equalTo: safe.trailingAnchor, constant: -12),
      statusBox.topAnchor.constraint(equalTo: safe.topAnchor, constant: 12),
      status.leadingAnchor.constraint(equalTo: statusBox.leadingAnchor, constant: 14),
      status.trailingAnchor.constraint(equalTo: statusBox.trailingAnchor, constant: -14),
      status.topAnchor.constraint(equalTo: statusBox.topAnchor, constant: 10),
      status.bottomAnchor.constraint(equalTo: statusBox.bottomAnchor, constant: -10),
      panel.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      panel.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      panel.bottomAnchor.constraint(equalTo: view.bottomAnchor),
      actions.bottomAnchor.constraint(lessThanOrEqualTo: safe.bottomAnchor, constant: -8),
      actions.heightAnchor.constraint(equalToConstant: 48),
      scroll.heightAnchor.constraint(equalToConstant: 40),
      chips.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor),
      chips.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor),
      chips.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor),
      chips.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor),
      chips.heightAnchor.constraint(equalTo: scroll.frameLayoutGuide.heightAnchor),
    ])
    select(selected)
  }

  override func viewDidAppear(_ animated: Bool) {
    super.viewDidAppear(animated)
    guard !started, promise != nil else { return }
    started = true
    let configuration = ARWorldTrackingConfiguration()
    configuration.planeDetection = [.horizontal, .vertical]
    configuration.environmentTexturing = .automatic
    if ARWorldTrackingConfiguration.supportsFrameSemantics(.personSegmentationWithDepth) {
      configuration.frameSemantics.insert(.personSegmentationWithDepth)
    }
    sceneView.session.run(configuration)
    timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
      MainActor.assumeIsolated { self?.refreshStatus() }
    }
  }

  override func viewWillDisappear(_ animated: Bool) {
    super.viewWillDisappear(animated)
    timer?.invalidate()
    timer = nil
  }

  private func actionButton(_ title: String) -> UIButton {
    let button = UIButton(type: .system)
    var configuration = UIButton.Configuration.gray()
    configuration.title = title
    button.configuration = configuration
    return button
  }

  private func select(_ id: String) {
    let finish = finishes.first(where: { $0.id == id }) ?? finishes.first
    selected = finish?.id ?? ""
    painter.setFinish(finish)
    for (item, button) in finishButtons {
      let active = item.id == selected
      var configuration = UIButton.Configuration.filled()
      configuration.cornerStyle = .capsule
      configuration.title = active ? "✓ \(item.name)" : item.name
      configuration.baseBackgroundColor = active ? .white : UIColor(white: 0.23, alpha: 0.9)
      configuration.baseForegroundColor = active ? .black : .white
      button.configuration = configuration
    }
  }

  private func refreshStatus() {
    if painter.hasFailed() {
      fail()
      return
    }
    guard let frame = sceneView.session.currentFrame else { return }
    let counts = painter.counts()
    guard case .normal = frame.camera.trackingState else {
      status.text = label("hint", "Move the phone slowly so the camera can see the walls and floor.")
      return
    }
    if counts.walls == 0 && counts.floors == 0 {
      status.text = label("searching", "Point the camera at a wall or the floor.")
    } else if !counts.fullFloor {
      status.text = label("hint", "Scan the floor, then pan around the walls to extend the finish to the edges.")
    } else {
      status.text = "\(label("walls", "Walls")) · \(counts.walls)    \(label("floor", "Floor")) · \(counts.floors > 0 ? "✓" : "—")"
    }
  }

  @objc private func startCompare() {
    painter.setComparing(true)
  }

  @objc private func endCompare() {
    painter.setComparing(false)
  }

  @objc private func takePhoto() {
    let image = sceneView.snapshot()
    guard let data = image.jpegData(compressionQuality: 0.88) else { return }
    do {
      let caches = try FileManager.default.url(for: .cachesDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
      let folder = caches.appendingPathComponent("aftro-live", isDirectory: true)
      try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
      let file = folder.appendingPathComponent("live-\(Int(Date().timeIntervalSince1970 * 1000)).jpg")
      try data.write(to: file, options: .atomic)
      photos.append(file.absoluteString)
      updatePhotoTitle()
      UIImpactFeedbackGenerator(style: .light).impactOccurred()
      let flash = UIView(frame: view.bounds)
      flash.backgroundColor = .white
      flash.isUserInteractionEnabled = false
      view.addSubview(flash)
      UIView.animate(withDuration: 0.25, animations: { flash.alpha = 0 }, completion: { _ in flash.removeFromSuperview() })
    } catch {
      status.text = label("photoFailed", "The photo could not be saved.")
    }
  }

  private func updatePhotoTitle() {
    let base = label("photo", "Photo")
    var configuration = photoButton.configuration ?? .gray()
    configuration.title = photos.isEmpty ? base : "\(base) · \(photos.count)"
    photoButton.configuration = configuration
  }

  @objc private func complete() {
    guard let promise else { return }
    self.promise = nil
    finishSession()
    let result: [String: Any] = ["finish": selected, "photos": photos]
    let json = (try? JSONSerialization.data(withJSONObject: result)).flatMap { String(data: $0, encoding: .utf8) }
    dismiss(animated: true) { promise.resolve(json) }
  }

  private func fail() {
    guard promise != nil else { return }
    if !photos.isEmpty {
      complete()
      return
    }
    let promise = self.promise
    self.promise = nil
    finishSession()
    dismiss(animated: true) { promise?.reject("LIVE_FAILED", "ARKit could not run the live camera") }
  }

  private func finishSession() {
    timer?.invalidate()
    timer = nil
    sceneView.session.pause()
  }

  private func label(_ key: String, _ fallback: String) -> String {
    if let value = labels[key], !value.isEmpty { return value }
    return fallback
  }

  private static func parse(_ raw: String) -> (finishes: [LiveFinish], labels: [String: String], selected: String) {
    let object = (try? JSONSerialization.jsonObject(with: Data(raw.utf8))) as? [String: Any] ?? [:]
    let labels = (object["labels"] as? [String: Any] ?? [:]).compactMapValues { $0 as? String }
    let finishes = (object["finishes"] as? [[String: Any]] ?? []).compactMap { item -> LiveFinish? in
      guard let id = item["id"] as? String, !id.isEmpty else { return nil }
      let name = (item["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? id
      return LiveFinish(id: id, name: name, wall: color(item["wall"]), floor: color(item["floor"]), ceiling: color(item["ceiling"]))
    }
    let wanted = object["finish"] as? String
    let selected = finishes.first(where: { $0.id == wanted })?.id
      ?? finishes.first(where: { $0.paints })?.id
      ?? finishes.first?.id
      ?? ""
    return (finishes, labels, selected)
  }

  private static func color(_ value: Any?) -> UIColor? {
    guard var hex = (value as? String)?.trimmingCharacters(in: .whitespaces) else { return nil }
    if hex.hasPrefix("#") { hex.removeFirst() }
    guard hex.count == 6, let rgb = UInt32(hex, radix: 16) else { return nil }
    return UIColor(
      red: CGFloat((rgb >> 16) & 0xff) / 255,
      green: CGFloat((rgb >> 8) & 0xff) / 255,
      blue: CGFloat(rgb & 0xff) / 255,
      alpha: 1
    )
  }
}

/// Paints detected planes. SceneKit calls these delegate methods on its render thread,
/// so this type is not tied to the main actor and guards its state with a lock.
final class LivePlanePainter: NSObject, ARSCNViewDelegate {
  private struct Entry {
    let node: SCNNode
    let geometry: ARSCNPlaneGeometry
    var kind: LiveSurface?
    var width: Float
    var depth: Float
  }

  private struct Coverage {
    let bounds: LiveRoomBounds
    let floorY: Float
    let ceilingY: Float?
  }

  private let fullFloor = SCNNode()
  private let fullCeiling = SCNNode()
  private var lastBoundsCheck: TimeInterval = -.infinity
  private var roomCoverage: Set<LiveSurface> = []
  private var lastRoom: Coverage?
  private var coverageNeedsPaint = false
  private static let planks = makePlanks()
  private let lock = NSLock()
  private let device = MTLCreateSystemDefaultDevice()
  private var entries: [UUID: Entry] = [:]
  private var finish: LiveFinish?
  private var comparing = false
  private var cameraY: Float?
  private var highestCameraY: Float?
  private var failed = false

  func setFinish(_ finish: LiveFinish?) {
    lock.lock()
    self.finish = finish
    coverageNeedsPaint = true
    let current = Array(entries.values)
    lock.unlock()
    current.forEach(apply)
  }

  func setComparing(_ value: Bool) {
    lock.lock()
    comparing = value
    coverageNeedsPaint = true
    let current = Array(entries.values)
    lock.unlock()
    current.forEach(apply)
  }

  /// Polled by the controller so no closure has to cross from the render thread to the main actor.
  func hasFailed() -> Bool {
    lock.lock()
    defer { lock.unlock() }
    return failed
  }

  func counts() -> (walls: Int, floors: Int, fullFloor: Bool) {
    lock.lock()
    defer { lock.unlock() }
    let kinds = entries.values.map(\.kind)
    return (kinds.filter { $0 == .wall }.count, max(roomCoverage.contains(.floor) ? 1 : 0, kinds.filter { $0 == .floor }.count), roomCoverage.contains(.floor))
  }

  func renderer(_ renderer: SCNSceneRenderer, updateAtTime time: TimeInterval) {
    guard let position = renderer.pointOfView?.simdWorldPosition else { return }
    lock.lock()
    cameraY = position.y
    let referenceY = max(highestCameraY ?? position.y, position.y)
    highestCameraY = referenceY
    let repaint = coverageNeedsPaint
    coverageNeedsPaint = false
    let coverage = roomCoverage
    lock.unlock()
    if repaint {
      for (kind, node) in [(LiveSurface.floor, fullFloor), (.ceiling, fullCeiling)] where coverage.contains(kind) {
        if let plane = node.geometry as? SCNPlane {
          paint(node, geometry: plane, kind: kind, width: Float(plane.width), depth: Float(plane.height), isCoverage: true)
        }
      }
    }
    guard time - lastBoundsCheck >= 0.4, let view = renderer as? ARSCNView,
      let frame = view.session.currentFrame else { return }
    lastBoundsCheck = time
    if case .normal = frame.camera.trackingState {
      updateCoverage(frame.anchors.compactMap { $0 as? ARPlaneAnchor }, position: position,
                     referenceY: referenceY, root: view.scene.rootNode)
    } else {
      applyCoverage(nil, root: view.scene.rootNode)
    }
  }

  private func updateCoverage(_ planes: [ARPlaneAnchor], position: SIMD3<Float>, referenceY: Float, root: SCNNode) {
    let inside = SIMD2<Float>(position.x, position.z)
    if let previous = lastRoom, !previous.bounds.contains(inside, padding: 0.5) { lastRoom = nil }
    func largest(_ kind: LiveSurface) -> ARPlaneAnchor? {
      planes.filter { LivePlanePainter.kind(of: $0, cameraY: position.y, referenceY: referenceY) == kind }.max {
        $0.planeExtent.width * $0.planeExtent.height < $1.planeExtent.width * $1.planeExtent.height
      }
    }
    func center(_ plane: ARPlaneAnchor) -> SIMD4<Float> {
      plane.transform * SIMD4<Float>(plane.center.x, plane.center.y, plane.center.z, 1)
    }
    if let floor = largest(.floor) {
      let floorCenter = center(floor)
      let walls = planes.filter { LivePlanePainter.kind(of: $0, cameraY: position.y, referenceY: referenceY) == .wall }
        .compactMap { LiveRoomBounds.Wall($0, floor: floorCenter.y) }
      let fallback = SIMD2<Float>(floorCenter.x, floorCenter.z)
      if let bounds = LiveRoomBounds(walls: walls, inside: inside) ?? LiveRoomBounds(walls: walls, inside: fallback),
        bounds.contains(inside, padding: 0.5) {
        let detectedCeiling = largest(.ceiling).map { center($0).y }
        let ceilingY = detectedCeiling.flatMap { (1.8...6).contains($0 - floorCenter.y) ? $0 : nil }
        let previousCeiling = lastRoom.flatMap { abs($0.floorY - floorCenter.y) < 0.15 ? $0.ceilingY : nil }
        lastRoom = Coverage(bounds: bounds, floorY: floorCenter.y, ceilingY: ceilingY ?? previousCeiling)
      }
    }
    applyCoverage(lastRoom, root: root)
  }

  private func applyCoverage(_ room: Coverage?, root: SCNNode) {
    var coverage: Set<LiveSurface> = []
    if let room {
      drawCoverage(fullFloor, bounds: room.bounds, y: room.floorY, kind: .floor, root: root)
      coverage.insert(.floor)
      if let y = room.ceilingY {
        drawCoverage(fullCeiling, bounds: room.bounds, y: y, kind: .ceiling, root: root)
        coverage.insert(.ceiling)
      }
    }
    if !coverage.contains(.floor) { fullFloor.isHidden = true }
    if !coverage.contains(.ceiling) { fullCeiling.isHidden = true }
    lock.lock()
    let changed = coverage != roomCoverage
    roomCoverage = coverage
    let current = changed ? Array(entries.values) : []
    lock.unlock()
    current.forEach(apply)
  }

  private func drawCoverage(_ node: SCNNode, bounds: LiveRoomBounds, y: Float, kind: LiveSurface, root: SCNNode) {
    let width = simd_length(bounds.along), depth = simd_length(bounds.across)
    let center = bounds.corner + (bounds.along + bounds.across) / 2
    let right = SIMD3<Float>(bounds.along.x / width, 0, bounds.along.y / width)
    let across = SIMD3<Float>(bounds.across.x / depth, 0, bounds.across.y / depth)
    let normal = simd_cross(right, across)
    let geometry = node.geometry as? SCNPlane ?? SCNPlane()
    geometry.width = CGFloat(width)
    geometry.height = CGFloat(depth)
    node.geometry = geometry
    node.simdTransform = simd_float4x4(columns: (SIMD4<Float>(right, 0), SIMD4<Float>(across, 0),
      SIMD4<Float>(normal, 0), SIMD4<Float>(center.x, y, center.y, 1)))
    if node.parent == nil { root.addChildNode(node) }
    paint(node, geometry: geometry, kind: kind, width: width, depth: depth, isCoverage: true)
  }

  func renderer(_ renderer: SCNSceneRenderer, nodeFor anchor: ARAnchor) -> SCNNode? {
    anchor is ARPlaneAnchor ? SCNNode() : nil
  }

  func renderer(_ renderer: SCNSceneRenderer, didAdd node: SCNNode, for anchor: ARAnchor) {
    guard let plane = anchor as? ARPlaneAnchor, let device, let geometry = ARSCNPlaneGeometry(device: device) else { return }
    geometry.update(from: plane.geometry)
    let child = SCNNode(geometry: geometry)
    child.isHidden = true
    node.addChildNode(child)
    lock.lock()
    let entry = Entry(
      node: child,
      geometry: geometry,
      kind: LivePlanePainter.kind(of: plane, cameraY: cameraY, referenceY: highestCameraY),
      width: plane.planeExtent.width,
      depth: plane.planeExtent.height
    )
    entries[plane.identifier] = entry
    lock.unlock()
    apply(entry)
  }

  func renderer(_ renderer: SCNSceneRenderer, didUpdate node: SCNNode, for anchor: ARAnchor) {
    guard let plane = anchor as? ARPlaneAnchor else { return }
    lock.lock()
    guard var entry = entries[plane.identifier] else {
      lock.unlock()
      return
    }
    entry.kind = LivePlanePainter.kind(of: plane, cameraY: cameraY, referenceY: highestCameraY)
    entry.width = plane.planeExtent.width
    entry.depth = plane.planeExtent.height
    entries[plane.identifier] = entry
    lock.unlock()
    entry.geometry.update(from: plane.geometry)
    apply(entry)
  }

  func renderer(_ renderer: SCNSceneRenderer, didRemove node: SCNNode, for anchor: ARAnchor) {
    lock.lock()
    entries[anchor.identifier] = nil
    lock.unlock()
  }

  func session(_ session: ARSession, didFailWithError error: Error) {
    lock.lock()
    failed = true
    lock.unlock()
  }

  private func apply(_ entry: Entry) {
    paint(entry.node, geometry: entry.geometry, kind: entry.kind, width: entry.width, depth: entry.depth, isCoverage: false)
  }

  private func paint(_ node: SCNNode, geometry: SCNGeometry, kind: LiveSurface?, width: Float, depth: Float,
                     isCoverage: Bool) {
    lock.lock()
    let finish = self.finish
    let comparing = self.comparing
    let covered = !isCoverage && kind.map { roomCoverage.contains($0) } == true
    lock.unlock()
    var color: UIColor?
    switch kind {
    case .wall: color = finish?.wall
    case .floor: color = finish?.floor
    case .ceiling: color = finish?.ceiling
    case nil: color = nil
    }
    guard let color, finish?.paints == true, !comparing, !covered else {
      node.isHidden = true
      return
    }
    let material = geometry.firstMaterial ?? SCNMaterial()
    material.lightingModel = .physicallyBased
    material.isDoubleSided = true
    material.metalness.contents = 0.0
    material.transparency = 0.92
    if kind == .floor {
      material.diffuse.contents = LivePlanePainter.planks
      material.diffuse.wrapS = .repeat
      material.diffuse.wrapT = .repeat
      // Texture coordinates span the plane extent, so scale them to keep 1.2 m boards.
      material.diffuse.contentsTransform = SCNMatrix4MakeScale(max(width, 0.1) / 1.2, max(depth, 0.1) / 1.2, 1)
      material.multiply.contents = color
      material.roughness.contents = 0.6
    } else {
      material.diffuse.contents = color
      material.diffuse.contentsTransform = SCNMatrix4Identity
      material.multiply.contents = UIColor.white
      material.roughness.contents = 0.9
    }
    geometry.firstMaterial = material
    node.isHidden = false
  }

  private static func kind(of plane: ARPlaneAnchor, cameraY: Float?, referenceY: Float?) -> LiveSurface? {
    if ARPlaneAnchor.isClassificationSupported {
      switch plane.classification {
      case .wall: return .wall
      case .floor: return .floor
      case .ceiling: return .ceiling
      case .door, .window, .table, .seat: return nil
      default: break
      }
    }
    let area = plane.planeExtent.width * plane.planeExtent.height
    if plane.alignment == .vertical { return area >= 0.2 ? .wall : nil }
    guard let cameraY else { return nil }
    let y = plane.transform.columns.3.y
    if y < (referenceY ?? cameraY) - 0.8 && area >= 0.3 { return .floor }
    if y > cameraY + 0.4 { return .ceiling }
    return nil
  }

  /// A seamless grayscale plank tile (six 0.2 m rows of 1.2 m boards); the floor color is multiplied on top.
  private static func makePlanks() -> UIImage {
    let size = CGSize(width: 512, height: 512)
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    var seed: UInt32 = 7
    func random() -> CGFloat {
      seed = seed &* 1_103_515_245 &+ 12_345
      return CGFloat((seed >> 16) & 0x7fff) / 32767
    }
    return UIGraphicsImageRenderer(size: size, format: format).image { context in
      let cg = context.cgContext
      let rows = 6
      let rowHeight = size.height / CGFloat(rows)
      for row in 0..<rows {
        let top = CGFloat(row) * rowHeight
        let seam = random() * size.width
        for (start, end) in [(0, seam), (seam, size.width)] where end > start {
          let tone = 0.82 + 0.18 * random()
          cg.setFillColor(UIColor(white: tone, alpha: 1).cgColor)
          cg.fill(CGRect(x: start, y: top, width: end - start, height: rowHeight))
          cg.setStrokeColor(UIColor(white: tone - 0.07, alpha: 0.6).cgColor)
          cg.setLineWidth(1)
          for _ in 0..<6 {
            let y = top + 3 + random() * (rowHeight - 6)
            cg.move(to: CGPoint(x: start, y: y))
            cg.addLine(to: CGPoint(x: end, y: y + (random() - 0.5) * 4))
            cg.strokePath()
          }
        }
        cg.setFillColor(UIColor(white: 0.5, alpha: 1).cgColor)
        cg.fill(CGRect(x: seam, y: top, width: 2, height: rowHeight))
        cg.fill(CGRect(x: 0, y: top, width: size.width, height: 2))
      }
    }
  }
}
