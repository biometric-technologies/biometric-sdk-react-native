import Foundation
import BiometricSdk

@objc(BiometricSdkReactNative)
class BiometricSdkReactNative: NSObject {
    
    @objc
    func configure(_ configuration: NSDictionary,
                   resolve:  @escaping RCTPromiseResolveBlock,
                   reject: @escaping RCTPromiseRejectBlock) -> Void {
        NSLog("Initializing Biometric SDK with config: %@", dump(configuration))
        DispatchQueue.global(qos: .default).async {
            do {
                var builder = BiometricSdkConfigBuilder()
                if (configuration.value(forKey: "withFace") != nil) {
                    let faceModelPath = configuration.value(forKeyPath: "withFace.encoder.tfModel.path") as! String
                    let faceModelChecksum = configuration.value(forKeyPath: "withFace.encoder.tfModel.modelChecksum") as? String
                    let faceModelinputWidth = configuration.value(forKeyPath: "withFace.encoder.tfModel.inputWidth") as! Int32
                    let faceModelinputHeight = configuration.value(forKeyPath: "withFace.encoder.tfModel.inputHeight") as! Int32
                    let faceModeloutputLenghth = configuration.value(forKeyPath: "withFace.encoder.tfModel.outputLength") as! Int32
                    let faceMatcherThreshold = configuration.value(forKeyPath: "withFace.matcher.threshold") as! Double
                    let encoderProperties = FaceEncodeProperties(
                        tfModel:
                            FaceNetModelConfiguration(
                                path: faceModelPath,
                                inputWidth:  faceModelinputWidth,
                                inputHeight: faceModelinputHeight,
                                outputLength: faceModeloutputLenghth,
                                modelChecksum: faceModelChecksum,
                                modelChecksumMethod: faceModelChecksum != nil ? HashMethod.sha256 : nil,
                                overrideCacheOnWrongChecksum: faceModelChecksum != nil ? true : nil
                            )
                    )
                    var livenessProperties: FaceLivenessDetectionProperties? = nil
                    if (configuration.value(forKeyPath: "withFace.liveness") != nil) {
                        var livenessPhoto: LivenessModelPhotoConfiguration? = nil
                        if (configuration.value(forKeyPath: "withFace.liveness.photo") != nil) {
                            let livenessModelPath = configuration.value(forKeyPath: "withFace.liveness.photo.path") as! String
                            let livenessModelChecksum = configuration.value(forKeyPath: "withFace.liveness.photo.modelChecksum") as? String
                            let livenessModelinputWidth = configuration.value(forKeyPath: "withFace.liveness.photo.inputWidth") as! Int32
                            let livenessModelinputHeight = configuration.value(forKeyPath: "withFace.liveness.photo.inputHeight") as! Int32
                            let livenessModelthreshold = configuration.value(forKeyPath: "withFace.liveness.photo.threshold") as! Double
                            livenessPhoto = LivenessModelPhotoConfiguration(
                                path: livenessModelPath,
                                inputWidth: livenessModelinputWidth,
                                inputHeight: livenessModelinputHeight,
                                threshold: livenessModelthreshold,
                                modelChecksum: livenessModelChecksum,
                                modelChecksumMethod: livenessModelChecksum != nil ? HashMethod.sha256 : nil,
                                overrideCacheOnWrongChecksum: livenessModelChecksum != nil ? true : nil
                            )
                        }
                        var livenesPosition: LivenessModelPositionConfiguration? = nil
                        if (configuration.value(forKeyPath: "withFace.liveness.direction") != nil) {
                            let livenessModelthreshold = configuration.value(forKeyPath: "withFace.liveness.direction.threshold") as! Double
                            livenesPosition = LivenessModelPositionConfiguration(threshold: livenessModelthreshold)
                        }
                        var headTurn: HeadTurnLivenessProperties? = nil
                        if let config = configuration.value(forKeyPath: "withFace.liveness.headTurn") as? NSDictionary {
                            headTurn = try BiometricSdkReactNative.headTurnProperties(config)
                        }
                        livenessProperties = FaceLivenessDetectionProperties(
                            photo: livenessPhoto, position: livenesPosition, headTurn: headTurn)
                    }
                    builder = builder
                        .withFace(extractor: FaceExtractProperties(),
                                  encoder: encoderProperties,
                                  matcher: FaceMatchProperties(threshold: faceMatcherThreshold),
                                  liveness: livenessProperties)
                }
                try BiometricSdkFactory.shared.initialize(config: builder.build())
                resolve(nil)
            } catch {
                reject("BIOMETRIC_SDK_CONFIG_ERROR", error.localizedDescription, error)
            }
        }
    }
    
    @objc
    func faceExtractAndEncode(_ b64Img: NSString,
                              resolve:  @escaping RCTPromiseResolveBlock,
                              reject: @escaping RCTPromiseRejectBlock) -> Void {
        let instance = BiometricSdkFactory.shared.getInstance()!
        let template = BiometricSdkReactNative.withNativeImage(b64Img) {
            instance.face().encoder().extractAndEncode(nativeImage: $0)
        }
        if (template != nil) {
            let templateStr = template!.base64EncodedString() as NSString
            resolve(templateStr)
        } else {
            reject("FACE_EXTRACT_ERROR", "No biometrics were found on image", nil)
        }
    }
    
