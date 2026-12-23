import { Capacitor, registerPlugin } from '@capacitor/core';

interface VeloPlayerPlugin {
  setPlaybackState(options: {
    playing: boolean;
    watchVisible: boolean;
    audioMode: boolean;
  }): Promise<void>;
  enterPip(): Promise<{ entered: boolean }>;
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
