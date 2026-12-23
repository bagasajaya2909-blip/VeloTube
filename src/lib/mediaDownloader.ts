import { Capacitor, CapacitorHttp, registerPlugin } from '@capacitor/core';
import type { VideoQualityOption } from '../types';

interface NativeDownloadRecord {
  id: string;
  filename: string;
  mimeType: string;
  sizeBytes: number;
  dateModifiedMs: number;
  kind: 'video' | 'audio';
  savedPath: string;
  contentUri?: string;
  streamUrl?: string;
}

interface VeloDownloaderPlugin {
  downloadUrl(options: {
    url: string;
    filename: string;
    mimeType: string;
    title?: string;
  }): Promise<{ downloadId: number; filename: string; savedPath: string }>;
  saveBase64ToDownloads(options: {
    base64: string;
    filename: string;
    mimeType: string;
  }): Promise<{ filename: string; savedPath: string; bytes: number }>;
  listDownloads(): Promise<{ items: NativeDownloadRecord[] }>;
  deleteDownload(options: { id?: string; filename?: string }): Promise<{ deleted: boolean }>;
  openExternal(options: { contentUri: string; mimeType: string }): Promise<void>;
}

const VeloDownloader = registerPlugin<VeloDownloaderPlugin>('VeloDownloader');

export interface DownloadMediaOption {
  id: string;
  kind: 'video' | 'audio';
  label: string;
  sublabel: string;
  mimeType: string;
  ext: 'mp4' | 'm4a' | 'webm';
  url: string;
  height?: number;
  bitrateKbps?: number;
}

export interface ResolvedDownloadStreams {
  videos: DownloadMediaOption[];
  audios: DownloadMediaOption[];
  source: 'playback' | 'piped' | 'invidious' | 'none';
}

const PIPED_MIRRORS = [
  'https://pipedapi.kavin.rocks',
  'https://pipedapi.adminforge.de',
  'https://api.piped.private.coffee',
];

const INVIDIOUS_MIRRORS = [
  'https://inv.nadeko.net',
  'https://yewtu.be',
  'https://invidious.nerdvpn.de',
];

