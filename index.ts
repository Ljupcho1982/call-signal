import { requireNativeModule, EventSubscription } from 'expo-modules-core';
import { PermissionsAndroid, Platform } from 'react-native';

export type Signal = { text: string; groups: string[]; rings: number };

export type SignalConfig = {
  /** ring shorter than this = '.', longer = '-' (default 8000) */
  dotDashThresholdMs?: number;
  /** ignore rings shorter than this (default 1000) */
  minRingMs?: number;
  /** pause < this = same group (default 20000) */
  symbolGapMaxMs?: number;
  /** pause < this = next group, longer = message finished (default 45000) */
  groupGapMaxMs?: number;
};

const Native = requireNativeModule('CallSignal');

export async function requestPermissions(): Promise<boolean> {
  if (Platform.OS !== 'android') return false;
  const P = PermissionsAndroid.PERMISSIONS;
  const res = await PermissionsAndroid.requestMultiple([
    P.READ_PHONE_STATE,
    P.READ_CALL_LOG,
    P.POST_NOTIFICATIONS,
  ]);
  return res[P.READ_PHONE_STATE] === 'granted' && res[P.READ_CALL_LOG] === 'granted';
}

/**
 * @param sender  only calls from this number count (null = any number)
 * @param codebook pattern -> message. Group patterns ("..-") or whole
 *                 multi-group patterns joined with "|" ("..|-"). Unknown
 *                 groups fall back to Morse letters.
 */
export function configure(
  sender: string | null,
  codebook: Record<string, string>,
  config?: SignalConfig,
): void {
  Native.configure(sender, codebook, config ?? null);
}

export const pendingRings = (): { durationMs: number; valid: boolean; startMs: number }[] =>
  Native.pendingRings();
export const history = (): Signal[] => Native.history();
export const clearHistory = (): void => Native.clearHistory();
export const flushNow = (): string[] => Native.flushNow();

export function addSignalListener(cb: (s: Signal) => void): EventSubscription {
  return Native.addListener('onSignal', cb);
}
