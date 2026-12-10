/**
 * A test app for HeadTurnLivenessView on a phone: start a check, follow the prompts, read the result, the scores
 * and the time per frame. The CI workflow build-android.yml builds it into a release APK (signed with the debug
 * key) with the face mesh model bundled as an asset, and build-ios.yml builds it for the iOS simulator with the
 * model in the app bundle; the FaceNet model is downloaded on first start. The
 * thresholds here are working values for trying the check, not published ones.
 */
import React, { useEffect, useState } from 'react';
import { Button, PermissionsAndroid, Platform, SafeAreaView, ScrollView, StyleSheet, Text, View } from 'react-native';
import {
  configure,
  HeadTurnLivenessView,
  type HeadTurnOutcome,
  type HeadTurnProgress,
} from '@iriscan/biometric-sdk-react-native';

const PARALLAX_THRESHOLD = -8.0656;
const LIGHT_THRESHOLD = 0.3;

type Light = 'none' | 'screenColour' | 'torch';

async function setUp(light: Light): Promise<string | null> {
  if (Platform.OS === 'android') {
    const granted = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.CAMERA);
    if (granted !== PermissionsAndroid.RESULTS.GRANTED) return 'no camera permission';
  }
  const ok = await configure({
    withFace: {
      encoder: {
        tfModel: {
          path: 'https://github.com/biometric-technologies/tensorflow-facenet-model-test/raw/master/model.tflite',
          inputWidth: 160,
          inputHeight: 160,
          outputLength: 512,
          modelChecksum: '797b4d99794965749635352d55da38d4748c28c659ee1502338badee4614ed06',
        },
      },
      matcher: { threshold: 1.0 },
      liveness: {
        headTurn: {
          // bundled with the app: Android assets, the iOS app bundle
          faceMesh: { path: Platform.OS === 'ios' ? 'bundle:face_landmark.tflite' : 'assets:face_landmark.tflite' },
          parallaxThreshold: PARALLAX_THRESHOLD,
          ...(light === 'none' ? {} : { light: { source: light, threshold: LIGHT_THRESHOLD } }),
        },
      },
    },
  });
  return ok ? null : 'configure failed (see the log)';
}

const ARROWS: Record<string, string> = { LEFT: '←', RIGHT: '→', UP: '↑', DOWN: '↓' };

export default function App() {
  const [light, setLight] = useState<Light>('none');
  const [ready, setReady] = useState<string | null>('setting up');
  const [active, setActive] = useState(false);
  const [progress, setProgress] = useState<HeadTurnProgress | null>(null);
  const [outcomes, setOutcomes] = useState<HeadTurnOutcome[]>([]);

  useEffect(() => {
    setReady('setting up');
    setUp(light).then(setReady);
  }, [light]);

  const prompt = !active
    ? ''
    : progress?.inLightPhase
      ? 'Look straight at the phone'
      : progress?.waitingForStraight
        ? 'Look straight'
        : progress?.direction
          ? `Turn ${ARROWS[progress.direction]}`
          : '';

  return (
    <SafeAreaView style={styles.root}>
      {/* the light sequence lights the face with the whole screen */}
      <View style={active && progress?.inLightPhase ? styles.fullScreen : styles.camera}>
        <HeadTurnLivenessView
          style={StyleSheet.absoluteFill}
          camera={light === 'torch' ? 'back' : 'front'}
          active={active}
          onProgress={setProgress}
          onResult={(o) => {
            setActive(false);
            setOutcomes((list) => [o, ...list]);
          }}
        />
        <Text style={styles.prompt}>{prompt}</Text>
      </View>
      <View style={styles.row}>
        <Button title={active ? 'Stop' : 'Start'} disabled={ready !== null} onPress={() => setActive(!active)} />
        <Button title={`Light: ${light}`} disabled={active} onPress={() =>
          setLight(light === 'none' ? 'screenColour' : light === 'screenColour' ? 'torch' : 'none')} />
      </View>
      <ScrollView style={styles.log}>
        {ready !== null && <Text>{ready}</Text>}
        {outcomes.map((o, i) => (
          <Text key={i} style={styles.line}>
            {o.result}
            {o.message ? ` (${o.message})` : ''}
            {o.scores ? `  parallax ${o.scores.parallax.map((s) => (s === null ? 'none' : s.toFixed(3))).join(', ')}` : ''}
            {o.scores?.light != null ? `  light ${o.scores.light.toFixed(2)}` : ''}
            {o.timing ? `  ${o.timing.frames} frames, ${o.timing.meanFrameMillis.toFixed(0)} ms mean, ${o.timing.maxFrameMillis.toFixed(0)} ms max` : ''}
            {o.integrity?.signals.length ? `  signals ${o.integrity.signals.join(', ')}` : ''}
          </Text>
        ))}
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1 },
  camera: { flex: 3, backgroundColor: 'black', justifyContent: 'flex-end' },
  fullScreen: { ...StyleSheet.absoluteFillObject, zIndex: 1, backgroundColor: 'black', justifyContent: 'flex-end' },
  prompt: { color: 'white', fontSize: 28, textAlign: 'center', padding: 12, backgroundColor: 'rgba(0,0,0,0.4)' },
  row: { flexDirection: 'row', justifyContent: 'space-around', padding: 8 },
  log: { flex: 2, padding: 8 },
  line: { marginBottom: 6, fontFamily: Platform.OS === 'ios' ? 'Menlo' : 'monospace' },
});
