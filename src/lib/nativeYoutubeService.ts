import { CapacitorHttp } from '@capacitor/core';
import type {
  DislikeStats,
  HomeCategory,
  SponsorCategory,
  SponsorSegment,
  SubtitleTrack,
  VideoChapter,
  VideoItem,
  VideoQualityOption,
  YouTubeComment,
} from '../types';
import type { ResolveResult, VideoDetailResponse } from './youtubeApi';

const VIDEO_ID_RE = /^[a-zA-Z0-9_-]{11}$/;
const CHANNEL_ID_RE = /^UC[a-zA-Z0-9_-]{22}$/;
const PLAYLIST_ID_RE = /^[a-zA-Z0-9_-]{10,64}$/;

const ALLOWED_YT_HOSTS = new Set([
  'youtube.com',
  'www.youtube.com',
  'm.youtube.com',
  'music.youtube.com',
  'youtu.be',
  'www.youtu.be',
]);

const PIPED_INSTANCES = [
  'https://pipedapi.kavin.rocks',
  'https://api.piped.private.coffee',
  'https://pipedapi.adminforge.de',
];

const ALLOWED_SPONSOR_CATEGORIES = new Set<SponsorCategory>([
  'sponsor',
  'selfpromo',
  'interaction',
  'intro',
  'outro',
  'preview',
  'filler',
  'music_offtopic',
]);

interface CacheEntry<T> {
  value: T;
  expiresAt: number;
}

const MAX_CACHE = 200;
const cache = new Map<string, CacheEntry<unknown>>();
const inFlight = new Map<string, Promise<unknown>>();

function getCached<T>(key: string): T | null {
  const entry = cache.get(key);
  if (!entry) return null;
  if (Date.now() > entry.expiresAt) {
    cache.delete(key);
    return null;
  }
  cache.delete(key);
  cache.set(key, entry);
  return entry.value as T;
}

function setCached<T>(key: string, value: T, ttlMs: number): void {
  const now = Date.now();
  if (cache.size >= MAX_CACHE) {
    for (const [k, v] of cache.entries()) {
      if (now > v.expiresAt) cache.delete(k);
    }
    while (cache.size >= MAX_CACHE) {
      const oldest = cache.keys().next().value;
      if (!oldest) break;
      cache.delete(oldest);
    }
  }
  cache.delete(key);
  cache.set(key, { value, expiresAt: now + ttlMs });
}

async function getOrCompute<T>(
  key: string,
  ttlMs: number,
  compute: () => Promise<T>,
  shouldCache: (val: T) => boolean = () => true
): Promise<T> {
  const hit = getCached<T>(key);
  if (hit !== null) return hit;

  const pending = inFlight.get(key) as Promise<T> | undefined;
  if (pending) return pending;

  const task = compute()
    .then((res) => {
      if (shouldCache(res)) setCached(key, res, ttlMs);
      return res;
    })
    .finally(() => {
      inFlight.delete(key);
    });

  inFlight.set(key, task);
  return task;
}

export function decodeEntities(text: string): string {
  return text
    .replace(/&#x([0-9a-fA-F]+);/g, (_m, hex: string) => {
      const code = parseInt(hex, 16);
      return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '';
    })
    .replace(/&#(\d+);/g, (_m, dec: string) => {
      const code = parseInt(dec, 10);
      return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '';
    })
    .replace(/&apos;/g, "'")
    .replace(/&quot;/g, '"')
    .replace(/&nbsp;/g, ' ')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&amp;/g, '&');
}

function formatViews(views: number): string {
  if (!Number.isFinite(views) || views <= 0) return '';
  if (views >= 1_000_000_000) return `${(views / 1_000_000_000).toFixed(1)}M`;
  if (views >= 1_000_000) return `${(views / 1_000_000).toFixed(1)} jt`;
  if (views >= 1_000) return `${(views / 1_000).toFixed(1)} rb`;
  return String(views);
}

function formatDuration(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return '0:00';
  const total = Math.floor(sec);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
  return `${m}:${String(s).padStart(2, '0')}`;
}

function parseDurationText(label: string): number {
  const parts = label.split(':').map((p) => parseInt(p, 10));
  if (parts.some((n) => !Number.isFinite(n))) return 0;
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  if (parts.length === 2) return parts[0] * 60 + parts[1];
  return 0;
}

function extractChannelIdFromUrl(url: string | undefined): string {
  if (!url) return '';
  const match = url.match(/\/channel\/(UC[a-zA-Z0-9_-]{22})/);
  return match ? match[1] : '';
}

