import type {
  ChannelSubscription,
  CompactPlaylistVideo,
  ProfilePlaylist,
  UserVideoRating,
  YouTubeComment,
} from '../types';

export const YOUTUBE_READONLY_SCOPE = 'https://www.googleapis.com/auth/youtube.readonly';
export const YOUTUBE_FULL_SCOPE = 'https://www.googleapis.com/auth/youtube.force-ssl';

const YT_API_BASE = 'https://www.googleapis.com/youtube/v3';

export type YouTubeSyncErrorCode =
  | 'API_NOT_ENABLED'
  | 'UNAUTHORIZED'
  | 'QUOTA_EXCEEDED'
  | 'NETWORK';

export class YouTubeApiSyncError extends Error {
  code: YouTubeSyncErrorCode;

  constructor(code: YouTubeSyncErrorCode, message: string) {
    super(message);
    this.name = 'YouTubeApiSyncError';
    this.code = code;
  }
}

export function parseIsoDurationToSeconds(iso: string | undefined | null): number {
  if (!iso || typeof iso !== 'string') return 0;
  const match = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$/i.exec(iso.trim());
  if (!match) return 0;
  const hours = Number(match[1] || 0);
  const minutes = Number(match[2] || 0);
  const seconds = Number(match[3] || 0);
  return hours * 3600 + minutes * 60 + seconds;
}

export function formatDurationSeconds(totalSec: number): string {
  const sec = Math.max(0, Math.floor(totalSec));
  if (sec <= 0) return '';
  const hours = Math.floor(sec / 3600);
  const mins = Math.floor((sec % 3600) / 60);
  const rem = sec % 60;
  if (hours > 0) {
    return `${hours}:${String(mins).padStart(2, '0')}:${String(rem).padStart(2, '0')}`;
  }
  return `${mins}:${String(rem).padStart(2, '0')}`;
}

function sanitizePlaylistId(raw: string): string {
  const clean = raw.replace(/[^a-zA-Z0-9_-]/g, '_').slice(0, 56);
  return clean || 'playlist';
}

function pickThumbnail(
  thumbs?: Record<string, { url?: string }> | null,
  fallbackVideoId?: string
): string {
  const url =
    thumbs?.maxres?.url ||
    thumbs?.standard?.url ||
    thumbs?.high?.url ||
    thumbs?.medium?.url ||
    thumbs?.default?.url ||
    '';
  if (url) return url;
  return fallbackVideoId ? `https://i.ytimg.com/vi/${fallbackVideoId}/hqdefault.jpg` : '';
}

interface YouTubeApiErrorPayload {
  error?: {
    code?: number;
    message?: string;
    errors?: Array<{ reason?: string; message?: string }>;
  };
}

async function fetchYouTubeJson<T>(
  path: string,
  accessToken: string,
  fetchImpl: typeof fetch = fetch
): Promise<T> {
  let response: Response;
  try {
    response = await fetchImpl(`${YT_API_BASE}${path}`, {
      headers: {
        Authorization: `Bearer ${accessToken}`,
        Accept: 'application/json',
      },
    });
  } catch {
    throw new YouTubeApiSyncError('NETWORK', 'Gagal terhubung ke YouTube API');
  }

  if (!response.ok) {
    let payload: YouTubeApiErrorPayload | null = null;
    try {
      payload = (await response.json()) as YouTubeApiErrorPayload;
    } catch {
      payload = null;
    }
    const reason = payload?.error?.errors?.[0]?.reason || '';
    const msg = payload?.error?.message || `HTTP ${response.status}`;
    const lower = `${reason} ${msg}`.toLowerCase();

    if (response.status === 401 || lower.includes('invalidcredentials') || lower.includes('autherror')) {
      throw new YouTubeApiSyncError('UNAUTHORIZED', 'Izin akses YouTube kedaluwarsa · coba sinkron lagi');
    }
    if (lower.includes('quotaexceeded')) {
      throw new YouTubeApiSyncError('QUOTA_EXCEEDED', 'Kuota YouTube Data API harian sedang penuh');
    }
    if (
      response.status === 403 &&
      (lower.includes('accessnotconfigured') ||
        lower.includes('not been used') ||
        lower.includes('disabled') ||
        lower.includes('insufficientpermissions'))
    ) {
      throw new YouTubeApiSyncError(
        'API_NOT_ENABLED',
        'Aktifkan YouTube Data API v3 di Google Cloud Console terlebih dahulu'
      );
    }
    throw new YouTubeApiSyncError('NETWORK', `YouTube API gagal (${response.status}): ${msg.slice(0, 70)}`);
  }

  return (await response.json()) as T;
}

