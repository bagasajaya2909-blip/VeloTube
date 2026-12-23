import { Capacitor, CapacitorHttp } from '@capacitor/core';
import { downloadDirectMedia } from './mediaDownloader';

export const APP_VERSION = '1.2.0';
export const GITHUB_REPO = 'bagasajaya2909-blip/VeloTube';
const LAST_CHECK_KEY = 'velotube_last_update_check_v1';
const AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000; // 6 hours

export interface AppReleaseInfo {
  tagName: string;
  version: string;
  title: string;
  notes: string;
  htmlUrl: string;
  publishedAt: string;
  apkUrl: string | null;
  apkName: string | null;
  apkSizeBytes: number;
  hasUpdate: boolean;
}

/**
 * Compares two semver strings (ignoring leading "v" and prerelease suffixes).
 * Returns > 0 if a > b, < 0 if a < b, 0 if equal.
 */
export function compareSemver(a: string, b: string): number {
  const parse = (raw: string): [number, number, number] => {
    const clean = raw.trim().replace(/^v/i, '').split('-')[0];
    const parts = clean.split('.').map((n) => parseInt(n, 10) || 0);
    return [parts[0] || 0, parts[1] || 0, parts[2] || 0];
  };
  const pa = parse(a);
  const pb = parse(b);
  for (let i = 0; i < 3; i++) {
    if (pa[i] !== pb[i]) return pa[i] - pb[i];
  }
  return 0;
}

export function shouldAutoCheckUpdate(): boolean {
  try {
    const raw = localStorage.getItem(LAST_CHECK_KEY);
    if (!raw) return true;
    const last = Number(raw);
    if (!Number.isFinite(last)) return true;
    return Date.now() - last >= AUTO_CHECK_INTERVAL_MS;
  } catch {
    return true;
  }
}

export function markAutoCheckDone(): void {
  try {
    localStorage.setItem(LAST_CHECK_KEY, String(Date.now()));
  } catch {
    // ignore storage errors
  }
}

interface GitHubReleaseApiPayload {
  tag_name?: string;
  name?: string;
  body?: string;
  html_url?: string;
  published_at?: string;
  assets?: Array<{
    name?: string;
    browser_download_url?: string;
    size?: number;
  }>;
}

export async function checkForAppUpdate(
  currentVersion: string = APP_VERSION,
  fetchImpl?: typeof fetch
): Promise<AppReleaseInfo> {
  const apiUrl = `https://api.github.com/repos/${GITHUB_REPO}/releases/latest`;
  let payload: GitHubReleaseApiPayload | null = null;

  if (!fetchImpl && Capacitor.isNativePlatform()) {
    const res = await CapacitorHttp.get({
      url: apiUrl,
      connectTimeout: 8000,
      readTimeout: 8000,
      headers: {
        Accept: 'application/vnd.github+json',
        'User-Agent': `VeloTube/${currentVersion}`,
      },
    });
    if (res.status < 200 || res.status >= 300) {
      throw new Error(`Gagal memeriksa update (HTTP ${res.status})`);
    }
    payload = (typeof res.data === 'string' ? JSON.parse(res.data) : res.data) as GitHubReleaseApiPayload;
  } else {
    const fn = fetchImpl || fetch;
    const res = await fn(apiUrl, {
      headers: {
        Accept: 'application/vnd.github+json',
      },
    });
    if (!res.ok) {
      throw new Error(`Gagal memeriksa update (HTTP ${res.status})`);
    }
    payload = (await res.json()) as GitHubReleaseApiPayload;
  }

  const tagName = (payload?.tag_name || '').trim();
  if (!tagName) {
    throw new Error('Data rilis terbaru tidak ditemukan');
  }
  const version = tagName.replace(/^v/i, '');
  const apkAsset = (payload?.assets || []).find((a) =>
    (a.name || '').toLowerCase().endsWith('.apk')
  );

  return {
    tagName,
    version,
    title: (payload?.name || `VeloTube ${tagName}`).trim(),
    notes: (payload?.body || '').trim(),
    htmlUrl: payload?.html_url || `https://github.com/${GITHUB_REPO}/releases/tag/${tagName}`,
    publishedAt: payload?.published_at || '',
    apkUrl: apkAsset?.browser_download_url || null,
    apkName: apkAsset?.name || `VeloTube-${tagName}.apk`,
    apkSizeBytes: Number(apkAsset?.size || 0),
    hasUpdate: compareSemver(version, currentVersion) > 0,
  };
}

export async function downloadApkUpdate(release: AppReleaseInfo): Promise<{ savedPath: string }> {
  if (!release.apkUrl) {
    window.open(release.htmlUrl, '_blank', 'noopener,noreferrer');
    return { savedPath: release.htmlUrl };
  }
  return downloadDirectMedia({
    url: release.apkUrl,
    title: `VeloTube-${release.tagName}`,
    ext: 'apk',
    mimeType: 'application/vnd.android.package-archive',
  });
}