export function parseChapters(description: string): VideoChapter[] {
  if (!description) return [];
  const chapters: VideoChapter[] = [];
  const lines = description.split(/\r?\n/);
  const lineRe = /(?:^|\s)(\d{1,2}:)?(\d{1,2}):(\d{2})(?:\s*[-–—|]?\s*)(.+)/;
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.length > 140) continue;
    const m = trimmed.match(lineRe);
    if (!m) continue;
    const h = m[1] ? parseInt(m[1].replace(':', ''), 10) : 0;
    const min = parseInt(m[2], 10);
    const sec = parseInt(m[3], 10);
    if (min > 59 || sec > 59) continue;
    const timeSec = h * 3600 + min * 60 + sec;
    const label = m[4].trim().slice(0, 80);
    if (!label) continue;
    chapters.push({ timeSec, label, timestamp: formatDuration(timeSec) });
    if (chapters.length >= 25) break;
  }
  return chapters;
}

interface AtomVideo extends VideoItem {
  publishedAtMs: number;
}

export function parseAtomFeed(xml: string, channelId: string): AtomVideo[] {
  const entries = xml.split('<entry>').slice(1);
  const channelTitleMatch = xml.match(/<title>([^<]+)<\/title>/);
  const fallbackChannelName = channelTitleMatch ? decodeEntities(channelTitleMatch[1]) : 'Channel';
  const videos: AtomVideo[] = [];

  for (const entry of entries) {
    const idMatch = entry.match(/<yt:videoId>([a-zA-Z0-9_-]{11})<\/yt:videoId>/);
    if (!idMatch) continue;
    const videoId = idMatch[1];
    const titleMatch = entry.match(/<title>([^<]+)<\/title>/);
    const authorMatch = entry.match(/<name>([^<]+)<\/name>/);
    const publishedMatch = entry.match(/<published>([^<]+)<\/published>/);
    const viewsMatch = entry.match(/views="(\d+)"/);
    const descMatch = entry.match(/<media:description>([\s\S]*?)<\/media:description>/);
    const title = titleMatch ? decodeEntities(titleMatch[1]) : 'Video';
    const views = viewsMatch ? parseInt(viewsMatch[1], 10) : 0;
    const publishedIso = publishedMatch ? publishedMatch[1] : '';
    let publishedLabel = '';
    let publishedAtMs = 0;

    if (publishedIso) {
      const parsedTs = Date.parse(publishedIso);
      if (Number.isFinite(parsedTs)) {
        publishedAtMs = parsedTs;
        const diffHours = Math.max(1, Math.floor((Date.now() - parsedTs) / 3_600_000));
        if (diffHours < 24) publishedLabel = `${diffHours} jam lalu`;
        else if (diffHours < 24 * 30) publishedLabel = `${Math.floor(diffHours / 24)} hari lalu`;
        else publishedLabel = `${Math.floor(diffHours / (24 * 30))} bulan lalu`;
      }
    }

    videos.push({
      videoId,
      title,
      channelName: authorMatch ? decodeEntities(authorMatch[1]) : fallbackChannelName,
      channelId,
      channelUrl: `https://www.youtube.com/channel/${channelId}`,
      thumbnail: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      durationSec: 0,
      durationLabel: '',
      views,
      viewsLabel: views > 0 ? `${formatViews(views)} ditonton` : '',
      publishedLabel,
      publishedAtMs,
      description: descMatch ? decodeEntities(descMatch[1]).slice(0, 600) : '',
      isShort: /#shorts\b/i.test(title),
    });
  }
  return videos;
}