export function sanitizeDownloadFilename(title: string, ext: string): string {
  const cleanBase = (title || 'VeloTube_Media')
    .replace(/[\\/:*?"<>|\r\n\t]+/g, ' ')
    .replace(/[^\p{L}\p{N}\s._()-]+/gu, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 72)
    .trim();
  const base = cleanBase || 'VeloTube_Media';
  const cleanExt = ext.replace(/[^a-z0-9]/gi, '').toLowerCase() || 'mp4';
  return `${base}.${cleanExt}`;
}

export function floatToInt16Pcm(input: Float32Array): Int16Array {
  const out = new Int16Array(input.length);
  for (let i = 0; i < input.length; i++) {
    const s = Math.max(-1, Math.min(1, input[i]));
    out[i] = s < 0 ? Math.round(s * 0x8000) : Math.round(s * 0x7fff);
  }
  return out;
}

export function bytesToBase64(bytes: Uint8Array): string {
  const CHUNK_SIZE = 0x8000;
  const parts: string[] = [];
  for (let i = 0; i < bytes.length; i += CHUNK_SIZE) {
    const slice = bytes.subarray(i, Math.min(i + CHUNK_SIZE, bytes.length));
    parts.push(String.fromCharCode.apply(null, Array.from(slice)));
  }
  return btoa(parts.join(''));
}

export function base64ToArrayBuffer(b64: string): ArrayBuffer {
  const clean = b64.includes(',') ? b64.split(',').pop() || '' : b64;
  const binary = atob(clean);
  const len = binary.length;
  const bytes = new Uint8Array(len);
  for (let i = 0; i < len; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes.buffer;
}

export function mergeUint8Chunks(chunks: Uint8Array[]): Uint8Array {
  let total = 0;
  for (const c of chunks) total += c.length;
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    merged.set(c, offset);
    offset += c.length;
  }
  return merged;
}

async function fetchJsonCrossPlatform<T>(url: string, timeoutMs = 4500): Promise<T | null> {
  try {
    if (Capacitor.isNativePlatform()) {
      const res = await CapacitorHttp.get({
        url,
        connectTimeout: timeoutMs,
        readTimeout: timeoutMs,
        headers: { Accept: 'application/json' },
      });
      if (res.status < 200 || res.status >= 300) return null;
      if (typeof res.data === 'string') {
        return JSON.parse(res.data) as T;
      }
      return (res.data as T) || null;
    }
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const res = await fetch(url, { signal: controller.signal, headers: { Accept: 'application/json' } });
      if (!res.ok) return null;
      return (await res.json()) as T;
    } finally {
      clearTimeout(timer);
    }
  } catch {
    return null;
  }
}

export function parseInvidiousStreams(data: Record<string, unknown>): {
  videos: DownloadMediaOption[];
  audios: DownloadMediaOption[];
} {
  const videos: DownloadMediaOption[] = [];
  const audios: DownloadMediaOption[] = [];

  const formatStreams = Array.isArray(data.formatStreams)
    ? (data.formatStreams as Array<Record<string, unknown>>)
    : [];
  const adaptiveFormats = Array.isArray(data.adaptiveFormats)
    ? (data.adaptiveFormats as Array<Record<string, unknown>>)
    : [];

  const seenHeights = new Set<number>();
  for (const s of formatStreams) {
    const url = String(s.url || '');
    const type = String(s.type || '');
    const qualityLabel = String(s.qualityLabel || s.quality || '');
    if (!url.startsWith('https://') || !type.includes('mp4')) continue;
    const heightMatch = qualityLabel.match(/(\d{3,4})p/i);
    const height = heightMatch ? parseInt(heightMatch[1], 10) : 360;
    if (seenHeights.has(height)) continue;
    seenHeights.add(height);
    videos.push({
      id: `inv-v-${height}`,
      kind: 'video',
      label: qualityLabel || `${height}p`,
      sublabel: 'MP4 · Video + Audio',
      mimeType: 'video/mp4',
      ext: 'mp4',
      url,
      height,
    });
  }
  videos.sort((a, b) => (b.height || 0) - (a.height || 0));

  const rawAudios = adaptiveFormats
    .filter((f) => {
      const url = String(f.url || '');
      const type = String(f.type || '');
      return url.startsWith('https://') && type.startsWith('audio/');
    })
    .map((f) => {
      const type = String(f.type || 'audio/mp4');
      const isMp4 = type.includes('mp4');
      const bitrate = Math.round(Number(f.bitrate || 0) / 1000);
      return {
        url: String(f.url || ''),
        isMp4,
        bitrate,
      };
    })
    .sort((a, b) => {
      if (a.isMp4 !== b.isMp4) return a.isMp4 ? -1 : 1;
      return b.bitrate - a.bitrate;
    });

  const seenAudioKeys = new Set<string>();
  for (const a of rawAudios) {
    const ext = a.isMp4 ? 'm4a' : 'webm';
    const key = `${ext}-${a.bitrate}`;
    if (seenAudioKeys.has(key)) continue;
    seenAudioKeys.add(key);
    audios.push({
      id: `inv-a-${audios.length}`,
      kind: 'audio',
      label: a.isMp4 ? 'Audio M4A (AAC)' : 'Audio WebM (Opus)',
      sublabel: a.bitrate > 0 ? `${a.bitrate} kbps · Instan` : 'Kualitas Terbaik · Instan',
      mimeType: a.isMp4 ? 'audio/mp4' : 'audio/webm',
      ext,
      url: a.url,
      bitrateKbps: a.bitrate || 128,
    });
    if (audios.length >= 2) break;
  }

  return { videos, audios };
}

export async function resolveDownloadStreams(
  videoId: string,
  existing?: {
    streamUrl?: string | null;
    audioUrl?: string | null;
    qualities?: VideoQualityOption[];
  }
): Promise<ResolvedDownloadStreams> {
  const existingVideos: DownloadMediaOption[] = (existing?.qualities || [])
    .filter((q) => q.url.startsWith('https://'))
    .map((q) => ({
      id: `pb-v-${q.height}`,
      kind: 'video',
      label: q.label || `${q.height}p`,
      sublabel: 'MP4 · Video + Audio',
      mimeType: 'video/mp4',
      ext: 'mp4',
      url: q.url,
      height: q.height,
    }));

  const existingAudios: DownloadMediaOption[] = [];
  if (existing?.audioUrl && existing.audioUrl.startsWith('https://')) {
    existingAudios.push({
      id: 'pb-a-0',
      kind: 'audio',
      label: 'Audio M4A (AAC)',
      sublabel: 'Kualitas Terbaik · Unduh Instan',
      mimeType: 'audio/mp4',
      ext: 'm4a',
      url: existing.audioUrl,
      bitrateKbps: 128,
    });
  }

  if (existingVideos.length > 0 && existingAudios.length > 0) {
    return { videos: existingVideos, audios: existingAudios, source: 'playback' };
  }

  // Fallback 1: Piped mirrors
  for (const base of PIPED_MIRRORS) {
    const piped = await fetchJsonCrossPlatform<Record<string, unknown>>(`${base}/streams/${videoId}`, 3500);
    if (!piped) continue;
    const vStreams = Array.isArray(piped.videoStreams)
      ? (piped.videoStreams as Array<Record<string, unknown>>)
      : [];
    const aStreams = Array.isArray(piped.audioStreams)
      ? (piped.audioStreams as Array<Record<string, unknown>>)
      : [];

    const videos: DownloadMediaOption[] = [];
    const seenH = new Set<number>();
    for (const s of vStreams
      .filter((x) => x.videoOnly === false && typeof x.url === 'string' && String(x.mimeType || '').includes('mp4'))
      .sort((a, b) => (Number(b.height) || 0) - (Number(a.height) || 0))) {
      const h = Number(s.height) || 0;
      const url = String(s.url || '');
      if (!url.startsWith('https://') || h <= 0 || seenH.has(h)) continue;
      seenH.add(h);
      videos.push({
        id: `piped-v-${h}`,
        kind: 'video',
        label: String(s.quality || `${h}p`),
        sublabel: 'MP4 · Video + Audio',
        mimeType: 'video/mp4',
        ext: 'mp4',
        url,
        height: h,
      });
    }

    const audios: DownloadMediaOption[] = [];
    const sortedAudios = aStreams
      .filter((x) => typeof x.url === 'string' && String(x.url).startsWith('https://'))
      .sort((a, b) => {
        const aMp4 = String(a.mimeType || '').includes('mp4') ? 1 : 0;
        const bMp4 = String(b.mimeType || '').includes('mp4') ? 1 : 0;
        if (aMp4 !== bMp4) return bMp4 - aMp4;
        return (Number(b.bitrate) || 0) - (Number(a.bitrate) || 0);
      });

    for (const a of sortedAudios.slice(0, 2)) {
      const isMp4 = String(a.mimeType || '').includes('mp4');
      const kbps = Math.round((Number(a.bitrate) || 128000) / 1000);
      audios.push({
        id: `piped-a-${audios.length}`,
        kind: 'audio',
        label: isMp4 ? 'Audio M4A (AAC)' : 'Audio WebM (Opus)',
        sublabel: `${kbps} kbps · Unduh Instan`,
        mimeType: isMp4 ? 'audio/mp4' : 'audio/webm',
        ext: isMp4 ? 'm4a' : 'webm',
        url: String(a.url),
        bitrateKbps: kbps,
      });
    }

    const finalVideos = videos.length > 0 ? videos : existingVideos;
    const finalAudios = audios.length > 0 ? audios : existingAudios;
    if (finalVideos.length > 0 || finalAudios.length > 0) {
      return { videos: finalVideos, audios: finalAudios, source: 'piped' };
    }
  }

  // Fallback 2: Invidious mirrors
  for (const base of INVIDIOUS_MIRRORS) {
    const inv = await fetchJsonCrossPlatform<Record<string, unknown>>(`${base}/api/v1/videos/${videoId}`, 4000);
    if (!inv) continue;
    const parsed = parseInvidiousStreams(inv);
    const finalVideos = parsed.videos.length > 0 ? parsed.videos : existingVideos;
    const finalAudios = parsed.audios.length > 0 ? parsed.audios : existingAudios;
    if (finalVideos.length > 0 || finalAudios.length > 0) {
      return { videos: finalVideos, audios: finalAudios, source: 'invidious' };
    }
  }

  return {
    videos: existingVideos,
    audios: existingAudios,
    source: existingVideos.length > 0 || existingAudios.length > 0 ? 'playback' : 'none',
  };
}

export async function downloadDirectMedia(params: {
  url: string;
  title: string;
  ext: string;
  mimeType: string;
}): Promise<{ filename: string; savedPath: string }> {
  const filename = sanitizeDownloadFilename(params.title, params.ext);

  if (Capacitor.isNativePlatform()) {
    const res = await VeloDownloader.downloadUrl({
      url: params.url,
      filename,
      mimeType: params.mimeType,
      title: params.title,
    });
    return { filename: res.filename, savedPath: res.savedPath };
  }

  // Web fallback: trigger browser download
  const a = document.createElement('a');
  a.href = params.url;
  a.download = filename;
  a.target = '_blank';
  a.rel = 'noopener noreferrer';
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  return { filename, savedPath: filename };
}

async function fetchAudioBinary(url: string): Promise<ArrayBuffer> {
  if (Capacitor.isNativePlatform()) {
    const res = await CapacitorHttp.get({
      url,
      responseType: 'arraybuffer',
      connectTimeout: 15000,
      readTimeout: 60000,
      headers: {
        'User-Agent':
          'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
      },
    });
    if (res.status < 200 || res.status >= 300 || !res.data) {
      throw new Error(`Gagal mengunduh stream audio (HTTP ${res.status})`);
    }
    if (typeof res.data === 'string') {
      return base64ToArrayBuffer(res.data);
    }
    if (res.data instanceof ArrayBuffer) {
      return res.data;
    }
    throw new Error('Format binary audio tidak dikenali');
  }

  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`Gagal mengunduh stream audio (HTTP ${response.status})`);
  }
  return await response.arrayBuffer();
}

