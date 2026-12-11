import AVFoundation
import BiometricSdk
import CoreImage
import CryptoKit
import UIKit

@objc(HeadTurnLivenessViewManager)
class HeadTurnLivenessViewManager: RCTViewManager {
    override func view() -> UIView! {
        return HeadTurnLivenessView()
    }

    override static func requiresMainQueueSetup() -> Bool {
        return true
    }
}

/// The head-turn liveness check on the camera stream: a camera preview that runs the SDK's HeadTurnLivenessCheck on
/// every frame at the camera's own rate, fills itself with the colour of the light sequence on the front camera and
/// switches the torch on the back camera. JavaScript gets the prompt to show (onProgress) and the outcome
/// (onResult). The app must hold the camera permission (NSCameraUsageDescription).
class HeadTurnLivenessView: UIView, AVCaptureVideoDataOutputSampleBufferDelegate {
    @objc var onProgress: RCTDirectEventBlock?
    @objc var onResult: RCTDirectEventBlock?

    @objc var camera: NSString = "front" {
        didSet {
            if running { configureSession() }
        }
    }

    /// Carried into the check's summary; set it before active becomes true.
    @objc var serverChallenge: NSString?

    @objc var active: Bool = false {
        didSet {
            if active == oldValue { return }
            if active { start() } else { stop() }
        }
    }

    private let session = AVCaptureSession()
    private let previewLayer: AVCaptureVideoPreviewLayer
    private let overlay = UIView()
    private let queue = DispatchQueue(label: "net.iriscan.headturn")
    private let ciContext = CIContext()
    private var device: AVCaptureDevice?
    private var running = false
    /// The app's idle timer setting while a check keeps the screen awake; nil when no check does.
    private var savedIdleTimerDisabled: Bool?
    private var savedBrightness: CGFloat?

    // read and written on `queue` only
    private var check: HeadTurnLivenessCheck?
    private var lastProgress: String?
    private var lastColour: ColourChallenge.Colour?
    private var lastTorch = false
    private var frames = 0
    private var totalSeconds = 0.0
    private var maxSeconds = 0.0

    override init(frame: CGRect) {
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        super.init(frame: frame)
        previewLayer.videoGravity = .resizeAspectFill
        layer.addSublayer(previewLayer)
        overlay.isHidden = true
        addSubview(overlay)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not used")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        previewLayer.frame = bounds
        overlay.frame = bounds
    }

    override func removeFromSuperview() {
        if active { active = false }
        super.removeFromSuperview()
    }

    private func start() {
        guard let sdk = BiometricSdkFactory.shared.getInstance() else {
            active = false
            emitResult("ERROR", "configure the SDK first")
            return
        }
        let c = sdk.face().livenessHeadTurn().start(serverChallenge: serverChallenge as String?)
        // the light sequence and the turns run for several seconds without a touch: keep the screen on meanwhile
        if savedIdleTimerDisabled == nil {
            savedIdleTimerDisabled = UIApplication.shared.isIdleTimerDisabled
            UIApplication.shared.isIdleTimerDisabled = true
        }
        queue.async {
            self.check = c
            self.lastProgress = nil
            self.lastColour = nil
            self.lastTorch = false
            self.frames = 0
            self.totalSeconds = 0
            self.maxSeconds = 0
        }
        configureSession()
    }

    private func stop() {
        queue.async { self.check = nil }
        showLight(nil, torch: false)
        if let d = savedIdleTimerDisabled {
            UIApplication.shared.isIdleTimerDisabled = d
            savedIdleTimerDisabled = nil
        }
        queue.async {
            if self.session.isRunning { self.session.stopRunning() }
        }
        running = false
    }