// Extract videos from YouTube HTML ytInitialData (resilient fallback when Piped instances are unavailable)
export function extractYtInitialDataVideos(html: string): VideoItem[] {
  const match =
    html.match(/var\s+ytInitialData\s*=\s*(\{[\s\S]*?\});\s*<\/script>/) ||
    html.match(/window\["ytInitialData"\]\s*=\s*(\{[\s\S]*?\});/);
  if (!match) return [];

  let root: unknown;
  try {
    root = JSON.parse(match[1]);
  } catch {
    return [];
  }

  const videos: VideoItem[] = [];
  const seen = new Set<string>();

  const readText = (obj: unknown): string => {
    if (!obj || typeof obj !== 'object') return '';
    const r = obj as { simpleText?: string; runs?: Array<{ text?: string }> };
    if (typeof r.simpleText === 'string') return r.simpleText;
    if (Array.isArray(r.runs)) return r.runs.map((x) => x.text || '').join('');
    return '';
  };

  const walk = (node: unknown): void => {
    if (!node || typeof node !== 'object' || videos.length >= 32) return;
    if (Array.isArray(node)) {
      for (const item of node) walk(item);
      return;
    }
    const obj = node as Record<string, unknown>;
    const renderer =
      (obj.videoRenderer as Record<string, unknown> | undefined) ||
      (obj.playlistVideoRenderer as Record<string, unknown> | undefined);

    if (renderer && typeof renderer.videoId === 'string' && VIDEO_ID_RE.test(renderer.videoId)) {
      const videoId = renderer.videoId;
      if (!seen.has(videoId)) {
        seen.add(videoId);
        const title = readText(renderer.title) || 'YouTube Video';
        const channelName =
          readText(renderer.ownerText) ||
          readText(renderer.shortBylineText) ||
          readText(renderer.longBylineText) ||
          'YouTube';
        const durationLabel = readText(renderer.lengthText);
        const durationSec = durationLabel ? parseDurationText(durationLabel) : Number(renderer.lengthSeconds || 0);
        const viewsText = readText(renderer.viewCountText) || readText(renderer.shortViewCountText);
        const viewsDigits = parseInt(viewsText.replace(/[^\d]/g, ''), 10);
        const views = Number.isFinite(viewsDigits) ? viewsDigits : 0;
        const publishedLabel = readText(renderer.publishedTimeText);
        const browseEndpoint = (
          (renderer.ownerText as { runs?: Array<{ navigationEndpoint?: { browseEndpoint?: { browseId?: string; canonicalBaseUrl?: string } } }> })
            ?.runs?.[0]?.navigationEndpoint?.browseEndpoint ||
          (renderer.shortBylineText as { runs?: Array<{ navigationEndpoint?: { browseEndpoint?: { browseId?: string; canonicalBaseUrl?: string } } }> })
            ?.runs?.[0]?.navigationEndpoint?.browseEndpoint
        );
        const channelId =
          browseEndpoint?.browseId && CHANNEL_ID_RE.test(browseEndpoint.browseId) ? browseEndpoint.browseId : '';
        const channelUrl = browseEndpoint?.canonicalBaseUrl
          ? `https://www.youtube.com${browseEndpoint.canonicalBaseUrl}`
          : channelId
          ? `https://www.youtube.com/channel/${channelId}`
          : '';
        const isShort = (durationSec > 0 && durationSec <= 61) || /#shorts\b/i.test(title);

        videos.push({
          videoId,
          title,
          channelName,
          channelId,
          channelUrl,
          thumbnail: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
          durationSec,
          durationLabel: durationLabel || (durationSec > 0 ? formatDuration(durationSec) : ''),
          views,
          viewsLabel: views > 0 ? `${formatViews(views)} ditonton` : viewsText,
          publishedLabel,
          description: '',
          isShort,
        });
      }
      return;
    }

    for (const val of Object.values(obj)) {
      if (val && typeof val === 'object') walk(val);
    }
  };

  walk(root);
  return videos;
}

export async function sha256HexPrefix(input: string, length = 4): Promise<string> {
  const bytes = new TextEncoder().encode(input);
  if (typeof crypto !== 'undefined' && crypto.subtle?.digest) {
    const hashBuf = await crypto.subtle.digest('SHA-256', bytes);
    const hex = Array.from(new Uint8Array(hashBuf))
      .map((b) => b.toString(16).padStart(2, '0'))
      .join('');
    return hex.slice(0, length);
  }
  throw new Error('Web Crypto SHA-256 unavailable');
}

async function nativeGetText(
  url: string,
  timeoutMs = 5000,
  headers: Record<string, string> = {}
): Promise<{ status: number; text: string }> {
  const res = await CapacitorHttp.get({
    url,
    connectTimeout: timeoutMs,
    readTimeout: timeoutMs,
    responseType: 'text',
    headers: {
      'User-Agent': 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36',
      'Accept-Language': 'id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7',
      ...headers,
    },
  });
  const text = typeof res.data === 'string' ? res.data : JSON.stringify(res.data ?? '');
  return { status: res.status, text };
}

async function nativeGetJson<T>(
  url: string,
  timeoutMs = 4500,
  headers: Record<string, string> = {}
): Promise<{ status: number; data: T | null }> {
  const res = await CapacitorHttp.get({
    url,
    connectTimeout: timeoutMs,
    readTimeout: timeoutMs,
    headers: {
      Accept: 'application/json, text/plain, */*',
      'User-Agent': 'VeloTube-Android/1.0',
      ...headers,
    },
  });
  if (res.status < 200 || res.status >= 300) {
    return { status: res.status, data: null };
  }
  if (typeof res.data === 'string') {
    try {
      return { status: res.status, data: JSON.parse(res.data) as T };
    } catch {
      return { status: res.status, data: null };
    }
  }
  return { status: res.status, data: (res.data as T) ?? null };
}