export async function convertAndDownloadMp3(params: {
  audioUrl: string;
  title: string;
  bitrateKbps: 128 | 192;
  onProgress?: (percent: number, stage: string) => void;
}): Promise<{ filename: string; savedPath: string }> {
  const { audioUrl, title, bitrateKbps, onProgress } = params;
  onProgress?.(10, 'Mengunduh sumber audio...');

  const audioBufferRaw = await fetchAudioBinary(audioUrl);
  onProgress?.(35, 'Mendekode audio...');

  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtx) {
    throw new Error('AudioContext tidak didukung di perangkat ini');
  }

  const audioCtx = new AudioCtx();
  let decoded: AudioBuffer;
  try {
    decoded = await audioCtx.decodeAudioData(audioBufferRaw.slice(0));
  } finally {
    await audioCtx.close().catch(() => undefined);
  }

  onProgress?.(48, `Mengonversi ke MP3 ${bitrateKbps} kbps...`);

  const { Mp3Encoder } = await import('@breezystack/lamejs');
  const numChannels = Math.min(2, Math.max(1, decoded.numberOfChannels));
  const sampleRate = decoded.sampleRate;
  const encoder = new Mp3Encoder(numChannels, sampleRate, bitrateKbps);

  const leftPcm = floatToInt16Pcm(decoded.getChannelData(0));
  const rightPcm = numChannels > 1 ? floatToInt16Pcm(decoded.getChannelData(1)) : undefined;

  const mp3Chunks: Uint8Array[] = [];
  const blockSize = 1152 * 16; // 18,432 samples per UI tick
  const totalSamples = leftPcm.length;

  for (let i = 0; i < totalSamples; i += blockSize) {
    const end = Math.min(i + blockSize, totalSamples);
    const leftChunk = leftPcm.subarray(i, end);
    const rightChunk = rightPcm ? rightPcm.subarray(i, end) : undefined;
    const encoded = encoder.encodeBuffer(leftChunk, rightChunk);
    if (encoded.length > 0) {
      mp3Chunks.push(new Uint8Array(encoded));
    }

    const pct = 48 + Math.round((end / totalSamples) * 44);
    onProgress?.(Math.min(92, pct), `Mengonversi MP3 (${Math.round((end / totalSamples) * 100)}%)...`);
    // Yield to browser/WebView so progress bar updates smoothly
    await new Promise((r) => setTimeout(r, 0));
  }

  const flushed = encoder.flush();
  if (flushed.length > 0) {
    mp3Chunks.push(new Uint8Array(flushed));
  }

  const finalMp3 = mergeUint8Chunks(mp3Chunks);
  const filename = sanitizeDownloadFilename(title, 'mp3');
  onProgress?.(95, 'Menyimpan file MP3...');

  if (Capacitor.isNativePlatform()) {
    const base64 = bytesToBase64(finalMp3);
    const saved = await VeloDownloader.saveBase64ToDownloads({
      base64,
      filename,
      mimeType: 'audio/mpeg',
    });
    onProgress?.(100, 'Selesai!');
    return { filename: saved.filename, savedPath: saved.savedPath };
  }

  const blob = new Blob([new Uint8Array(finalMp3)], { type: 'audio/mpeg' });
  const blobUrl = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = blobUrl;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  setTimeout(() => URL.revokeObjectURL(blobUrl), 5000);

  onProgress?.(100, 'Selesai!');
  return { filename, savedPath: filename };
}