interface YtSubscriptionResponse {
  items?: Array<{
    snippet?: {
      title?: string;
      resourceId?: { channelId?: string };
      thumbnails?: Record<string, { url?: string }>;
    };
  }>;
}

interface YtPlaylistsResponse {
  items?: Array<{
    id?: string;
    snippet?: { title?: string };
    contentDetails?: { itemCount?: number };
  }>;
}

interface YtPlaylistItemsResponse {
  items?: Array<{
    snippet?: {
      title?: string;
      channelTitle?: string;
      videoOwnerChannelTitle?: string;
      videoOwnerChannelId?: string;
      resourceId?: { videoId?: string };
      thumbnails?: Record<string, { url?: string }>;
    };
  }>;
}

interface YtLikedVideosResponse {
  items?: Array<{
    id?: string;
    snippet?: {
      title?: string;
      channelTitle?: string;
      channelId?: string;
      thumbnails?: Record<string, { url?: string }>;
    };
    contentDetails?: {
      duration?: string;
    };
  }>;
}

export interface YouTubeAccountSyncResult {
  playlists: ProfilePlaylist[];
  subscriptions: ChannelSubscription[];
  likedCount: number;
}

export async function fetchYouTubeAccountData(
  accessToken: string,
  fetchImpl: typeof fetch = fetch
): Promise<YouTubeAccountSyncResult> {
  const [subsData, playlistsData, likedData] = await Promise.all([
    fetchYouTubeJson<YtSubscriptionResponse>(
      '/subscriptions?part=snippet&mine=true&maxResults=50&order=alphabetical',
      accessToken,
      fetchImpl
    ),
    fetchYouTubeJson<YtPlaylistsResponse>(
      '/playlists?part=snippet,contentDetails&mine=true&maxResults=25',
      accessToken,
      fetchImpl
    ),
    fetchYouTubeJson<YtLikedVideosResponse>(
      '/videos?part=snippet,contentDetails&myRating=like&maxResults=50',
      accessToken,
      fetchImpl
    ).catch(() => ({ items: [] }) as YtLikedVideosResponse),
  ]);

  const subscriptions: ChannelSubscription[] = [];
  const seenChannels = new Set<string>();
  for (const item of subsData.items || []) {
    const channelId = item.snippet?.resourceId?.channelId?.trim() || '';
    const name = item.snippet?.title?.trim() || '';
    if (!channelId || !name || seenChannels.has(channelId)) continue;
    seenChannels.add(channelId);
    subscriptions.push({
      channelId,
      name: name.slice(0, 80),
      url: `https://www.youtube.com/channel/${channelId}`,
      thumbnail: pickThumbnail(item.snippet?.thumbnails),
    });
  }

  const playlists: ProfilePlaylist[] = [];

  // 1. Liked Videos playlist from YouTube
  const likedItems: CompactPlaylistVideo[] = [];
  for (const item of likedData.items || []) {
    const videoId = item.id?.trim() || '';
    const title = item.snippet?.title?.trim() || '';
    if (!videoId || !title || title === 'Deleted video' || title === 'Private video') continue;
    const durationSec = parseIsoDurationToSeconds(item.contentDetails?.duration);
    likedItems.push({
      videoId,
      title: title.slice(0, 140),
      channelName: (item.snippet?.channelTitle || 'YouTube').slice(0, 80),
      channelId: item.snippet?.channelId || '',
      thumbnail: pickThumbnail(item.snippet?.thumbnails, videoId),
      durationSec,
      durationLabel: formatDurationSeconds(durationSec),
    });
  }
  if (likedItems.length > 0) {
    playlists.push({
      id: 'yt-liked-videos',
      name: 'Disukai (YouTube)',
      isWatchLater: false,
      items: likedItems,
    });
  }

  // 2. User-created playlists from YouTube (batched 4 at a time to stay fast and gentle)
  const rawPlaylists = (playlistsData.items || []).filter((pl) => pl.id && pl.snippet?.title);
  const BATCH_SIZE = 4;
  for (let i = 0; i < rawPlaylists.length; i += BATCH_SIZE) {
    const slice = rawPlaylists.slice(i, i + BATCH_SIZE);
    const resolvedBatch = await Promise.all(
      slice.map(async (pl) => {
        const plId = pl.id as string;
        const plTitle = (pl.snippet?.title || 'Playlist YouTube').trim().slice(0, 60);
        try {
          const itemsRes = await fetchYouTubeJson<YtPlaylistItemsResponse>(
            `/playlistItems?part=snippet&playlistId=${encodeURIComponent(plId)}&maxResults=50`,
            accessToken,
            fetchImpl
          );
          const videos: CompactPlaylistVideo[] = [];
          const seenVideos = new Set<string>();
          for (const entry of itemsRes.items || []) {
            const vid = entry.snippet?.resourceId?.videoId?.trim() || '';
            const title = entry.snippet?.title?.trim() || '';
            if (
              !vid ||
              !title ||
              title === 'Deleted video' ||
              title === 'Private video' ||
              seenVideos.has(vid)
            ) {
              continue;
            }
            seenVideos.add(vid);
            videos.push({
              videoId: vid,
              title: title.slice(0, 140),
              channelName: (
                entry.snippet?.videoOwnerChannelTitle ||
                entry.snippet?.channelTitle ||
                'YouTube'
              ).slice(0, 80),
              channelId: entry.snippet?.videoOwnerChannelId || '',
              thumbnail: pickThumbnail(entry.snippet?.thumbnails, vid),
              durationSec: 0,
              durationLabel: '',
            });
          }
          return {
            id: `yt-${sanitizePlaylistId(plId)}`,
            name: plTitle,
            isWatchLater: false,
            items: videos,
          } satisfies ProfilePlaylist;
        } catch {
          return {
            id: `yt-${sanitizePlaylistId(plId)}`,
            name: plTitle,
            isWatchLater: false,
            items: [],
          } satisfies ProfilePlaylist;
        }
      })
    );
    playlists.push(...resolvedBatch);
  }

  return {
    playlists,
    subscriptions,
    likedCount: likedItems.length,
  };
}