async function fetchFirstPipedJson<T>(
  pathSuffix: string,
  timeoutMs = 3000,
  isValid: (d: T) => boolean = () => true
): Promise<T | null> {
  try {
    return await Promise.any(
      PIPED_INSTANCES.map(async (base) => {
        const { status, data } = await nativeGetJson<T>(`${base}${pathSuffix}`, timeoutMs);
        if (status < 200 || status >= 300 || !data || !isValid(data)) {
          throw new Error(`Piped mirror failed (${status})`);
        }
        return data;
      })
    );
  } catch {
    return null;
  }
}

function mapPipedStreamItem(item: Record<string, unknown>): VideoItem | null {
  const u = String(item.url || '');
  const match = u.match(/[?&]v=([a-zA-Z0-9_-]{11})/);
  if (!match) return null;
  const vid = match[1];
  const dur = typeof item.duration === 'number' ? item.duration : 0;
  const views = typeof item.views === 'number' ? item.views : 0;
  const title = String(item.title || 'YouTube Video');
  const isShort = Boolean(item.isShort) || (dur > 0 && dur <= 61) || /#shorts\b/i.test(title);
  return {
    videoId: vid,
    title,
    channelName: String(item.uploaderName || 'YouTube'),
    channelId: extractChannelIdFromUrl(String(item.uploaderUrl || '')),
    channelUrl: item.uploaderUrl ? `https://www.youtube.com${String(item.uploaderUrl)}` : '',
    thumbnail: `https://i.ytimg.com/vi/${vid}/hqdefault.jpg`,
    durationSec: dur,
    durationLabel: dur > 0 ? formatDuration(dur) : '',
    views,
    viewsLabel: views > 0 ? `${formatViews(views)} ditonton` : '',
    publishedLabel: String(item.uploadedDate || ''),
    description: '',
    isShort,
  };
}

export async function nativeSearchYouTube(query: string, hideShorts: boolean): Promise<VideoItem[]> {
  const q = query.trim().slice(0, 160);
  if (!q) return [];
  const key = `search:${q.toLowerCase()}:${hideShorts}`;

  return getOrCompute<VideoItem[]>(key, 1000 * 60 * 3, async () => {
    let videos: VideoItem[] = [];

    // 1. Try parallel Piped search first
    const piped = await fetchFirstPipedJson<{ items?: Array<Record<string, unknown>> }>(
      `/search?q=${encodeURIComponent(q)}&filter=videos`,
      2600,
      (d) => Boolean(d && Array.isArray(d.items) && d.items.length > 0)
    );
    if (piped?.items) {
      videos = piped.items
        .map(mapPipedStreamItem)
        .filter((v): v is VideoItem => v !== null);
    }

    // 2. Resilient direct YouTube HTML fallback if Piped mirrors are down/rate-limited
    if (videos.length === 0) {
      try {
        const { status, text } = await nativeGetText(
          `https://www.youtube.com/results?search_query=${encodeURIComponent(q)}&hl=id&gl=ID`,
          5500,
          {
            'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
          }
        );
        if (status >= 200 && status < 300) {
          videos = extractYtInitialDataVideos(text);
        }
      } catch {
        // return empty below
      }
    }

    const filtered = hideShorts ? videos.filter((v) => !v.isShort) : videos;
    return filtered.slice(0, 24);
  });
}

export async function nativeFetchSubscriptionsFeed(
  channelIds: string[],
  hideShorts: boolean
): Promise<VideoItem[]> {
  const cleanIds = Array.from(new Set(channelIds.filter((id) => CHANNEL_ID_RE.test(id)))).slice(0, 15);
  if (cleanIds.length === 0) return [];

  const key = `feed:${[...cleanIds].sort().join(',')}:${hideShorts}`;
  return getOrCompute<VideoItem[]>(key, 1000 * 60 * 3, async () => {
    const results = await Promise.all(
      cleanIds.map(async (cid) => {
        try {
          const { status, text } = await nativeGetText(
            `https://www.youtube.com/feeds/videos.xml?channel_id=${cid}`,
            4500
          );
          if (status < 200 || status >= 300) return [];
          return parseAtomFeed(text, cid);
        } catch {
          return [];
        }
      })
    );

    const seen = new Set<string>();
    const merged: AtomVideo[] = [];
    for (const v of results.flat()) {
      if (seen.has(v.videoId)) continue;
      if (hideShorts && v.isShort) continue;
      seen.add(v.videoId);
      merged.push(v);
    }

    merged.sort((a, b) => b.publishedAtMs - a.publishedAtMs);
    return merged.slice(0, 36);
  });
}