export interface OfflineDownloadItem {
  id: string;
  filename: string;
  title: string;
  channelName: string;
  thumbnail: string;
  videoId?: string;
  mimeType: string;
  ext: string;
  kind: 'video' | 'audio';
  sizeBytes: number;
  dateModifiedMs: number;
  savedPath: string;
  contentUri?: string;
  streamUrl?: string;
}

interface StoredDownloadMeta {
  filename: string;
  title: string;
  channelName: string;
  thumbnail: string;
  videoId?: string;
  kind: 'video' | 'audio';
  ext: string;
  savedPath: string;
  downloadedAt: number;
}

const DOWNLOADS_META_KEY = 'velotube_downloads_meta_v1';

export function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

function readStoredDownloadMeta(): StoredDownloadMeta[] {
  try {
    const raw = localStorage.getItem(DOWNLOADS_META_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as StoredDownloadMeta[]) : [];
  } catch {
    return [];
  }
}

function writeStoredDownloadMeta(list: StoredDownloadMeta[]): void {
  try {
    localStorage.setItem(DOWNLOADS_META_KEY, JSON.stringify(list.slice(0, 120)));
  } catch {
    // ignore storage quota errors
  }
}

export function recordDownloadMeta(entry: Omit<StoredDownloadMeta, 'downloadedAt'>): void {
  const prev = readStoredDownloadMeta().filter(
    (x) => x.filename.toLowerCase() !== entry.filename.toLowerCase()
  );
  writeStoredDownloadMeta([{ ...entry, downloadedAt: Date.now() }, ...prev]);
}