export function mergeSyncedPlaylists(
  existing: ProfilePlaylist[],
  incoming: ProfilePlaylist[]
): ProfilePlaylist[] {
  const incomingById = new Map(incoming.map((pl) => [pl.id, pl]));
  const updatedExisting = existing.map((pl) => {
    const match = incomingById.get(pl.id);
    if (!match) return pl;
    incomingById.delete(pl.id);
    return {
      ...pl,
      name: match.name,
      items: match.items,
    };
  });
  return [...updatedExisting, ...Array.from(incomingById.values())].slice(0, 30);
}

export function mergeSyncedSubscriptions(
  existing: ChannelSubscription[],
  incoming: ChannelSubscription[]
): ChannelSubscription[] {
  const byId = new Map<string, ChannelSubscription>();
  for (const ch of existing) {
    byId.set(ch.channelId, ch);
  }
  for (const ch of incoming) {
    const prev = byId.get(ch.channelId);
    byId.set(ch.channelId, {
      channelId: ch.channelId,
      name: ch.name || prev?.name || 'Channel',
      url: ch.url || prev?.url || '',
      thumbnail: ch.thumbnail || prev?.thumbnail || '',
    });
  }
  return Array.from(byId.values()).slice(0, 60);
}

async function sendYouTubeMutation<T = unknown>(
  path: string,
  accessToken: string,
  method: 'POST' | 'DELETE',
  body?: unknown,
  fetchImpl: typeof fetch = fetch
): Promise<T | null> {
  let response: Response;
  try {
    response = await fetchImpl(`${YT_API_BASE}${path}`, {
      method,
      headers: {
        Authorization: `Bearer ${accessToken}`,
        Accept: 'application/json',
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new YouTubeApiSyncError('NETWORK', 'Gagal terhubung ke server YouTube');
  }

  if (!response.ok) {
    let payload: YouTubeApiErrorPayload | null = null;
    try {
      payload = (await response.json()) as YouTubeApiErrorPayload;
    } catch {
      payload = null;
    }
    const reason = payload?.error?.errors?.[0]?.reason || '';
    const msg = payload?.error?.message || `HTTP ${response.status}`;
    const lower = `${reason} ${msg}`.toLowerCase();

    if (lower.includes('subscriptionduplicate')) {
      return null;
    }
    if (response.status === 401 || lower.includes('invalidcredentials') || lower.includes('autherror')) {
      throw new YouTubeApiSyncError('UNAUTHORIZED', 'Sesi izin YouTube habis · tekan lagi untuk otorisasi ulang');
    }
    if (lower.includes('quotaexceeded')) {
      throw new YouTubeApiSyncError('QUOTA_EXCEEDED', 'Kuota YouTube API harian penuh');
    }
    if (
      response.status === 403 &&
      (lower.includes('accessnotconfigured') ||
        lower.includes('disabled') ||
        lower.includes('insufficientpermissions'))
    ) {
      throw new YouTubeApiSyncError(
        'API_NOT_ENABLED',
        'Izin YouTube (youtube.force-ssl) atau YouTube Data API v3 belum aktif'
      );
    }
    throw new YouTubeApiSyncError('NETWORK', `Aksi YouTube gagal: ${msg.slice(0, 70)}`);
  }

  if (response.status === 204) return null;
  try {
    return (await response.json()) as T;
  } catch {
    return null;
  }
}

export async function rateYouTubeVideo(
  accessToken: string,
  videoId: string,
  rating: UserVideoRating,
  fetchImpl: typeof fetch = fetch
): Promise<void> {
  await sendYouTubeMutation(
    `/videos/rate?id=${encodeURIComponent(videoId)}&rating=${encodeURIComponent(rating)}`,
    accessToken,
    'POST',
    undefined,
    fetchImpl
  );
}

export async function getYouTubeVideoRating(
  accessToken: string,
  videoId: string,
  fetchImpl: typeof fetch = fetch
): Promise<UserVideoRating> {
  const data = await fetchYouTubeJson<{ items?: Array<{ rating?: string }> }>(
    `/videos/getRating?id=${encodeURIComponent(videoId)}`,
    accessToken,
    fetchImpl
  );
  const raw = data.items?.[0]?.rating;
  if (raw === 'like' || raw === 'dislike' || raw === 'none') return raw;
  return 'none';
}

export async function postYouTubeComment(
  accessToken: string,
  videoId: string,
  text: string,
  fetchImpl: typeof fetch = fetch
): Promise<YouTubeComment> {
  const cleanText = text.trim().slice(0, 1000);
  if (!cleanText) {
    throw new YouTubeApiSyncError('NETWORK', 'Komentar tidak boleh kosong');
  }
  const res = await sendYouTubeMutation<{
    id?: string;
    snippet?: {
      topLevelComment?: {
        snippet?: {
          authorDisplayName?: string;
          authorProfileImageUrl?: string;
          textDisplay?: string;
          textOriginal?: string;
          likeCount?: number;
        };
      };
    };
  }>(
    '/commentThreads?part=snippet',
    accessToken,
    'POST',
    {
      snippet: {
        videoId,
        topLevelComment: {
          snippet: { textOriginal: cleanText },
        },
      },
    },
    fetchImpl
  );

  const snip = res?.snippet?.topLevelComment?.snippet;
  return {
    id: res?.id || `yt-c-${Date.now()}`,
    author: snip?.authorDisplayName || 'Anda',
    avatar: snip?.authorProfileImageUrl || '',
    text: snip?.textOriginal || cleanText,
    likes: Number(snip?.likeCount || 0),
    published: 'Baru saja',
    verified: false,
    pinned: false,
  };
}

export async function subscribeYouTubeChannel(
  accessToken: string,
  channelId: string,
  fetchImpl: typeof fetch = fetch
): Promise<void> {
  if (!/^UC[a-zA-Z0-9_-]{22}$/.test(channelId)) return;
  await sendYouTubeMutation(
    '/subscriptions?part=snippet',
    accessToken,
    'POST',
    {
      snippet: {
        resourceId: {
          kind: 'youtube#channel',
          channelId,
        },
      },
    },
    fetchImpl
  );
}

export async function unsubscribeYouTubeChannel(
  accessToken: string,
  channelId: string,
  fetchImpl: typeof fetch = fetch
): Promise<void> {
  if (!/^UC[a-zA-Z0-9_-]{22}$/.test(channelId)) return;
  const list = await fetchYouTubeJson<{ items?: Array<{ id?: string }> }>(
    `/subscriptions?part=id&mine=true&forChannelId=${encodeURIComponent(channelId)}`,
    accessToken,
    fetchImpl
  );
  const subId = list.items?.[0]?.id;
  if (!subId) return;
  await sendYouTubeMutation(
    `/subscriptions?id=${encodeURIComponent(subId)}`,
    accessToken,
    'DELETE',
    undefined,
    fetchImpl
  );
}

export function extractYouTubePlaylistId(localPlaylistId: string): string | null {
  if (!localPlaylistId || !localPlaylistId.startsWith('yt-')) return null;
  if (localPlaylistId === 'yt-liked-videos') return null;
  const raw = localPlaylistId.slice(3).trim();
  if (!raw || raw.length < 10) return null;
  return raw;
}

export async function createYouTubePlaylist(
  accessToken: string,
  title: string,
  fetchImpl: typeof fetch = fetch
): Promise<{ localId: string; youtubeId: string; name: string }> {
  const cleanTitle = title.trim().slice(0, 80);
  if (!cleanTitle) {
    throw new YouTubeApiSyncError('NETWORK', 'Nama playlist tidak boleh kosong');
  }
  const res = await sendYouTubeMutation<{ id?: string; snippet?: { title?: string } }>(
    '/playlists?part=snippet,status',
    accessToken,
    'POST',
    {
      snippet: {
        title: cleanTitle,
        description: 'Dibuat lewat VeloTube',
      },
      status: {
        privacyStatus: 'private',
      },
    },
    fetchImpl
  );
  const ytId = res?.id?.trim();
  if (!ytId) {
    throw new YouTubeApiSyncError('NETWORK', 'Gagal membuat playlist di YouTube');
  }
  return {
    localId: `yt-${sanitizePlaylistId(ytId)}`,
    youtubeId: ytId,
    name: res?.snippet?.title?.trim() || cleanTitle,
  };
}

export async function addVideoToYouTubePlaylist(
  accessToken: string,
  youtubePlaylistId: string,
  videoId: string,
  fetchImpl: typeof fetch = fetch
): Promise<void> {
  await sendYouTubeMutation(
    '/playlistItems?part=snippet',
    accessToken,
    'POST',
    {
      snippet: {
        playlistId: youtubePlaylistId,
        resourceId: {
          kind: 'youtube#video',
          videoId,
        },
      },
    },
    fetchImpl
  );
}

export async function removeVideoFromYouTubePlaylist(
  accessToken: string,
  youtubePlaylistId: string,
  videoId: string,
  fetchImpl: typeof fetch = fetch
): Promise<void> {
  const list = await fetchYouTubeJson<{ items?: Array<{ id?: string }> }>(
    `/playlistItems?part=id&playlistId=${encodeURIComponent(youtubePlaylistId)}&videoId=${encodeURIComponent(videoId)}&maxResults=1`,
    accessToken,
    fetchImpl
  );
  const itemId = list.items?.[0]?.id;
  if (!itemId) return;
  await sendYouTubeMutation(
    `/playlistItems?id=${encodeURIComponent(itemId)}`,
    accessToken,
    'DELETE',
    undefined,
    fetchImpl
  );
}

export async function replyToYouTubeComment(
  accessToken: string,
  parentId: string,
  text: string,
  fetchImpl: typeof fetch = fetch
): Promise<YouTubeComment> {
  const cleanText = text.trim().slice(0, 1000);
  if (!cleanText || !parentId.trim()) {
    throw new YouTubeApiSyncError('NETWORK', 'Balasan komentar tidak boleh kosong');
  }
  const res = await sendYouTubeMutation<{
    id?: string;
    snippet?: {
      authorDisplayName?: string;
      authorProfileImageUrl?: string;
      textOriginal?: string;
      likeCount?: number;
    };
  }>(
    '/comments?part=snippet',
    accessToken,
    'POST',
    {
      snippet: {
        parentId: parentId.trim(),
        textOriginal: cleanText,
      },
    },
    fetchImpl
  );

  const snip = res?.snippet;
  return {
    id: res?.id || `yt-r-${Date.now()}`,
    author: snip?.authorDisplayName || 'Anda',
    avatar: snip?.authorProfileImageUrl || '',
    text: snip?.textOriginal || cleanText,
    likes: Number(snip?.likeCount || 0),
    published: 'Baru saja',
    verified: false,
    pinned: false,
  };
}
