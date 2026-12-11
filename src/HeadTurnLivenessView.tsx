import React from 'react';
import { requireNativeComponent, type NativeSyntheticEvent, type ViewProps } from 'react-native';

/** The direction to ask the user to turn the head to. */
export type HeadTurnDirection = 'LEFT' | 'RIGHT' | 'UP' | 'DOWN';

/**
 * How a check ended. PASSED: every turn was done and moved like a head (and the face followed the light, when
 * configured). TIMEOUT: a step was not done in time. WRONG_TURN: the head turned the wrong way. NOT_A_HEAD: a
 * turn moved like a flat surface (photo, print, screen) or the face was lost on it. NO_FACE: no face before a
 * turn or before the light sequence. LIGHT_NOT_FOLLOWED: the face did not follow the light sequence.
 * UNTRUSTED_CAPTURE: the device or the frames showed signs of an injected stream and the configuration rejects them.
 * ERROR: the check could not run (see message).
 */
export type HeadTurnResult =
  | 'PASSED'
  | 'TIMEOUT'
  | 'WRONG_TURN'
  | 'NOT_A_HEAD'
  | 'NO_FACE'
  | 'LIGHT_NOT_FOLLOWED'
  | 'UNTRUSTED_CAPTURE'
  | 'ERROR';

export interface HeadTurnProgress {
  /** The direction to show now; null once the check has ended. */
  direction: HeadTurnDirection | null;
  /** The user should look straight before the next turn. */
  waitingForStraight: boolean;
  /** The light sequence runs or waits for a straight face: ask the user to look straight at the phone. */
  inLightPhase: boolean;
}

/** How the check ended, and the time it took per camera frame on this phone (conversion and check). */
export interface HeadTurnOutcome {
  result: HeadTurnResult;
  message?: string;
  timing?: { frames: number; meanFrameMillis: number; maxFrameMillis: number };
  /** The scores behind the decision (null: missing), for setting thresholds on your own captures. */
  scores?: { parallax: (number | null)[]; light: number | null };
  /**
   * Signs of an injected stream (emulator, root, hook, debugger, timestamps_not_increasing, frame_gap,
   * repeated_frames, low_frame_rate), and a summary of the check with its SHA-256: request Play Integrity or App
   * Attest with that hash as the nonce and let your server verify both.
   */
  integrity?: { signals: string[]; summary: string; summarySha256: string };
}

export interface HeadTurnLivenessViewProps extends ViewProps {
  /**
   * 'front' (default) or 'back'. With a light sequence, use the front camera for light 'screenColour' and the back
   * camera for 'torch'.
   */
  camera?: 'front' | 'back';
  /** A new check starts each time this becomes true; false stops the camera. */
  active: boolean;
  /** A fresh value from your server (at most 256 characters, no ';'), carried into integrity.summary. */
  serverChallenge?: string;
  onProgress?: (progress: HeadTurnProgress) => void;
  onResult?: (outcome: HeadTurnOutcome) => void;
}

interface NativeProps extends ViewProps {
  camera?: 'front' | 'back';
  active: boolean;
  serverChallenge?: string;
  onProgress?: (e: NativeSyntheticEvent<HeadTurnProgress>) => void;
  onResult?: (e: NativeSyntheticEvent<HeadTurnOutcome>) => void;
}

const NativeHeadTurnLivenessView = requireNativeComponent<NativeProps>('HeadTurnLivenessView');

/**
 * The head-turn liveness check (configure withFace.liveness.headTurn first): a camera preview that asks for a
 * random sequence of head turns and measures on each left or right turn whether a head or a flat surface turned.
 * The view runs the check on every camera frame in native code; show the user `onProgress`'s direction. With a
 * light sequence the view fills itself with colours (front camera) or switches the torch (back camera) before
 * the turns. The app must hold the camera permission.
 */
export function HeadTurnLivenessView({ onProgress, onResult, ...props }: HeadTurnLivenessViewProps) {
  return (
    <NativeHeadTurnLivenessView
      {...props}
      onProgress={onProgress ? (e) => onProgress(e.nativeEvent) : undefined}
      onResult={onResult ? (e) => onResult(e.nativeEvent) : undefined}
    />
  );
}