function extractExtension(filename: string): string {
  const dot = filename.lastIndexOf('.');
  if (dot > 0 && dot < filename.length - 1) {
    return filename.slice(dot + 1).toLowerCase();
  }
  return 'mp4';
}

function stripExtension(filename: string): string {
  const dot = filename.lastIndexOf('.');
  return dot > 0 ? filename.slice(0, dot) : filename;
}

export async function listOfflineDownloads(): Promise<OfflineDownloadItem[]> {
  const metaList = readStoredDownloadMeta();
  const metaByFilename = new Map<string, StoredDownloadMeta>();
  for (const m of metaList) {
    metaByFilename.set(m.filename.toLowerCase(), m);
  }

  if (Capacitor.isNativePlatform()) {
    const res = await VeloDownloader.listDownloads();
    const items = Array.isArray(res?.items) ? res.items : [];
    return items.map((rec) => {
      const meta = metaByFilename.get(rec.filename.toLowerCase());
      return {
        id: rec.id,
        filename: rec.filename,
        title: meta?.title || stripExtension(rec.filename),
        channelName: meta?.channelName || '',
        thumbnail: meta?.thumbnail || '',
        videoId: meta?.videoId,
        mimeType: rec.mimeType,
        ext: extractExtension(rec.filename),
        kind: rec.kind,
        sizeBytes: rec.sizeBytes,
        dateModifiedMs: rec.dateModifiedMs,
        savedPath: rec.savedPath,
        contentUri: rec.contentUri,
        streamUrl: rec.streamUrl,
      };
    });
  }

  // Web/PWA fallback: display recorded download history
  return metaList.map((m) => ({
    id: `web-${m.filename}`,
    filename: m.filename,
    title: m.title,
    channelName: m.channelName,
    thumbnail: m.thumbnail,
    videoId: m.videoId,
    mimeType: m.kind === 'audio' ? 'audio/mpeg' : 'video/mp4',
    ext: m.ext,
    kind: m.kind,
    sizeBytes: 0,
    dateModifiedMs: m.downloadedAt,
    savedPath: m.savedPath,
  }));
}

export async function deleteOfflineDownload(item: OfflineDownloadItem): Promise<void> {
  if (Capacitor.isNativePlatform()) {
    await VeloDownloader.deleteDownload({ id: item.id, filename: item.filename });
  }
  const next = readStoredDownloadMeta().filter(
    (m) => m.filename.toLowerCase() !== item.filename.toLowerCase()
  );
  writeStoredDownloadMeta(next);
}

export async function openOfflineDownloadExternal(item: OfflineDownloadItem): Promise<void> {
  if (!Capacitor.isNativePlatform() || !item.contentUri) {
    throw new Error('Buka di aplikasi perangkat hanya tersedia di Android');
  }
  await VeloDownloader.openExternal({
    contentUri: item.contentUri,
    mimeType: item.mimeType || '*/*',
  });
}