export async function nativeFetchHomeFeedByCategory(params: {
  category: HomeCategory;
  topic: string;
  channelIds: string[];
  hideShorts: boolean;
}): Promise<VideoItem[]> {
  const cleanIds = params.channelIds.filter((id) => CHANNEL_ID_RE.test(id)).slice(0, 6);
  const topic = (params.topic || 'trending indonesia').trim().slice(0, 100);
  const key = `home:${params.category}:${topic.toLowerCase()}:${[...cleanIds].sort().join(',')}:${params.hideShorts}`;

  const categoryQueries: Record<string, string> = {
    trending: 'trending indonesia terbaru hari ini',
    music: 'musik terbaru indonesia official music video hits',
    gaming: 'gaming indonesia gameplay terbaru 4k',
    live: 'live streaming youtube indonesia',
    podcast: 'podcast indonesia full episode terbaru',
    tech: 'review gadget teknologi indonesia terbaru',
    news: 'berita indonesia hari ini terbaru live',
  };

  const fetchTrending = async (): Promise<VideoItem[]> => {
    const arr = await fetchFirstPipedJson<Array<Record<string, unknown>>>(
      '/trending?region=ID',
      2500,
      (d) => Array.isArray(d) && d.length > 0
    );
    if (arr) {
      const mapped = arr.map(mapPipedStreamItem).filter((v): v is VideoItem => v !== null);
      if (mapped.length > 0) return mapped;
    }
    return nativeSearchYouTube(categoryQueries.trending, params.hideShorts);
  };

  return getOrCompute<VideoItem[]>(key, 1000 * 60 * 3, async () => {
    let combined: VideoItem[] = [];

    if (params.category === 'all') {
      const [trendingRes, topicRes, subVideos] = await Promise.all([
        fetchTrending(),
        nativeSearchYouTube(topic, params.hideShorts),
        cleanIds.length > 0 ? nativeFetchSubscriptionsFeed(cleanIds, params.hideShorts) : Promise.resolve([]),
      ]);
      const maxLen = Math.max(trendingRes.length, topicRes.length, subVideos.length);
      for (let i = 0; i < maxLen; i++) {
        if (subVideos[i]) combined.push(subVideos[i]);
        if (topicRes[i]) combined.push(topicRes[i]);
        if (trendingRes[i]) combined.push(trendingRes[i]);
      }
    } else if (params.category === 'trending') {
      combined = await fetchTrending();
    } else {
      combined = await nativeSearchYouTube(categoryQueries[params.category] || topic, params.hideShorts);
    }

    const seen = new Set<string>();
    const deduped: VideoItem[] = [];
    for (const v of combined) {
      if (seen.has(v.videoId)) continue;
      if (params.hideShorts && v.isShort) continue;
      seen.add(v.videoId);
      deduped.push(v);
      if (deduped.length >= 28) break;
    }
    return deduped;
  });
}