    @objc
    func faceCompare(_ b64Template1: NSString,
                     b64Template2: NSString,
                     resolve:  @escaping RCTPromiseResolveBlock,
                     reject: @escaping RCTPromiseRejectBlock) -> Void {
        let instance = BiometricSdkFactory.shared.getInstance()!
        let sample1 = Data(base64Encoded: b64Template1 as String)!
        let sample2 = Data(base64Encoded: b64Template2 as String)!
        resolve(instance.face().matcher().matches(sample1: sample1, sample2: sample2))
    }
    
    @objc
    func faceScore(_ b64Template1: NSString,
                   b64Template2: NSString,
                   resolve:  @escaping RCTPromiseResolveBlock,
                   reject: @escaping RCTPromiseRejectBlock) -> Void {
        let instance = BiometricSdkFactory.shared.getInstance()!
        let sample1 = Data(base64Encoded: b64Template1 as String)!
        let sample2 = Data(base64Encoded: b64Template2 as String)!
        resolve(instance.face().matcher().matchScore(sample1: sample1, sample2: sample2))
    }
    
    @objc
    func livenessScore(_ b64Img: NSString,
                       resolve:  @escaping RCTPromiseResolveBlock,
                       reject: @escaping RCTPromiseRejectBlock) -> Void {
        let instance = BiometricSdkFactory.shared.getInstance()!
        resolve(BiometricSdkReactNative.withNativeImage(b64Img) {
            instance.face().livenessPhoto().extractAndScore(nativeImage: $0)
        })
    }
    
    @objc
    func livenessValidate(_ b64Img: NSString,
                          resolve:  @escaping RCTPromiseResolveBlock,
                          reject: @escaping RCTPromiseRejectBlock) -> Void {
        let instance = BiometricSdkFactory.shared.getInstance()!
        resolve(BiometricSdkReactNative.withNativeImage(b64Img) {
            instance.face().livenessPhoto().extractAndValidate(nativeImage: $0)
        })
    }
    
    @objc
    func livenessGetDirection(_ b64Img: NSString,
                              resolve:  @escaping RCTPromiseResolveBlock,
                              reject: @escaping RCTPromiseRejectBlock) -> Void {
        let instance = BiometricSdkFactory.shared.getInstance()!
        resolve(BiometricSdkReactNative.withNativeImage(b64Img) {
            instance.face().livenessPosition().detectPosition(nativeImage: $0)
        })
    }

    /// withFace.liveness.headTurn of the JavaScript configuration (HeadTurnConfig in src/index.tsx).
    private static func headTurnProperties(_ c: NSDictionary) throws -> HeadTurnLivenessProperties {
        guard let meshPath = c.value(forKeyPath: "faceMesh.path") as? String,
              let parallaxThreshold = c.value(forKey: "parallaxThreshold") as? Double else {
            throw NSError(domain: "BiometricSdkReactNative", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "headTurn needs faceMesh.path and parallaxThreshold"])
        }
        let meshChecksum = c.value(forKeyPath: "faceMesh.modelChecksum") as? String
        var light: HeadTurnLightProperties? = nil
        if let l = c.value(forKey: "light") as? NSDictionary {
            let source = l.value(forKey: "source") as? String
            guard source == "screenColour" || source == "torch",
                  let threshold = l.value(forKey: "threshold") as? Double else {
                throw NSError(domain: "BiometricSdkReactNative", code: 1,
                              userInfo: [NSLocalizedDescriptionKey: "headTurn.light needs source screenColour or torch and threshold"])
            }
            light = HeadTurnLightProperties(
                source: source == "torch" ? HeadTurnLightSource.torch : HeadTurnLightSource.screenColour,
                threshold: threshold)
        }
        return HeadTurnLivenessProperties(
            faceMesh: FaceMeshModelConfiguration(
                path: meshPath,
                modelChecksum: meshChecksum,
                modelChecksumMethod: meshChecksum != nil ? HashMethod.sha256 : nil,
                overrideCacheOnWrongChecksum: meshChecksum != nil ? true : nil
            ),
            parallaxThreshold: parallaxThreshold,
            turnDegrees: c.value(forKey: "turnDegrees") as? Double ?? 20.0,
            steps: Int32(c.value(forKey: "steps") as? Int ?? 3),
            stepTimeoutMillis: Int64(c.value(forKey: "stepTimeoutMillis") as? Double ?? 4000),
            light: light,
            integrity: CaptureIntegrityProperties(
                rejectCompromisedDevice: c.value(forKeyPath: "integrity.rejectCompromisedDevice") as? Bool ?? false,
                rejectIrregularFrames: c.value(forKeyPath: "integrity.rejectIrregularFrames") as? Bool ?? false
            )
        )
    }

    /// Decodes a base64 JPEG or PNG and hands it to the SDK as a NativeImage, which wraps a CGImage
    /// reference since SDK 0.7.0. The CGImage stays alive until the SDK call returns.
    private static func withNativeImage<T>(_ b64Img: NSString, _ body: (NativeImage) -> T) -> T {
        let imageData = Data(base64Encoded: b64Img as String)!
        let cgImage = UIImage(data: imageData)!.cgImage!
        return withExtendedLifetime(cgImage) {
            body(NativeImage(cgImage: Unmanaged.passUnretained(cgImage).toOpaque()))
        }
    }
}
