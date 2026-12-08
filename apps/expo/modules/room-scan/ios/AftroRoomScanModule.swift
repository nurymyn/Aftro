import ARKit
import ExpoModulesCore
import RoomPlan
import UIKit

public final class AftroRoomScanModule: Module {
  public func definition() -> ModuleDefinition {
    Name("AftroRoomScan")

    AsyncFunction("isSupported") {
      MainActor.assumeIsolated { RoomCaptureSession.isSupported }
    }.runOnQueue(.main)

    AsyncFunction("startScan") { (labels: [String: String], promise: Promise) in
      MainActor.assumeIsolated {
        guard RoomCaptureSession.isSupported,
              let presenter = self.appContext?.utilities?.currentViewController(),
              !(presenter is RoomScannerController) else {
          promise.reject("SCAN_UNAVAILABLE", "RoomPlan is unavailable")
          return
        }

        let controller = RoomScannerController(labels: labels, promise: promise)
        controller.modalPresentationStyle = .fullScreen
        presenter.present(controller, animated: true)
      }
    }.runOnQueue(.main)

    AsyncFunction("isLiveSupported") {
      ARWorldTrackingConfiguration.isSupported
    }.runOnQueue(.main)

    AsyncFunction("startLive") { (config: String, promise: Promise) in
      MainActor.assumeIsolated {
        guard ARWorldTrackingConfiguration.isSupported,
              let presenter = self.appContext?.utilities?.currentViewController(),
              !(presenter is LiveCameraController) else {
          promise.reject("LIVE_UNAVAILABLE", "The live camera is unavailable")
          return
        }

        let controller = LiveCameraController(config: config, promise: promise)
        controller.modalPresentationStyle = .fullScreen
        presenter.present(controller, animated: true)
      }
    }.runOnQueue(.main)
  }
}

@MainActor
private final class RoomScannerController: UIViewController, RoomCaptureViewDelegate {
  private let capture = RoomCaptureView(frame: .zero)
  private let labels: [String: String]
  private var promise: Promise?
  private var capturing = false
  private let finishButton = UIButton(type: .system)

  init(labels: [String: String], promise: Promise) {
    self.labels = labels
    self.promise = promise
    super.init(nibName: nil, bundle: nil)
  }

  required init?(coder: NSCoder) { nil }

  override func viewDidLoad() {
    super.viewDidLoad()
    view.backgroundColor = .black
    capture.delegate = self
    capture.translatesAutoresizingMaskIntoConstraints = false
    view.addSubview(capture)

    let cancel = UIButton(type: .system)
    cancel.setTitle(labels["cancel"] ?? "Cancel", for: .normal)
    cancel.addTarget(self, action: #selector(cancelScan), for: .touchUpInside)
    finishButton.setTitle(labels["finish"] ?? "Done", for: .normal)
    finishButton.addTarget(self, action: #selector(stopScan), for: .touchUpInside)
    let actions = UIStackView(arrangedSubviews: [cancel, finishButton])
    actions.axis = .horizontal
    actions.distribution = .fillEqually
    actions.backgroundColor = .systemBackground
    actions.layer.cornerRadius = 16
    actions.translatesAutoresizingMaskIntoConstraints = false
    view.addSubview(actions)
    NSLayoutConstraint.activate([
      capture.leadingAnchor.constraint(equalTo: view.leadingAnchor),
      capture.trailingAnchor.constraint(equalTo: view.trailingAnchor),
      capture.topAnchor.constraint(equalTo: view.topAnchor),
      capture.bottomAnchor.constraint(equalTo: actions.topAnchor),
      actions.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 16),
      actions.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -16),
      actions.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor),
      actions.heightAnchor.constraint(equalToConstant: 52),
    ])
  }

  override func viewDidAppear(_ animated: Bool) {
    super.viewDidAppear(animated)
    guard !capturing, finishButton.isEnabled else { return }
    capturing = true
    capture.captureSession.run(configuration: RoomCaptureSession.Configuration())
  }

  @objc private func stopScan() {
    guard capturing else { return }
    finishButton.isEnabled = false
    capturing = false
    capture.captureSession.stop()
  }

  @objc private func cancelScan() {
    let result = takePromise()
    capture.delegate = nil
    if capturing { capture.captureSession.stop() }
    dismiss(animated: true) { result?.resolve(nil) }
  }

  func captureView(shouldPresent data: CapturedRoomData, error: Error?) -> Bool {
    if error != nil { fail(); return false }
    return promise != nil
  }

  func captureView(didPresent room: CapturedRoom, error: Error?) {
    guard error == nil else { fail(); return }
    let result = takePromise()
    let payload: [String: Any] = [
      "engine": "roomplan",
      "walls": room.walls.map(surface),
      "doors": room.doors.map(surface),
      "windows": room.windows.map(surface),
      "openings": room.openings.map(surface),
    ]
    capture.delegate = nil
    dismiss(animated: true) { result?.resolve(payload) }
  }

  private func surface(_ surface: CapturedRoom.Surface) -> [String: Double] {
    let transform = surface.transform.columns
    let center = transform.3
    let half = surface.dimensions.x / 2
    let side = transform.0 * half
    return [
      "x1": Double(center.x - side.x), "z1": Double(center.z - side.z),
      "x2": Double(center.x + side.x), "z2": Double(center.z + side.z),
      "bottom": Double(center.y - surface.dimensions.y / 2),
      "top": Double(center.y + surface.dimensions.y / 2),
    ]
  }

  private func takePromise() -> Promise? {
    let result = promise
    promise = nil
    return result
  }

  private func fail() {
    let result = takePromise()
    capture.delegate = nil
    dismiss(animated: true) { result?.reject("SCAN_FAILED", "RoomPlan could not process the scan") }
  }
}