export async function nativeFetchVideoDetail(
  videoId: string,
  hideShorts: boolean
): Promise<VideoDetailResponse> {
  if (!VIDEO_ID_RE.test(videoId)) throw new Error('ID video YouTube tidak valid.');
  const key = `video:${videoId}:${hideShorts}`;

  return getOrCompute<VideoDetailResponse>(key, 1000 * 60 * 4, async () => {
    const piped = await fetchFirstPipedJson<Record<string, unknown>>(
      `/streams/${videoId}`,
      3000,
      (d) => Boolean(d && typeof d === 'object' && (Array.isArray(d.videoStreams) || typeof d.title === 'string'))
    );

    let streamUrl: string | null = null;
    let audioUrl: string | null = null;
    let hlsUrl: string | null = null;
    const qualities: VideoQualityOption[] = [];
    const subtitles: SubtitleTrack[] = [];
    let related: VideoItem[] = [];
    let channelAvatar: string | null = null;
    let subscriberCount: string | null = null;
    let video: VideoItem | null = null;

    if (piped) {
      const videoStreams = Array.isArray(piped.videoStreams) ? (piped.videoStreams as Array<Record<string, unknown>>) : [];
      const audioStreams = Array.isArray(piped.audioStreams) ? (piped.audioStreams as Array<Record<string, unknown>>) : [];
      const rawSubs = Array.isArray(piped.subtitles) ? (piped.subtitles as Array<Record<string, unknown>>) : [];

      const progressive = videoStreams
        .filter((s) => s.videoOnly === false && typeof s.url === 'string' && String(s.mimeType || '').includes('mp4'))
        .sort((a, b) => (Number(b.height) || 0) - (Number(a.height) || 0));

      const seenH = new Set<number>();
      for (const s of progressive) {
        const height = Number(s.height) || 0;
        const url = String(s.url || '');
        if (!url.startsWith('https://') || height <= 0 || seenH.has(height)) continue;
        seenH.add(height);
        qualities.push({ label: String(s.quality || `${height}p`), height, url });
      }

      for (const sub of rawSubs) {
        const url = String(sub.url || '');
        if (!url.startsWith('https://')) continue;
        subtitles.push({
          code: String(sub.code || 'id').slice(0, 12),
          name: String(sub.name || sub.code || 'Subtitle').slice(0, 40),
          url,
        });
        if (subtitles.length >= 8) break;
      }

      const bestAudio = audioStreams
        .filter((s) => typeof s.url === 'string' && String(s.mimeType || '').includes('mp4'))
        .sort((a, b) => (Number(b.bitrate) || 0) - (Number(a.bitrate) || 0));

      streamUrl = qualities[0]?.url || null;
      audioUrl = bestAudio[0] && typeof bestAudio[0].url === 'string' && bestAudio[0].url.startsWith('https://')
        ? bestAudio[0].url
        : null;
      hlsUrl = typeof piped.hls === 'string' && piped.hls.startsWith('https://') ? piped.hls : null;

      const rawRelated = Array.isArray(piped.relatedStreams) ? (piped.relatedStreams as Array<Record<string, unknown>>) : [];
      related = rawRelated.map(mapPipedStreamItem).filter((v): v is VideoItem => v !== null);

      channelAvatar = typeof piped.uploaderAvatar === 'string' && piped.uploaderAvatar.startsWith('https://')
        ? piped.uploaderAvatar
        : null;
      const subCount = typeof piped.uploaderSubscriberCount === 'number' ? piped.uploaderSubscriberCount : 0;
      subscriberCount = subCount > 0 ? `${formatViews(subCount)} subscriber` : null;

      const dur = typeof piped.duration === 'number' ? piped.duration : 0;
      const views = typeof piped.views === 'number' ? piped.views : 0;
      const rawDesc = typeof piped.description === 'string' ? piped.description : '';
      const cleanDesc = rawDesc
        ? decodeEntities(rawDesc.replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, ' ')).trim()
        : '';

      video = {
        videoId,
        title: String(piped.title || 'YouTube Video'),
        channelName: String(piped.uploader || 'YouTube'),
        channelId: extractChannelIdFromUrl(String(piped.uploaderUrl || '')),
        channelUrl: piped.uploaderUrl ? `https://www.youtube.com${String(piped.uploaderUrl)}` : '',
        thumbnail: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
        durationSec: dur,
        durationLabel: dur > 0 ? formatDuration(dur) : '',
        views,
        viewsLabel: views > 0 ? `${formatViews(views)} ditonton` : '',
        publishedLabel: String(piped.uploadDate || ''),
        description: cleanDesc,
        isShort: dur > 0 && dur <= 61,
      };
    }

    // Fallback to YouTube oEmbed if Piped metadata was unavailable
    if (!video) {
      const oembed = await nativeGetJson<Record<string, unknown>>(
        `https://www.youtube.com/oembed?url=${encodeURIComponent(`https://www.youtube.com/watch?v=${videoId}`)}&format=json`,
        3500
      ).catch(() => ({ status: 0, data: null }));
      const data = oembed.data || {};
      video = {
        videoId,
        title: String(data.title || `Video ${videoId}`),
        channelName: String(data.author_name || 'YouTube'),
        channelId: '',
        channelUrl: String(data.author_url || ''),
        thumbnail: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
        durationSec: 0,
        durationLabel: '',
        views: 0,
        viewsLabel: '',
        publishedLabel: '',
        description: '',
        isShort: false,
      };
    }

    if (related.length < 6) {
      const hint = `${video.channelName} ${video.title.split(' ').slice(0, 4).join(' ')}`.trim();
      const extra = await nativeSearchYouTube(hint, hideShorts).catch(() => []);
      related = [...related, ...extra];
    }

    const seen = new Set<string>([videoId]);
    const dedupRelated: VideoItem[] = [];
    for (const item of related) {
      if (seen.has(item.videoId)) continue;
      if (hideShorts && item.isShort) continue;
      seen.add(item.videoId);
      dedupRelated.push(item);
      if (dedupRelated.length >= 14) break;
    }

    return {
      video,
      chapters: parseChapters(video.description),
      related: dedupRelated,
      playback: {
        streamUrl,
        audioUrl,
        hlsUrl,
        qualities,
        subtitles,
        source: streamUrl ? 'piped' : 'nocookie',
      },
      channelMeta: {
        avatar: channelAvatar,
        subscriberCount,
      },
    };
  });
}