    private func configureSession() {
        running = true
        let position: AVCaptureDevice.Position = camera == "back" ? .back : .front
        queue.async {
            self.session.beginConfiguration()
            for input in self.session.inputs { self.session.removeInput(input) }
            for output in self.session.outputs { self.session.removeOutput(output) }
            // the evaluation used frames of about 640 x 480; DenseFlow's cost grows with the area
            if self.session.canSetSessionPreset(.vga640x480) { self.session.sessionPreset = .vga640x480 }
            guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position),
                  let input = try? AVCaptureDeviceInput(device: device),
                  self.session.canAddInput(input) else {
                self.session.commitConfiguration()
                self.emitResult("ERROR", "no camera")
                return
            }
            self.session.addInput(input)
            self.device = device
            let output = AVCaptureVideoDataOutput()
            output.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA]
            output.alwaysDiscardsLateVideoFrames = true
            output.setSampleBufferDelegate(self, queue: self.queue)
            if self.session.canAddOutput(output) { self.session.addOutput(output) }
            if let connection = output.connection(with: .video) {
                if connection.isVideoOrientationSupported { connection.videoOrientation = .portrait }
                if connection.isVideoMirroringSupported { connection.isVideoMirrored = false }
            }
            self.session.commitConfiguration()
            if !self.session.isRunning { self.session.startRunning() }
        }
    }

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer,
                       from connection: AVCaptureConnection) {
        guard let c = check, let pixels = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let started = CACurrentMediaTime()
        let image = CIImage(cvPixelBuffer: pixels)
        guard let cgImage = ciContext.createCGImage(image, from: image.extent) else { return }
        let millis = Int64(CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sampleBuffer)) * 1000)
        let state = withExtendedLifetime(cgImage) {
            c.onFrame(image: NativeImage(cgImage: Unmanaged.passUnretained(cgImage).toOpaque()), timestampMillis: millis)
        }
        // conversion and the check on this queue, for the time per frame on the phone (L7)
        let spent = CACurrentMediaTime() - started
        frames += 1
        totalSeconds += spent
        maxSeconds = max(maxSeconds, spent)
        let colour = c.screenColour
        let torch = c.torchOn
        if colour != lastColour || torch != lastTorch {
            lastColour = colour
            lastTorch = torch
            DispatchQueue.main.async { self.showLight(colour, torch: torch) }
        }
        if state != HeadTurnLivenessState.inProgress {
            check = nil
            DispatchQueue.main.async { self.showLight(nil, torch: false) }
            let light = c.lightScore?.doubleValue
            emitResult(state.name, nil, timing: [
                "frames": frames,
                "meanFrameMillis": frames == 0 ? 0 : totalSeconds * 1000 / Double(frames),
                "maxFrameMillis": maxSeconds * 1000,
            ], scores: [
                // null for a missing score, for setting thresholds from own captures
                "parallax": c.parallaxScores.map { (s: KotlinDouble) -> Any in s.doubleValue.isNaN ? NSNull() : s.doubleValue },
                "light": light.map { $0.isNaN ? NSNull() : $0 as Any } ?? NSNull(),
            ], integrity: integrity(c))
            return
        }
        let direction = c.currentDirection?.intValue
        let key = "\(String(describing: direction)) \(c.waitingForStraight) \(c.inLightPhase)"
        if key != lastProgress {
            lastProgress = key
            let names = ["STRAIGHT", "LEFT", "RIGHT", "UP", "DOWN"]
            let body: [String: Any] = [
                "direction": direction.map { names[Int($0)] } ?? NSNull(),
                "waitingForStraight": c.waitingForStraight,
                "inLightPhase": c.inLightPhase,
            ]
            DispatchQueue.main.async { self.onProgress?(body) }
        }
    }

    /// Main thread: the light of the sequence, or none.
    private func showLight(_ colour: ColourChallenge.Colour?, torch: Bool) {
        if let colour = colour {
            overlay.backgroundColor = colour == ColourChallenge.Colour.red ? .red
                : colour == ColourChallenge.Colour.green ? .green : .blue
            overlay.isHidden = false
            if savedBrightness == nil {
                savedBrightness = UIScreen.main.brightness
                UIScreen.main.brightness = 1
            }
        } else {
            overlay.isHidden = true
            if let b = savedBrightness {
                UIScreen.main.brightness = b
                savedBrightness = nil
            }
        }
        if let device = device, device.hasTorch, (try? device.lockForConfiguration()) != nil {
            device.torchMode = torch ? .on : .off
            device.unlockForConfiguration()
        }
    }

    /// The integrity signals, and the summary with its SHA-256 for a platform attestation.
    private func integrity(_ c: HeadTurnLivenessCheck) -> [String: Any] {
        let summary = c.summary()
        let digest = SHA256.hash(data: Data(summary.utf8)).map { String(format: "%02x", $0) }.joined()
        return [
            "signals": c.integritySignals.map { "\($0)" },
            "summary": summary,
            "summarySha256": digest,
        ]
    }

    private func emitResult(_ result: String, _ message: String?, timing: [String: Any]? = nil,
                            scores: [String: Any]? = nil, integrity: [String: Any]? = nil) {
        var body: [String: Any] = ["result": result]
        if let message = message { body["message"] = message }
        if let timing = timing { body["timing"] = timing }
        if let scores = scores { body["scores"] = scores }
        if let integrity = integrity { body["integrity"] = integrity }
        DispatchQueue.main.async { self.onResult?(body) }
    }
}
