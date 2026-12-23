import { Capacitor, registerPlugin } from '@capacitor/core';

interface VeloPlayerPlugin {
  setPlaybackState(options: {
    playing: boolean;
    watchVisible: boolean;
    audioMode: boolean;
  }): Promise<void>;
  enterPip(): Promise<{ entered: boolean }>;
  setBrightness(options: { value: number }): Promise<{ value: number }>;
  getBrightness(): Promise<{ value: number }>;
  setVolume(options: { value: number }): Promise<{ value: number }>;
  getVolume(): Promise<{ value: number }>;
}

const VeloPlayer = registerPlugin<VeloPlayerPlugin>('VeloPlayer');

export async function syncNativePlaybackState(options: {
  playing: boolean;
  watchVisible: boolean;
  audioMode: boolean;
}): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
  try {
    await VeloPlayer.setPlaybackState(options);
  } catch {
    // ignore if bridge not ready
  }
}

export async function enterNativePip(videoEl?: HTMLVideoElement | null): Promise<boolean> {
  if (Capacitor.isNativePlatform()) {
    try {
      const res = await VeloPlayer.enterPip();
      return Boolean(res?.entered);
    } catch {
      return false;
    }
  }
  if (videoEl && 'requestPictureInPicture' in videoEl && document.pictureInPictureEnabled) {
    try {
      await videoEl.requestPictureInPicture();
      return true;
    } catch {
      return false;
    }
  }
  return false;
}

/**
 * Sets Android window screen brightness (0.05..1.0, or -1 to restore system default).
 * Safe no-op on web browsers.
 */
export async function setNativeBrightness(percent: number): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
  try {
    const value = percent < 0 ? -1 : Math.max(0.05, Math.min(1, percent / 100));
    await VeloPlayer.setBrightness({ value });
  } catch {
    // ignore
  }
}

export async function getNativeBrightness(): Promise<number | null> {
  if (!Capacitor.isNativePlatform()) return null;
  try {
    const res = await VeloPlayer.getBrightness();
    return typeof res?.value === 'number' ? Math.round(res.value * 100) : null;
  } catch {
    return null;
  }
}

/**
 * Sets Android STREAM_MUSIC volume (0..100). Safe no-op on web browsers.
 */
export async function setNativeVolume(percent: number): Promise<void> {
  if (!Capacitor.isNativePlatform()) return;
  try {
    await VeloPlayer.setVolume({ value: Math.max(0, Math.min(100, Math.round(percent))) });
  } catch {
    // ignore
  }
}

export async function getNativeVolume(): Promise<number | null> {
  if (!Capacitor.isNativePlatform()) return null;
  try {
    const res = await VeloPlayer.getVolume();
    return typeof res?.value === 'number' ? Math.round(res.value) : null;
  } catch {
    return null;
  }
}