export async function nativeFetchVideoComments(
  videoId: string
): Promise<{ comments: YouTubeComment[]; available: boolean }> {
  if (!VIDEO_ID_RE.test(videoId)) return { comments: [], available: false };
  const key = `comments:${videoId}`;

  return getOrCompute<{ comments: YouTubeComment[]; available: boolean }>(
    key,
    1000 * 60 * 5,
    async () => {
      const data = await fetchFirstPipedJson<{ comments?: Array<Record<string, unknown>> }>(
        `/comments/${videoId}`,
        3200,
        (d) => Boolean(d && Array.isArray(d.comments))
      );
      if (!data?.comments) return { comments: [], available: false };
      const comments: YouTubeComment[] = data.comments
        .slice(0, 30)
        .map((c, idx) => ({
          id: String(c.commentId || `c-${idx}`),
          author: String(c.author || 'YouTube User').slice(0, 80),
          avatar: typeof c.thumbnail === 'string' && c.thumbnail.startsWith('https://') ? c.thumbnail : '',
          text: decodeEntities(
            String(c.commentText || '').replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, '')
          )
            .trim()
            .slice(0, 800),
          likes: Number(c.likeCount || 0),
          published: String(c.commentedTime || ''),
          verified: Boolean(c.verified),
          pinned: Boolean(c.pinned),
        }))
        .filter((c) => c.text.length > 0);
      return { comments, available: true };
    },
    (p) => p.available
  );
}

export async function nativeResolveYouTubeUrl(rawUrl: string): Promise<ResolveResult> {
  const raw = rawUrl.trim().slice(0, 512);
  if (!raw) throw new Error('Tautan tidak boleh kosong.');
  if (VIDEO_ID_RE.test(raw)) return { type: 'video', videoId: raw };

  let parsed: URL;
  try {
    parsed = new URL(raw.startsWith('http://') || raw.startsWith('https://') ? raw : `https://${raw}`);
  } catch {
    throw new Error('Format tautan tidak valid.');
  }

  if ((parsed.protocol !== 'https:' && parsed.protocol !== 'http:') || parsed.username || parsed.password || parsed.port !== '') {
    throw new Error('Format tautan YouTube tidak didukung.');
  }
  const host = parsed.hostname.toLowerCase();
  if (!ALLOWED_YT_HOSTS.has(host)) {
    throw new Error('Hanya tautan resmi YouTube (youtube.com / youtu.be) yang diizinkan.');
  }
  parsed.protocol = 'https:';

  if (host === 'youtu.be' || host === 'www.youtu.be') {
    const id = parsed.pathname.replace(/^\/+/, '').split('/')[0];
    if (VIDEO_ID_RE.test(id)) return { type: 'video', videoId: id };
  }

  const vParam = parsed.searchParams.get('v');
  const listParam = parsed.searchParams.get('list');
  const pathVidMatch = parsed.pathname.match(/^\/(shorts|embed|live)\/([a-zA-Z0-9_-]{11})/);

  if (listParam && PLAYLIST_ID_RE.test(listParam) && (!vParam || parsed.pathname.startsWith('/playlist'))) {
    const pipedPl = await fetchFirstPipedJson<{ name?: string; uploader?: string; relatedStreams?: Array<Record<string, unknown>> }>(
      `/playlists/${encodeURIComponent(listParam)}`,
      3000,
      (d) => Boolean(d && Array.isArray(d.relatedStreams))
    );
    if (pipedPl?.relatedStreams) {
      const videos = pipedPl.relatedStreams.map(mapPipedStreamItem).filter((v): v is VideoItem => v !== null);
      return {
        type: 'playlist',
        playlistId: listParam,
        title: String(pipedPl.name || 'Playlist YouTube'),
        author: String(pipedPl.uploader || 'YouTube'),
        videos,
      };
    }

    const { status, text } = await nativeGetText(`https://www.youtube.com/playlist?list=${encodeURIComponent(listParam)}`, 5000);
    if (status >= 200 && status < 300) {
      const videos = extractYtInitialDataVideos(text);
      const titleMatch = text.match(/<meta property="og:title" content="([^"]+)"/);
      if (videos.length > 0) {
        return {
          type: 'playlist',
          playlistId: listParam,
          title: titleMatch ? decodeEntities(titleMatch[1]) : 'Playlist YouTube',
          author: 'YouTube',
          videos,
        };
      }
    }
  }

  if (vParam && VIDEO_ID_RE.test(vParam)) {
    return {
      type: 'video',
      videoId: vParam,
      playlistId: listParam && PLAYLIST_ID_RE.test(listParam) ? listParam : undefined,
    };
  }

  if (pathVidMatch && VIDEO_ID_RE.test(pathVidMatch[2])) {
    return { type: 'video', videoId: pathVidMatch[2] };
  }

  if (/^\/(@|channel\/|c\/|user\/)/.test(parsed.pathname)) {
    let channelId = '';
    let channelName = '';
    const directMatch = parsed.pathname.match(/\/channel\/(UC[a-zA-Z0-9_-]{22})/);
    if (directMatch) {
      channelId = directMatch[1];
    } else {
      const { status, text } = await nativeGetText(parsed.toString(), 5000);
      if (status >= 200 && status < 300) {
        const idMatch =
          text.match(/"externalId":"(UC[a-zA-Z0-9_-]{22})"/) ||
          text.match(/channel_id=(UC[a-zA-Z0-9_-]{22})/) ||
          text.match(/"channelId":"(UC[a-zA-Z0-9_-]{22})"/);
        if (idMatch) channelId = idMatch[1];
        const nameMatch = text.match(/<meta property="og:title" content="([^"]+)"/);
        if (nameMatch) channelName = decodeEntities(nameMatch[1]);
      }
    }

    if (CHANNEL_ID_RE.test(channelId)) {
      const { status, text } = await nativeGetText(
        `https://www.youtube.com/feeds/videos.xml?channel_id=${channelId}`,
        4500
      ).catch(() => ({ status: 0, text: '' }));
      const videos = status >= 200 && status < 300 ? parseAtomFeed(text, channelId) : [];
      return {
        type: 'channel',
        channel: {
          channelId,
          name: channelName || videos[0]?.channelName || 'Channel YouTube',
          url: `https://www.youtube.com/channel/${channelId}`,
          thumbnail: videos[0]?.thumbnail || '',
        },
        videos,
      };
    }
  }

  throw new Error('Tidak dapat mengenali video, playlist, atau channel dari tautan tersebut.');
}

export async function nativeFetchSponsorSegments(
  videoId: string,
  categories: SponsorCategory[]
): Promise<SponsorSegment[]> {
  if (!VIDEO_ID_RE.test(videoId) || categories.length === 0) return [];
  const validCats = categories.filter((c) => ALLOWED_SPONSOR_CATEGORIES.has(c));
  if (validCats.length === 0) return [];

  const key = `sb:${videoId}:${[...validCats].sort().join(',')}`;
  return getOrCompute<SponsorSegment[]>(key, 1000 * 60 * 15, async () => {
    try {
      const prefix = await sha256HexPrefix(videoId, 4);
      const qs = new URLSearchParams({
        categories: JSON.stringify(validCats),
        actionTypes: JSON.stringify(['skip']),
      });
      const { status, data } = await nativeGetJson<Array<{ videoID: string; segments: Array<Record<string, unknown>> }>>(
        `https://sponsor.ajay.app/api/skipSegments/${prefix}?${qs.toString()}`,
        4500
      );
      if (status === 404 || !Array.isArray(data)) return [];
      const match = data.find((item) => item.videoID === videoId);
      return (match?.segments || [])
        .filter((seg) => Array.isArray(seg.segment) && seg.segment.length === 2)
        .map((seg) => ({
          uuid: String(seg.UUID || ''),
          category: String(seg.category || 'sponsor') as SponsorCategory,
          start: Number((seg.segment as number[])[0]),
          end: Number((seg.segment as number[])[1]),
          votes: Number(seg.votes || 0),
        }))
        .sort((a, b) => a.start - b.start);
    } catch {
      return [];
    }
  });
}

export async function nativeFetchDislikeStats(videoId: string): Promise<DislikeStats> {
  if (!VIDEO_ID_RE.test(videoId)) {
    return { available: false, likes: 0, dislikes: 0, rating: 0, viewCount: 0 };
  }
  const key = `ryd:${videoId}`;
  return getOrCompute<DislikeStats>(key, 1000 * 60 * 10, async () => {
    try {
      const { data } = await nativeGetJson<Record<string, unknown>>(
        `https://returnyoutubedislikeapi.com/votes?videoId=${encodeURIComponent(videoId)}`,
        4000
      );
      if (!data) return { available: false, likes: 0, dislikes: 0, rating: 0, viewCount: 0 };
      return {
        available: true,
        likes: Number(data.likes || 0),
        dislikes: Number(data.dislikes || 0),
        rating: Number(data.rating || 0),
        viewCount: Number(data.viewCount || 0),
      };
    } catch {
      return { available: false, likes: 0, dislikes: 0, rating: 0, viewCount: 0 };
    }
  });
}

export async function nativeFetchSearchSuggestions(query: string): Promise<string[]> {
  const q = query.trim().slice(0, 100);
  if (q.length < 2) return [];
  const key = `suggest:${q.toLowerCase()}`;

  return getOrCompute<string[]>(key, 1000 * 60 * 5, async () => {
    try {
      const { data } = await nativeGetJson<unknown>(
        `https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=id&gl=ID&q=${encodeURIComponent(q)}`,
        3000
      );
      const rawList = Array.isArray(data) && Array.isArray(data[1]) ? (data[1] as unknown[]) : [];
      return rawList
        .map((item) => (typeof item === 'string' ? item : Array.isArray(item) ? String(item[0] || '') : ''))
        .filter((s) => s.length > 0)
        .slice(0, 8);
    } catch {
      return [];
    }
  });
}
