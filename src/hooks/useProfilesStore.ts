import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Capacitor } from '@capacitor/core';
import { SocialLogin } from '@capgo/capacitor-social-login';
import {
  GoogleAuthProvider,
  onAuthStateChanged,
  signInWithCredential,
  signInWithPopup,
  signOut,
  type User,
} from 'firebase/auth';
import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  limit,
  query,
  serverTimestamp,
  setDoc,
  updateDoc,
  where,
} from 'firebase/firestore';
import { ACCENT_THEMES } from '../lib/assets';
import {
  auth,
  db,
  googleProvider,
  googleWebClientId,
  OperationType,
  reportFirestoreError,
} from '../lib/firebase';
import {
  addVideoToYouTubePlaylist,
  createYouTubePlaylist,
  extractYouTubePlaylistId,
  fetchYouTubeAccountData,
  getYouTubeVideoRating,
  mergeSyncedPlaylists,
  mergeSyncedSubscriptions,
  postYouTubeComment,
  rateYouTubeVideo,
  removeVideoFromYouTubePlaylist,
  replyToYouTubeComment,
  subscribeYouTubeChannel,
  unsubscribeYouTubeChannel,
  YOUTUBE_FULL_SCOPE,
  YouTubeApiSyncError,
} from '../lib/youtubeAccountSync';
import type {
  AccentKey,
  AvatarKey,
  ChannelSubscription,
  CompactPlaylistVideo,
  ProfileExtensions,
  ProfilePlaylist,
  SponsorCategory,
  TimestampNote,
  UserVideoRating,
  VideoItem,
  WatchHistoryEntry,
  YouTubeComment,
  YouTubeProfile,
} from '../types';

const LOCAL_STORAGE_KEY = 'velotube_state_v1';

interface ProfileDataBucket {
  subscriptions: ChannelSubscription[];
  playlists: ProfilePlaylist[];
  history: WatchHistoryEntry[];
}

interface PersistedLocalState {
  activeProfileId: string;
  compactRail: boolean;
  profiles: YouTubeProfile[];
  buckets: Record<string, ProfileDataBucket>;
}

const VALID_AVATARS = new Set<AvatarKey>(['personal', 'work', 'music', 'gaming']);
const VALID_ACCENTS = new Set<AccentKey>(['crimson', 'amber', 'sky', 'emerald', 'violet']);
const VALID_SB_CATS = new Set<SponsorCategory>([
  'sponsor',
  'selfpromo',
  'interaction',
  'intro',
  'outro',
  'preview',
  'filler',
  'music_offtopic',
]);

const DEFAULT_PROFILES: YouTubeProfile[] = [
  {
    id: 'prof-personal',
    name: 'Pribadi',
    avatarKey: 'personal',
    accentColor: 'crimson',
    shortcutIndex: 1,
    homeTopic: 'trending indonesia teknologi film dokumenter',
    adFreeStreamPreferred: true,
    sponsorBlockEnabled: true,
    sponsorCategories: ['sponsor', 'selfpromo', 'interaction', 'intro', 'outro'],
    hideShorts: true,
    hideComments: false,
    hideRelated: false,
    showDislikes: true,
    defaultSpeed: 1,
    audioMode: false,
    ambilightEnabled: true,
    focusTimerMinutes: 0,
    sponsorSkippedSec: 0,
    sponsorSkippedCount: 0,
  },
  {
    id: 'prof-work',
    name: 'Kerja',
    avatarKey: 'work',
    accentColor: 'amber',
    shortcutIndex: 2,
    homeTopic: 'software engineering system design productivity',
    adFreeStreamPreferred: true,
    sponsorBlockEnabled: true,
    sponsorCategories: ['sponsor', 'selfpromo', 'interaction', 'intro', 'outro', 'filler'],
    hideShorts: true,
    hideComments: true,
    hideRelated: true,
    showDislikes: true,
    defaultSpeed: 1.25,
    audioMode: false,
    ambilightEnabled: false,
    focusTimerMinutes: 30,
    sponsorSkippedSec: 0,
    sponsorSkippedCount: 0,
  },
  {
    id: 'prof-music',
    name: 'Musik',
    avatarKey: 'music',
    accentColor: 'violet',
    shortcutIndex: 3,
    homeTopic: 'musik indonesia terbaru lofi jazz live session',
    adFreeStreamPreferred: true,
    sponsorBlockEnabled: true,
    sponsorCategories: ['sponsor', 'intro', 'outro', 'music_offtopic'],
    hideShorts: true,
    hideComments: true,
    hideRelated: false,
    showDislikes: false,
    defaultSpeed: 1,
    audioMode: true,
    ambilightEnabled: true,
    focusTimerMinutes: 0,
    sponsorSkippedSec: 0,
    sponsorSkippedCount: 0,
  },
  {
    id: 'prof-gaming',
    name: 'Gaming',
    avatarKey: 'gaming',
    accentColor: 'emerald',
    shortcutIndex: 4,
    homeTopic: 'gaming indonesia gameplay review 4k',
    adFreeStreamPreferred: true,
    sponsorBlockEnabled: true,
    sponsorCategories: ['sponsor', 'selfpromo', 'interaction'],
    hideShorts: false,
    hideComments: false,
    hideRelated: false,
    showDislikes: true,
    defaultSpeed: 1,
    audioMode: false,
    ambilightEnabled: true,
    focusTimerMinutes: 0,
    sponsorSkippedSec: 0,
    sponsorSkippedCount: 0,
  },
];

function createDefaultBucket(): ProfileDataBucket {
  return {
    subscriptions: [],
    playlists: [
      {
        id: 'watch-later',
        name: 'Tonton Nanti',
        isWatchLater: true,
        items: [],
      },
    ],
    history: [],
  };
}

function hydrateProfile(raw: Partial<YouTubeProfile>, fallbackIdx: number): YouTubeProfile {
  const defaultAccents: AccentKey[] = ['crimson', 'amber', 'violet', 'emerald', 'sky'];
  const avatarKey = VALID_AVATARS.has(raw.avatarKey as AvatarKey)
    ? (raw.avatarKey as AvatarKey)
    : 'personal';
  const accentColor = VALID_ACCENTS.has(raw.accentColor as AccentKey)
    ? (raw.accentColor as AccentKey)
    : defaultAccents[fallbackIdx % defaultAccents.length];

  return {
    id: sanitizeId(String(raw.id || `prof-${Date.now()}-${fallbackIdx}`)),
    name: String(raw.name || 'Profil').slice(0, 40),
    avatarKey,
    accentColor,
    shortcutIndex: Math.min(20, Math.max(1, Number(raw.shortcutIndex || fallbackIdx + 1))),
    homeTopic: String(raw.homeTopic || 'trending indonesia').slice(0, 80),
    adFreeStreamPreferred: Boolean(raw.adFreeStreamPreferred ?? true),
    sponsorBlockEnabled: Boolean(raw.sponsorBlockEnabled ?? true),
    sponsorCategories: Array.isArray(raw.sponsorCategories)
      ? (raw.sponsorCategories.filter((c) => VALID_SB_CATS.has(c as SponsorCategory)) as SponsorCategory[]).slice(0, 8)
      : ['sponsor', 'selfpromo', 'interaction', 'intro', 'outro'],
    hideShorts: Boolean(raw.hideShorts ?? true),
    hideComments: Boolean(raw.hideComments ?? false),
    hideRelated: Boolean(raw.hideRelated ?? false),
    showDislikes: Boolean(raw.showDislikes ?? true),
    defaultSpeed: Math.min(2, Math.max(0.25, Number(raw.defaultSpeed || 1))),
    audioMode: Boolean(raw.audioMode ?? false),
    ambilightEnabled: Boolean(raw.ambilightEnabled ?? true),
    focusTimerMinutes: Math.min(240, Math.max(0, Number(raw.focusTimerMinutes || 0))),
    sponsorSkippedSec: Math.max(0, Number(raw.sponsorSkippedSec || 0)),
    sponsorSkippedCount: Math.max(0, Number(raw.sponsorSkippedCount || 0)),
  };
}

function loadLocalState(): PersistedLocalState {
  try {
    const raw = localStorage.getItem(LOCAL_STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw) as PersistedLocalState;
      if (Array.isArray(parsed.profiles) && parsed.profiles.length > 0) {
        return {
          ...parsed,
          profiles: parsed.profiles.map((p, idx) => hydrateProfile(p, idx)),
        };
      }
    }
  } catch {
    // ignore corrupted local storage
  }
  const buckets: Record<string, ProfileDataBucket> = {};
  for (const p of DEFAULT_PROFILES) {
    buckets[p.id] = createDefaultBucket();
  }
  return {
    activeProfileId: DEFAULT_PROFILES[0].id,
    compactRail: false,
    profiles: DEFAULT_PROFILES,
    buckets,
  };
}

const VIDEO_ID_RE = /^[a-zA-Z0-9_-]{11}$/;

function sanitizeId(raw: string): string {
  const cleaned = raw.replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 64);
  return cleaned || `id-${Date.now()}`;
}

function sanitizeSafeUrl(raw: unknown, maxLen = 300): string {
  if (typeof raw !== 'string') return '';
  const trimmed = raw.trim().slice(0, maxLen);
  if (!trimmed) return '';
  return /^https?:\/\//i.test(trimmed) ? trimmed : '';
}

function sanitizeSubscription(raw: unknown): ChannelSubscription | null {
  if (!raw || typeof raw !== 'object') return null;
  const r = raw as Record<string, unknown>;
  const name = String(r.name || '').trim().slice(0, 120);
  if (!name) return null;
  const channelId = sanitizeId(String(r.channelId || `ch-${name.toLowerCase().replace(/\s+/g, '-')}`));
  return {
    channelId,
    name,
    url: sanitizeSafeUrl(r.url, 300),
    thumbnail: sanitizeSafeUrl(r.thumbnail, 300),
    subscribedAtMs: typeof r.subscribedAtMs === 'number' && Number.isFinite(r.subscribedAtMs) ? r.subscribedAtMs : undefined,
  };
}

function sanitizePlaylist(raw: unknown, idx: number): ProfilePlaylist | null {
  if (!raw || typeof raw !== 'object') return null;
  const r = raw as Record<string, unknown>;
  const name = String(r.name || '').trim().slice(0, 80);
  if (!name) return null;
  const rawItems = Array.isArray(r.items) ? r.items : [];
  const items: CompactPlaylistVideo[] = [];
  for (const item of rawItems) {
    if (!item || typeof item !== 'object') continue;
    const it = item as Record<string, unknown>;
    const videoId = String(it.videoId || '').trim();
    if (!VIDEO_ID_RE.test(videoId)) continue;
    items.push({
      videoId,
      title: String(it.title || 'YouTube Video').trim().slice(0, 160) || 'YouTube Video',
      channelName: String(it.channelName || 'YouTube').trim().slice(0, 80) || 'YouTube',
      channelId: String(it.channelId || '').slice(0, 64),
      thumbnail: sanitizeSafeUrl(it.thumbnail, 240) || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
      durationSec: Math.max(0, Math.min(86400, Number(it.durationSec || 0))),
      durationLabel: String(it.durationLabel || '').slice(0, 16),
    });
    if (items.length >= 100) break;
  }
  return {
    id: sanitizeId(String(r.id || `pl-${Date.now()}-${idx}`)),
    name,
    isWatchLater: Boolean(r.isWatchLater),
    items,
  };
}

function sanitizeHistoryEntry(raw: unknown): WatchHistoryEntry | null {
  if (!raw || typeof raw !== 'object') return null;
  const r = raw as Record<string, unknown>;
  const videoId = String(r.videoId || '').trim();
  if (!VIDEO_ID_RE.test(videoId)) return null;
  const rawNotes = Array.isArray(r.notes) ? r.notes : [];
  const notes: TimestampNote[] = [];
  for (const n of rawNotes) {
    if (!n || typeof n !== 'object') continue;
    const nr = n as Record<string, unknown>;
    const text = String(nr.text || '').trim().slice(0, 140);
    if (!text) continue;
    notes.push({
      id: sanitizeId(String(nr.id || `n-${Date.now()}-${notes.length}`)),
      timeSec: Math.max(0, Math.min(86400, Math.floor(Number(nr.timeSec || 0)))),
      text,
    });
    if (notes.length >= 20) break;
  }
  return {
    videoId,
    title: String(r.title || 'YouTube Video').trim().slice(0, 200) || 'YouTube Video',
    channelName: String(r.channelName || 'YouTube').trim().slice(0, 120) || 'YouTube',
    channelId: String(r.channelId || '').slice(0, 64),
    thumbnail: sanitizeSafeUrl(r.thumbnail, 300) || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
    durationSec: Math.max(0, Math.min(86400, Math.floor(Number(r.durationSec || 0)))),
    lastPositionSec: Math.max(0, Math.min(86400, Math.floor(Number(r.lastPositionSec || 0)))),
    notes,
    updatedAtMs: typeof r.updatedAtMs === 'number' && Number.isFinite(r.updatedAtMs) ? r.updatedAtMs : Date.now(),
  };
}

function getNextShortcutIndex(profiles: YouTubeProfile[]): number {
  const used = new Set(profiles.map((p) => p.shortcutIndex));
  for (let i = 1; i <= 20; i++) {
    if (!used.has(i)) return i;
  }
  return Math.min(20, profiles.length + 1);
}

function createInitialLocalState(): PersistedLocalState {
  const buckets: Record<string, ProfileDataBucket> = {};
  for (const p of DEFAULT_PROFILES) {
    buckets[p.id] = createDefaultBucket();
  }
  return {
    activeProfileId: DEFAULT_PROFILES[0].id,
    compactRail: false,
    profiles: DEFAULT_PROFILES,
    buckets,
  };
}

export function useProfilesStore(onNotify?: (msg: string) => void) {
  const [state, setState] = useState<PersistedLocalState>(() => loadLocalState());
  const [user, setUser] = useState<User | null>(null);
  const [authReady, setAuthReady] = useState(false);
  const [syncing, setSyncing] = useState(false);
  const [youtubeSyncing, setYoutubeSyncing] = useState(false);
  const [youtubeConnected, setYoutubeConnected] = useState(false);
  const [ratingsMap, setRatingsMap] = useState<Record<string, UserVideoRating>>({});
  const youtubeTokenRef = useRef<{ token: string; expiresAt: number } | null>(null);

  const stateRef = useRef(state);
  stateRef.current = state;
  const debounceTimers = useRef<Record<string, ReturnType<typeof setTimeout>>>({});
  const pendingExtPatchesRef = useRef<Record<string, Partial<ProfileExtensions>>>({});
  const onNotifyRef = useRef(onNotify);
  onNotifyRef.current = onNotify;

  const clearAllDebounceTimers = useCallback(() => {
    for (const key of Object.keys(debounceTimers.current)) {
      clearTimeout(debounceTimers.current[key]);
      delete debounceTimers.current[key];
    }
    pendingExtPatchesRef.current = {};
  }, []);

  // Clear pending debounce timers on unmount
  useEffect(() => {
    return () => {
      clearAllDebounceTimers();
    };
  }, [clearAllDebounceTimers]);

  // Persist local cache whenever state updates
  useEffect(() => {
    try {
      localStorage.setItem(LOCAL_STORAGE_KEY, JSON.stringify(state));
    } catch {
      // storage quota full
    }
  }, [state]);

  const activeProfile = useMemo(() => {
    return state.profiles.find((p) => p.id === state.activeProfileId) || state.profiles[0];
  }, [state.profiles, state.activeProfileId]);

  const activeBucket = useMemo(() => {
    return state.buckets[activeProfile.id] || createDefaultBucket();
  }, [state.buckets, activeProfile.id]);

  // Dynamically apply active profile's Dark Cinema accent color token globally
  useEffect(() => {
    const theme = ACCENT_THEMES[activeProfile.accentColor] || ACCENT_THEMES.crimson;
    document.documentElement.style.setProperty('--primary', theme.hex);
    document.documentElement.style.setProperty('--primary-hover', theme.hoverHex);
  }, [activeProfile.accentColor]);

  const notifySyncError = useCallback((error: unknown, op: OperationType, path: string | null) => {
    const msg = reportFirestoreError(error, op, path);
    onNotifyRef.current?.(msg);
  }, []);

  const upsertUserSettings = useCallback(
    async (uid: string, patch: { activeProfileId?: string; compactRail?: boolean }) => {
      const userRef = doc(db, 'users', uid);
      try {
        await updateDoc(userRef, {
          ...patch,
          updatedAt: serverTimestamp(),
        });
      } catch {
        try {
          await setDoc(userRef, {
            ownerId: uid,
            activeProfileId: sanitizeId(patch.activeProfileId || stateRef.current.activeProfileId),
            compactRail: patch.compactRail ?? stateRef.current.compactRail,
            updatedAt: serverTimestamp(),
          });
        } catch (err) {
          notifySyncError(err, OperationType.WRITE, `users/${uid}`);
        }
      }
    },
    [notifySyncError]
  );

  const syncBucketToCloud = useCallback(
    async (uid: string, profileId: string, bucket: ProfileDataBucket | undefined) => {
      if (!bucket) return;
      const tasks: Array<Promise<unknown>> = [];

      for (const sub of bucket.subscriptions.slice(0, 50)) {
        const cid = sanitizeId(sub.channelId);
        tasks.push(
          setDoc(doc(db, `users/${uid}/profiles/${profileId}/subscriptions`, cid), {
            ownerId: uid,
            profileId,
            channelId: cid,
            name: (sub.name || 'Channel').slice(0, 120),
            url: sub.url.slice(0, 300),
            thumbnail: sub.thumbnail.slice(0, 300),
            subscribedAt: serverTimestamp(),
          }).catch(() => {})
        );
      }

      for (const pl of bucket.playlists.slice(0, 30)) {
        if (pl.isWatchLater && pl.items.length === 0) continue;
        const plId = sanitizeId(pl.id);
        const plRef = doc(db, `users/${uid}/profiles/${profileId}/playlists`, plId);
        tasks.push(
          getDoc(plRef)
            .then((snap) =>
              snap.exists()
                ? updateDoc(plRef, { items: pl.items.slice(0, 100), updatedAt: serverTimestamp() })
                : setDoc(plRef, {
                    ownerId: uid,
                    profileId,
                    name: (pl.name || 'Playlist').slice(0, 80),
                    isWatchLater: pl.isWatchLater,
                    items: pl.items.slice(0, 100),
                    createdAt: serverTimestamp(),
                    updatedAt: serverTimestamp(),
                  })
            )
            .catch(() => {})
        );
      }

      for (const h of bucket.history.slice(0, 40)) {
        if (!VIDEO_ID_RE.test(h.videoId)) continue;
        const hRef = doc(db, `users/${uid}/profiles/${profileId}/history`, h.videoId);
        tasks.push(
          setDoc(hRef, {
            ownerId: uid,
            profileId,
            videoId: h.videoId,
            title: (h.title || 'YouTube Video').slice(0, 200),
            channelName: (h.channelName || 'YouTube').slice(0, 120),
            channelId: h.channelId.slice(0, 64),
            thumbnail: h.thumbnail.slice(0, 300),
            durationSec: Math.max(0, Math.min(86400, Math.floor(h.durationSec))),
            lastPositionSec: Math.max(0, Math.min(86400, Math.floor(h.lastPositionSec))),
            notes: h.notes.slice(0, 20),
            updatedAt: serverTimestamp(),
          }).catch(() => {})
        );
      }

      await Promise.all(tasks);
    },
    []
  );

  // Load bucket subcollections for active profile from Firestore when signed in
  const loadCloudBucket = useCallback(
    async (uid: string, profileId: string) => {
      const subsPath = `users/${uid}/profiles/${profileId}/subscriptions`;
      const plPath = `users/${uid}/profiles/${profileId}/playlists`;
      const histPath = `users/${uid}/profiles/${profileId}/history`;

      try {
        const [subsSnap, plSnap, histSnap] = await Promise.all([
          getDocs(query(collection(db, subsPath), where('ownerId', '==', uid), where('profileId', '==', profileId), limit(50))),
          getDocs(query(collection(db, plPath), where('ownerId', '==', uid), where('profileId', '==', profileId), limit(30))),
          getDocs(query(collection(db, histPath), where('ownerId', '==', uid), where('profileId', '==', profileId), limit(40))),
        ]);

        const subscriptions: ChannelSubscription[] = subsSnap.docs.map((d) => {
          const data = d.data();
          return {
            channelId: String(data.channelId || d.id),
            name: String(data.name || ''),
            url: String(data.url || ''),
            thumbnail: String(data.thumbnail || ''),
          };
        });

        const playlists: ProfilePlaylist[] = plSnap.docs.map((d) => {
          const data = d.data();
          return {
            id: d.id,
            name: String(data.name || 'Playlist'),
            isWatchLater: Boolean(data.isWatchLater),
            items: Array.isArray(data.items) ? (data.items as CompactPlaylistVideo[]) : [],
          };
        });

        if (!playlists.some((pl) => pl.isWatchLater)) {
          playlists.unshift({ id: 'watch-later', name: 'Tonton Nanti', isWatchLater: true, items: [] });
        }

        const history: WatchHistoryEntry[] = histSnap.docs
          .map((d) => {
            const data = d.data();
            const ts = data.updatedAt?.toMillis ? data.updatedAt.toMillis() : Date.now();
            return {
              videoId: String(data.videoId || d.id),
              title: String(data.title || ''),
              channelName: String(data.channelName || ''),
              channelId: String(data.channelId || ''),
              thumbnail: String(data.thumbnail || ''),
              durationSec: Number(data.durationSec || 0),
              lastPositionSec: Number(data.lastPositionSec || 0),
              notes: Array.isArray(data.notes) ? (data.notes as TimestampNote[]) : [],
              updatedAtMs: ts,
            };
          })
          .sort((a, b) => b.updatedAtMs - a.updatedAtMs);

        setState((prev) => ({
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: { subscriptions, playlists, history },
          },
        }));
      } catch (error) {
        notifySyncError(error, OperationType.LIST, subsPath);
      }
    },
    [notifySyncError]
  );

  // Auth listener & initial cloud hydration
  useEffect(() => {
    const unsub = onAuthStateChanged(auth, async (firebaseUser) => {
      setUser(firebaseUser);
      setAuthReady(true);
      if (!firebaseUser) return;

      setSyncing(true);
      const uid = firebaseUser.uid;
      const profilesPath = `users/${uid}/profiles`;

      try {
        const [userDocSnap, profilesSnap] = await Promise.all([
          getDoc(doc(db, 'users', uid)),
          getDocs(query(collection(db, profilesPath), where('ownerId', '==', uid), limit(20))),
        ]);

        if (profilesSnap.empty) {
          const snapshot = stateRef.current;
          const seedProfiles = snapshot.profiles.slice(0, 8);
          await Promise.all(
            seedProfiles.map((prof) =>
              setDoc(doc(db, profilesPath, sanitizeId(prof.id)), {
                ownerId: uid,
                name: prof.name.slice(0, 40),
                avatarKey: prof.avatarKey,
                accentColor: prof.accentColor,
                shortcutIndex: prof.shortcutIndex,
                homeTopic: prof.homeTopic.slice(0, 80),
                adFreeStreamPreferred: prof.adFreeStreamPreferred,
                sponsorBlockEnabled: prof.sponsorBlockEnabled,
                sponsorCategories: prof.sponsorCategories.slice(0, 8),
                hideShorts: prof.hideShorts,
                hideComments: prof.hideComments,
                hideRelated: prof.hideRelated,
                showDislikes: prof.showDislikes,
                defaultSpeed: prof.defaultSpeed,
                audioMode: prof.audioMode,
                ambilightEnabled: prof.ambilightEnabled,
                focusTimerMinutes: prof.focusTimerMinutes,
                sponsorSkippedSec: prof.sponsorSkippedSec,
                sponsorSkippedCount: prof.sponsorSkippedCount,
                createdAt: serverTimestamp(),
                updatedAt: serverTimestamp(),
              })
            )
          );
          await Promise.all(
            seedProfiles.map((prof) =>
              syncBucketToCloud(uid, sanitizeId(prof.id), snapshot.buckets[prof.id])
            )
          );
          await setDoc(doc(db, 'users', uid), {
            ownerId: uid,
            activeProfileId: sanitizeId(seedProfiles[0].id),
            compactRail: snapshot.compactRail,
            updatedAt: serverTimestamp(),
          });
          onNotifyRef.current?.('Profil & koleksi tersinkron ke Cloud');
        } else {
          const cloudProfiles: YouTubeProfile[] = profilesSnap.docs
            .map((d, idx) => hydrateProfile({ ...d.data(), id: d.id } as Partial<YouTubeProfile>, idx))
            .sort((a, b) => a.shortcutIndex - b.shortcutIndex);

          const userData = userDocSnap.exists() ? userDocSnap.data() : null;
          const nextActiveId =
            userData && cloudProfiles.some((p) => p.id === userData.activeProfileId)
              ? String(userData.activeProfileId)
              : cloudProfiles[0].id;

          setState((prev) => ({
            ...prev,
            profiles: cloudProfiles,
            activeProfileId: nextActiveId,
            compactRail: userData ? Boolean(userData.compactRail) : prev.compactRail,
          }));

          await loadCloudBucket(uid, nextActiveId);
        }
      } catch (error) {
        notifySyncError(error, OperationType.GET, profilesPath);
      } finally {
        setSyncing(false);
      }
    });
    return unsub;
  }, [loadCloudBucket, notifySyncError, syncBucketToCloud]);

  const socialLoginInitializedRef = useRef(false);

  const signInWithGoogle = useCallback(async () => {
    if (Capacitor.isNativePlatform()) {
      if (!googleWebClientId) {
        onNotify?.('Konfigurasi Google Client ID belum tersedia');
        return;
      }
      try {
        if (!socialLoginInitializedRef.current) {
          await SocialLogin.initialize({
            google: {
              webClientId: googleWebClientId,
              mode: 'online',
              skipAuthOnlyAuthorizationAfterSignIn: true,
            },
          });
          socialLoginInitializedRef.current = true;
        }

        const res = await SocialLogin.login({
          provider: 'google',
          options: {},
        });

        const idToken =
          res.result.responseType === 'online' ? res.result.idToken : null;
        if (!idToken) {
          onNotify?.('Token Google tidak diterima · coba lagi');
          return;
        }

        const credential = GoogleAuthProvider.credential(idToken);
        await signInWithCredential(auth, credential);
        onNotify?.('Berhasil masuk dengan Akun Google');
      } catch (err) {
        const code =
          typeof err === 'object' && err !== null && 'code' in err
            ? String((err as { code?: unknown }).code || '')
            : '';
        const message = err instanceof Error ? err.message : String(err || '');
        const combined = `${code} ${message}`.trim();
        const lower = combined.toLowerCase();
        if (
          lower.includes('cancel') ||
          lower.includes('user_cancelled') ||
          lower.includes('dismiss')
        ) {
          return;
        }
        if (
          lower.includes('28444') ||
          lower.includes('developer console') ||
          lower.includes('developer_error') ||
          lower.includes('google cloud oauth is not configured')
        ) {
          onNotify?.('SHA-1 APK belum didaftarkan di Firebase Console');
          return;
        }
        if (lower.includes('operation-not-allowed')) {
          onNotify?.('Aktifkan provider Google di Firebase Authentication dulu');
          return;
        }
        if (lower.includes('nocredential') || lower.includes('no credential')) {
          onNotify?.('Tambahkan akun Google di pengaturan HP terlebih dahulu');
          return;
        }
        console.error('[VeloTube Native Google Sign-In]', err);
        const detail = (code || message).replace(/\s+/g, ' ').slice(0, 80);
        onNotify?.(detail ? `Login Google gagal: ${detail}` : 'Login Google gagal');
      }
      return;
    }

    try {
      await signInWithPopup(auth, googleProvider);
      onNotify?.('Terhubung ke Firebase Cloud');
    } catch (err) {
      const message = err instanceof Error ? err.message : 'Gagal masuk Google';
      if (!message.includes('popup-closed-by-user')) {
        onNotify?.('Login Google dibatalkan atau gagal');
      }
    }
  }, [onNotify]);

  const logout = useCallback(async () => {
    clearAllDebounceTimers();
    youtubeTokenRef.current = null;
    setYoutubeConnected(false);
    setRatingsMap({});
    if (Capacitor.isNativePlatform()) {
      await SocialLogin.logout({ provider: 'google' }).catch(() => undefined);
    }
    await signOut(auth);
    try {
      localStorage.removeItem(LOCAL_STORAGE_KEY);
    } catch {
      // ignore storage errors
    }
    setState(createInitialLocalState());
    onNotify?.('Keluar · Mode lokal bersih aktif');
  }, [clearAllDebounceTimers, onNotify]);

  const acquireYouTubeAccessToken = useCallback(
    async (forceRefresh = false): Promise<string | null> => {
      const cached = youtubeTokenRef.current;
      if (!forceRefresh && cached && cached.expiresAt > Date.now() + 60_000) {
        return cached.token;
      }

      let accessToken: string | null = null;

      if (Capacitor.isNativePlatform()) {
        if (!googleWebClientId) {
          onNotify?.('Konfigurasi Google Client ID belum tersedia');
          return null;
        }
        if (!socialLoginInitializedRef.current) {
          await SocialLogin.initialize({
            google: {
              webClientId: googleWebClientId,
              mode: 'online',
              skipAuthOnlyAuthorizationAfterSignIn: true,
            },
          });
          socialLoginInitializedRef.current = true;
        }

        const res = await SocialLogin.login({
          provider: 'google',
          options: {
            scopes: [YOUTUBE_FULL_SCOPE],
            forceRefreshToken: forceRefresh,
          },
        });

        if (res.result.responseType === 'online') {
          accessToken = res.result.accessToken?.token || null;
          if (!auth.currentUser && res.result.idToken) {
            await signInWithCredential(auth, GoogleAuthProvider.credential(res.result.idToken));
          }
        }
      } else {
        const ytProvider = new GoogleAuthProvider();
        ytProvider.addScope(YOUTUBE_FULL_SCOPE);
        ytProvider.setCustomParameters({ prompt: forceRefresh ? 'consent select_account' : 'select_account' });
        const result = await signInWithPopup(auth, ytProvider);
        const cred = GoogleAuthProvider.credentialFromResult(result);
        accessToken = cred?.accessToken || null;
      }

      if (accessToken) {
        youtubeTokenRef.current = {
          token: accessToken,
          expiresAt: Date.now() + 45 * 60 * 1000,
        };
        setYoutubeConnected(true);
      }
      return accessToken;
    },
    [onNotify]
  );

  const syncYouTubeAccount = useCallback(async () => {
    if (youtubeSyncing) return;
    setYoutubeSyncing(true);
    try {
      const accessToken = await acquireYouTubeAccessToken(true);
      if (!accessToken) {
        onNotify?.('Token izin YouTube tidak diterima · izinkan akses YouTube lalu coba lagi');
        return;
      }

      onNotify?.('Menarik playlist & langganan dari YouTube...');
      const imported = await fetchYouTubeAccountData(accessToken);

      const profileId = activeProfile.id;
      const currentBucket = stateRef.current.buckets[profileId] || createDefaultBucket();
      const mergedPlaylists = mergeSyncedPlaylists(currentBucket.playlists, imported.playlists);
      const mergedSubscriptions = mergeSyncedSubscriptions(
        currentBucket.subscriptions,
        imported.subscriptions
      );

      const nextBucket: ProfileDataBucket = {
        ...currentBucket,
        playlists: mergedPlaylists,
        subscriptions: mergedSubscriptions,
      };

      setState((prev) => ({
        ...prev,
        buckets: {
          ...prev.buckets,
          [profileId]: nextBucket,
        },
      }));

      const activeUid = auth.currentUser?.uid || user?.uid;
      if (activeUid) {
        await syncBucketToCloud(activeUid, sanitizeId(profileId), nextBucket);
      }

      onNotify?.(
        `Sinkron YouTube selesai: ${imported.playlists.length} playlist & ${imported.subscriptions.length} channel`
      );
    } catch (err) {
      if (err instanceof YouTubeApiSyncError) {
        if (err.code === 'UNAUTHORIZED') {
          youtubeTokenRef.current = null;
          setYoutubeConnected(false);
        }
        onNotify?.(err.message);
        return;
      }
      const code =
        typeof err === 'object' && err !== null && 'code' in err
          ? String((err as { code?: unknown }).code || '')
          : '';
      const message = err instanceof Error ? err.message : String(err || '');
      const lower = `${code} ${message}`.toLowerCase();
      if (
        lower.includes('cancel') ||
        lower.includes('user_cancelled') ||
        lower.includes('popup-closed-by-user') ||
        lower.includes('dismiss')
      ) {
        return;
      }
      console.error('[VeloTube YouTube Sync]', err);
      const detail = (code || message).replace(/\s+/g, ' ').slice(0, 80);
      onNotify?.(detail ? `Sinkron YouTube gagal: ${detail}` : 'Sinkron YouTube gagal');
    } finally {
      setYoutubeSyncing(false);
    }
  }, [youtubeSyncing, acquireYouTubeAccessToken, activeProfile.id, user, syncBucketToCloud, onNotify]);

  const loadVideoRating = useCallback(async (videoId: string) => {
    const cached = youtubeTokenRef.current;
    if (!cached || cached.expiresAt <= Date.now()) return;
    try {
      const rating = await getYouTubeVideoRating(cached.token, videoId);
      setRatingsMap((prev) => ({ ...prev, [videoId]: rating }));
    } catch {
      // silent background check
    }
  }, []);

  const rateVideo = useCallback(
    async (videoId: string, rating: UserVideoRating) => {
      const prevRating = ratingsMap[videoId] || 'none';
      setRatingsMap((prev) => ({ ...prev, [videoId]: rating }));
      try {
        const token = await acquireYouTubeAccessToken(false);
        if (!token) {
          setRatingsMap((prev) => ({ ...prev, [videoId]: prevRating }));
          onNotify?.('Masuk & izinkan akses YouTube untuk menyukai video');
          return;
        }
        await rateYouTubeVideo(token, videoId, rating);
        onNotify?.(
          rating === 'like'
            ? 'Disukai di akun YouTube Anda'
            : rating === 'dislike'
              ? 'Ditandai tidak suka di YouTube'
              : 'Penilaian dihapus dari YouTube'
        );
      } catch (err) {
        setRatingsMap((prev) => ({ ...prev, [videoId]: prevRating }));
        if (err instanceof YouTubeApiSyncError) {
          if (err.code === 'UNAUTHORIZED') {
            youtubeTokenRef.current = null;
            setYoutubeConnected(false);
          }
          onNotify?.(err.message);
          return;
        }
        const msg = err instanceof Error ? err.message : '';
        if (!msg.toLowerCase().includes('cancel')) {
          onNotify?.('Gagal menyinkronkan Like/Dislike ke YouTube');
        }
      }
    },
    [ratingsMap, acquireYouTubeAccessToken, onNotify]
  );

  const postComment = useCallback(
    async (videoId: string, text: string): Promise<YouTubeComment | null> => {
      const clean = text.trim();
      if (!clean) return null;
      try {
        const token = await acquireYouTubeAccessToken(false);
        if (!token) {
          onNotify?.('Masuk & izinkan akses YouTube untuk menulis komentar');
          return null;
        }
        const created = await postYouTubeComment(token, videoId, clean);
        onNotify?.('Komentar berhasil dikirim ke YouTube');
        return created;
      } catch (err) {
        if (err instanceof YouTubeApiSyncError) {
          if (err.code === 'UNAUTHORIZED') {
            youtubeTokenRef.current = null;
            setYoutubeConnected(false);
          }
          onNotify?.(err.message);
          return null;
        }
        const msg = err instanceof Error ? err.message : '';
        if (!msg.toLowerCase().includes('cancel')) {
          onNotify?.('Gagal mengirim komentar ke YouTube');
        }
        return null;
      }
    },
    [acquireYouTubeAccessToken, onNotify]
  );

  const replyToComment = useCallback(
    async (parentId: string, text: string): Promise<YouTubeComment | null> => {
      const clean = text.trim();
      if (!clean || !parentId.trim()) return null;
      try {
        const token = await acquireYouTubeAccessToken(false);
        if (!token) {
          onNotify?.('Masuk & izinkan akses YouTube untuk membalas komentar');
          return null;
        }
        const reply = await replyToYouTubeComment(token, parentId, clean);
        onNotify?.('Balasan berhasil dikirim ke YouTube');
        return reply;
      } catch (err) {
        if (err instanceof YouTubeApiSyncError) {
          if (err.code === 'UNAUTHORIZED') {
            youtubeTokenRef.current = null;
            setYoutubeConnected(false);
          }
          onNotify?.(err.message);
          return null;
        }
        const msg = err instanceof Error ? err.message : '';
        if (!msg.toLowerCase().includes('cancel')) {
          onNotify?.('Gagal mengirim balasan ke YouTube');
        }
        return null;
      }
    },
    [acquireYouTubeAccessToken, onNotify]
  );

  const switchProfile = useCallback(
    (profileId: string) => {
      const target = state.profiles.find((p) => p.id === profileId);
      if (!target || target.id === state.activeProfileId) return;

      setState((prev) => ({
        ...prev,
        activeProfileId: profileId,
        buckets: prev.buckets[profileId]
          ? prev.buckets
          : { ...prev.buckets, [profileId]: createDefaultBucket() },
      }));
      onNotify?.(`Profil: ${target.name}`);

      if (user) {
        void loadCloudBucket(user.uid, profileId);
        void upsertUserSettings(user.uid, { activeProfileId: profileId });
      }
    },
    [state.profiles, state.activeProfileId, user, loadCloudBucket, upsertUserSettings, onNotify]
  );

  // Alt+1..9 instant profile switching
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (!e.altKey || e.ctrlKey || e.metaKey) return;
      const num = parseInt(e.key, 10);
      if (num >= 1 && num <= 9) {
        const target = state.profiles[num - 1];
        if (target) {
          e.preventDefault();
          switchProfile(target.id);
        }
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [state.profiles, switchProfile]);

  const toggleCompactRail = useCallback(() => {
    const next = !stateRef.current.compactRail;
    setState((prev) => ({ ...prev, compactRail: next }));
    if (user) {
      void upsertUserSettings(user.uid, { compactRail: next });
    }
  }, [user, upsertUserSettings]);

  const createProfile = useCallback(
    async (input: {
      name: string;
      avatarKey: AvatarKey;
      accentColor?: AccentKey;
      homeTopic: string;
      preset?: 'focus' | 'music' | 'standard';
    }) => {
      const cleanName = input.name.trim().slice(0, 40);
      if (!cleanName) return;
      const id = sanitizeId(`prof-${Date.now()}`);
      const shortcutIndex = getNextShortcutIndex(stateRef.current.profiles);
      const isFocus = input.preset === 'focus';
      const isMusic = input.preset === 'music';

      const newProfile: YouTubeProfile = {
        id,
        name: cleanName,
        avatarKey: input.avatarKey,
        accentColor: input.accentColor || (isFocus ? 'amber' : isMusic ? 'violet' : 'crimson'),
        shortcutIndex,
        homeTopic: input.homeTopic.trim().slice(0, 80) || 'trending indonesia',
        adFreeStreamPreferred: true,
        sponsorBlockEnabled: true,
        sponsorCategories: isMusic
          ? ['sponsor', 'intro', 'outro', 'music_offtopic']
          : ['sponsor', 'selfpromo', 'interaction', 'intro', 'outro'],
        hideShorts: true,
        hideComments: isFocus || isMusic,
        hideRelated: isFocus,
        showDislikes: true,
        defaultSpeed: isFocus ? 1.25 : 1,
        audioMode: isMusic,
        ambilightEnabled: !isFocus,
        focusTimerMinutes: isFocus ? 30 : 0,
        sponsorSkippedSec: 0,
        sponsorSkippedCount: 0,
      };

      setState((prev) => ({
        ...prev,
        activeProfileId: id,
        profiles: [...prev.profiles, newProfile],
        buckets: { ...prev.buckets, [id]: createDefaultBucket() },
      }));
      onNotify?.(`Profil "${cleanName}" dibuat`);

      if (user) {
        const path = `users/${user.uid}/profiles/${id}`;
        try {
          await setDoc(doc(db, `users/${user.uid}/profiles`, id), {
            ownerId: user.uid,
            name: newProfile.name,
            avatarKey: newProfile.avatarKey,
            accentColor: newProfile.accentColor,
            shortcutIndex: newProfile.shortcutIndex,
            homeTopic: newProfile.homeTopic,
            adFreeStreamPreferred: newProfile.adFreeStreamPreferred,
            sponsorBlockEnabled: newProfile.sponsorBlockEnabled,
            sponsorCategories: newProfile.sponsorCategories,
            hideShorts: newProfile.hideShorts,
            hideComments: newProfile.hideComments,
            hideRelated: newProfile.hideRelated,
            showDislikes: newProfile.showDislikes,
            defaultSpeed: newProfile.defaultSpeed,
            audioMode: newProfile.audioMode,
            ambilightEnabled: newProfile.ambilightEnabled,
            focusTimerMinutes: newProfile.focusTimerMinutes,
            sponsorSkippedSec: 0,
            sponsorSkippedCount: 0,
            createdAt: serverTimestamp(),
            updatedAt: serverTimestamp(),
          });
          await upsertUserSettings(user.uid, { activeProfileId: id });
        } catch (error) {
          notifySyncError(error, OperationType.CREATE, path);
        }
      }
    },
    [user, onNotify, upsertUserSettings, notifySyncError]
  );

  const updateProfileMeta = useCallback(
    async (
      profileId: string,
      patch: { name: string; avatarKey: AvatarKey; accentColor: AccentKey; homeTopic: string }
    ) => {
      const cleanName = patch.name.trim().slice(0, 40);
      const cleanTopic = patch.homeTopic.trim().slice(0, 80) || 'trending indonesia';
      if (!cleanName) return;

      setState((prev) => ({
        ...prev,
        profiles: prev.profiles.map((p) =>
          p.id === profileId
            ? {
                ...p,
                name: cleanName,
                avatarKey: patch.avatarKey,
                accentColor: patch.accentColor,
                homeTopic: cleanTopic,
              }
            : p
        ),
      }));
      onNotify?.(`Profil "${cleanName}" diperbarui`);

      if (user) {
        const path = `users/${user.uid}/profiles/${profileId}`;
        try {
          await updateDoc(doc(db, `users/${user.uid}/profiles`, profileId), {
            name: cleanName,
            avatarKey: patch.avatarKey,
            accentColor: patch.accentColor,
            homeTopic: cleanTopic,
            updatedAt: serverTimestamp(),
          });
        } catch (error) {
          notifySyncError(error, OperationType.UPDATE, path);
        }
      }
    },
    [user, onNotify, notifySyncError]
  );

  const deleteProfile = useCallback(
    async (profileId: string) => {
      if (state.profiles.length <= 1) {
        onNotify?.('Minimal harus ada 1 profil aktif');
        return;
      }
      const remaining = state.profiles.filter((p) => p.id !== profileId);
      const nextActive = state.activeProfileId === profileId ? remaining[0].id : state.activeProfileId;

      setState((prev) => {
        const nextBuckets = { ...prev.buckets };
        delete nextBuckets[profileId];
        return {
          ...prev,
          profiles: remaining,
          activeProfileId: nextActive,
          buckets: nextBuckets,
        };
      });
      onNotify?.('Profil dihapus');

      if (user) {
        const uid = user.uid;
        const path = `users/${uid}/profiles/${profileId}`;
        try {
          // Delete subcollection documents first so no orphaned documents remain
          const subNames = ['subscriptions', 'playlists', 'history'] as const;
          await Promise.all(
            subNames.map(async (subName) => {
              const subPath = `${path}/${subName}`;
              const snap = await getDocs(
                query(collection(db, subPath), where('ownerId', '==', uid), where('profileId', '==', profileId), limit(100))
              );
              await Promise.all(snap.docs.map((d) => deleteDoc(d.ref)));
            })
          );
          await deleteDoc(doc(db, `users/${uid}/profiles`, profileId));
          await upsertUserSettings(uid, { activeProfileId: nextActive });
        } catch (error) {
          notifySyncError(error, OperationType.DELETE, path);
        }
      }
    },
    [state.profiles, state.activeProfileId, user, onNotify, upsertUserSettings, notifySyncError]
  );

  const updateProfileExtensions = useCallback(
    (patch: Partial<ProfileExtensions>) => {
      const profileId = activeProfile.id;
      setState((prev) => ({
        ...prev,
        profiles: prev.profiles.map((p) => (p.id === profileId ? { ...p, ...patch } : p)),
      }));

      if (user) {
        // Merge rapid sequential patches so none are dropped during debounce window
        pendingExtPatchesRef.current[profileId] = {
          ...(pendingExtPatchesRef.current[profileId] || {}),
          ...patch,
        };
        const timerKey = `ext:${profileId}`;
        if (debounceTimers.current[timerKey]) {
          clearTimeout(debounceTimers.current[timerKey]);
        }
        const uid = user.uid;
        debounceTimers.current[timerKey] = setTimeout(() => {
          delete debounceTimers.current[timerKey];
          const mergedPatch = pendingExtPatchesRef.current[profileId];
          delete pendingExtPatchesRef.current[profileId];
          if (!mergedPatch) return;

          const path = `users/${uid}/profiles/${profileId}`;
          const safePatch: Record<string, unknown> = { updatedAt: serverTimestamp() };
          const allowedKeys: Array<keyof ProfileExtensions> = [
            'adFreeStreamPreferred',
            'sponsorBlockEnabled',
            'sponsorCategories',
            'hideShorts',
            'hideComments',
            'hideRelated',
            'showDislikes',
            'defaultSpeed',
            'audioMode',
            'ambilightEnabled',
            'focusTimerMinutes',
          ];
          for (const k of allowedKeys) {
            if (mergedPatch[k] !== undefined) {
              safePatch[k] = mergedPatch[k];
            }
          }
          updateDoc(doc(db, `users/${uid}/profiles`, profileId), safePatch).catch((err) =>
            notifySyncError(err, OperationType.UPDATE, path)
          );
        }, 650);
      }
    },
    [activeProfile.id, user, notifySyncError]
  );

  // Persist cumulative SponsorBlock time-saved telemetry per profile (deterministic stateRef, no setState mutation)
  const recordSponsorSaved = useCallback(
    (savedSec: number) => {
      if (savedSec <= 0) return;
      const profileId = activeProfile.id;
      const currentProf = stateRef.current.profiles.find((p) => p.id === profileId);
      const nextSec = Math.min(10_000_000, (currentProf?.sponsorSkippedSec || 0) + savedSec);
      const nextCount = Math.min(1_000_000, (currentProf?.sponsorSkippedCount || 0) + 1);

      setState((prev) => ({
        ...prev,
        profiles: prev.profiles.map((p) =>
          p.id === profileId ? { ...p, sponsorSkippedSec: nextSec, sponsorSkippedCount: nextCount } : p
        ),
      }));

      if (user) {
        const uid = user.uid;
        const timerKey = `sbstat:${profileId}`;
        if (debounceTimers.current[timerKey]) clearTimeout(debounceTimers.current[timerKey]);
        debounceTimers.current[timerKey] = setTimeout(() => {
          delete debounceTimers.current[timerKey];
          const latestProf = stateRef.current.profiles.find((p) => p.id === profileId);
          updateDoc(doc(db, `users/${uid}/profiles`, profileId), {
            sponsorSkippedSec: latestProf?.sponsorSkippedSec ?? nextSec,
            sponsorSkippedCount: latestProf?.sponsorSkippedCount ?? nextCount,
            updatedAt: serverTimestamp(),
          }).catch((err) => notifySyncError(err, OperationType.UPDATE, `users/${uid}/profiles/${profileId}`));
        }, 1200);
      }
    },
    [activeProfile.id, user, notifySyncError]
  );

  // Export & Import Profiles JSON Backup
  const exportProfilesJson = useCallback(() => {
    const payload = {
      app: 'VeloTube',
      version: 1,
      exportedAt: new Date().toISOString(),
      profiles: state.profiles,
      buckets: state.buckets,
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `velotube-profiles-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
    onNotify?.('Backup profil JSON diunduh');
  }, [state.profiles, state.buckets, onNotify]);

  const importProfilesJson = useCallback(
    async (rawText: string) => {
      try {
        const parsed = JSON.parse(rawText) as {
          profiles?: Array<Partial<YouTubeProfile>>;
          buckets?: Record<string, Partial<ProfileDataBucket>>;
        };
        if (!Array.isArray(parsed.profiles) || parsed.profiles.length === 0) {
          onNotify?.('Format file JSON profil tidak valid');
          return false;
        }

        const seenProfileIds = new Set<string>();
        const sanitizedProfiles: YouTubeProfile[] = [];
        for (const rawProf of parsed.profiles.slice(0, 12)) {
          const hydrated = hydrateProfile(rawProf, sanitizedProfiles.length);
          if (seenProfileIds.has(hydrated.id)) continue;
          seenProfileIds.add(hydrated.id);
          sanitizedProfiles.push({ ...hydrated, shortcutIndex: sanitizedProfiles.length + 1 });
        }
        if (sanitizedProfiles.length === 0) {
          onNotify?.('Tidak ada profil valid dalam file JSON');
          return false;
        }

        const sanitizedBuckets: Record<string, ProfileDataBucket> = {};
        for (const p of sanitizedProfiles) {
          const b = parsed.buckets?.[p.id];
          const subscriptions = Array.isArray(b?.subscriptions)
            ? b.subscriptions
                .map(sanitizeSubscription)
                .filter((s): s is ChannelSubscription => s !== null)
                .slice(0, 50)
            : [];
          const playlists = Array.isArray(b?.playlists)
            ? b.playlists
                .map((pl, idx) => sanitizePlaylist(pl, idx))
                .filter((pl): pl is ProfilePlaylist => pl !== null)
                .slice(0, 30)
            : [];
          if (!playlists.some((pl) => pl.isWatchLater)) {
            playlists.unshift({ id: 'watch-later', name: 'Tonton Nanti', isWatchLater: true, items: [] });
          }
          const history = Array.isArray(b?.history)
            ? b.history
                .map(sanitizeHistoryEntry)
                .filter((h): h is WatchHistoryEntry => h !== null)
                .slice(0, 40)
            : [];
          sanitizedBuckets[p.id] = { subscriptions, playlists, history };
        }

        setState((prev) => ({
          ...prev,
          activeProfileId: sanitizedProfiles[0].id,
          profiles: sanitizedProfiles,
          buckets: sanitizedBuckets,
        }));

        if (user) {
          const uid = user.uid;
          await Promise.all(
            sanitizedProfiles.map(async (prof) => {
              const pid = sanitizeId(prof.id);
              const ref = doc(db, `users/${uid}/profiles`, pid);
              try {
                const snap = await getDoc(ref);
                if (snap.exists()) {
                  // Comply with firestore.rules update groups (meta, extensions, stats separately)
                  await updateDoc(ref, {
                    name: prof.name,
                    avatarKey: prof.avatarKey,
                    accentColor: prof.accentColor,
                    shortcutIndex: prof.shortcutIndex,
                    homeTopic: prof.homeTopic,
                    updatedAt: serverTimestamp(),
                  });
                  await updateDoc(ref, {
                    adFreeStreamPreferred: prof.adFreeStreamPreferred,
                    sponsorBlockEnabled: prof.sponsorBlockEnabled,
                    sponsorCategories: prof.sponsorCategories,
                    hideShorts: prof.hideShorts,
                    hideComments: prof.hideComments,
                    hideRelated: prof.hideRelated,
                    showDislikes: prof.showDislikes,
                    defaultSpeed: prof.defaultSpeed,
                    audioMode: prof.audioMode,
                    ambilightEnabled: prof.ambilightEnabled,
                    focusTimerMinutes: prof.focusTimerMinutes,
                    updatedAt: serverTimestamp(),
                  });
                  await updateDoc(ref, {
                    sponsorSkippedSec: prof.sponsorSkippedSec,
                    sponsorSkippedCount: prof.sponsorSkippedCount,
                    updatedAt: serverTimestamp(),
                  });
                } else {
                  await setDoc(ref, {
                    ownerId: uid,
                    name: prof.name,
                    avatarKey: prof.avatarKey,
                    accentColor: prof.accentColor,
                    shortcutIndex: prof.shortcutIndex,
                    homeTopic: prof.homeTopic,
                    adFreeStreamPreferred: prof.adFreeStreamPreferred,
                    sponsorBlockEnabled: prof.sponsorBlockEnabled,
                    sponsorCategories: prof.sponsorCategories,
                    hideShorts: prof.hideShorts,
                    hideComments: prof.hideComments,
                    hideRelated: prof.hideRelated,
                    showDislikes: prof.showDislikes,
                    defaultSpeed: prof.defaultSpeed,
                    audioMode: prof.audioMode,
                    ambilightEnabled: prof.ambilightEnabled,
                    focusTimerMinutes: prof.focusTimerMinutes,
                    sponsorSkippedSec: prof.sponsorSkippedSec,
                    sponsorSkippedCount: prof.sponsorSkippedCount,
                    createdAt: serverTimestamp(),
                    updatedAt: serverTimestamp(),
                  });
                }
                await syncBucketToCloud(uid, pid, sanitizedBuckets[prof.id]);
              } catch (err) {
                notifySyncError(err, OperationType.WRITE, `users/${uid}/profiles/${pid}`);
              }
            })
          );
          await upsertUserSettings(uid, { activeProfileId: sanitizedProfiles[0].id });
        }

        onNotify?.(`${sanitizedProfiles.length} profil berhasil diimpor`);
        return true;
      } catch {
        onNotify?.('Gagal membaca file JSON profil');
        return false;
      }
    },
    [user, onNotify, syncBucketToCloud, upsertUserSettings, notifySyncError]
  );

  const toggleSubscription = useCallback(
    async (channel: ChannelSubscription) => {
      const profileId = activeProfile.id;
      const cleanName = (channel.name || 'Channel').trim().slice(0, 120) || 'Channel';
      const cleanChannelId = sanitizeId(channel.channelId || `ch-${cleanName.toLowerCase().replace(/\s+/g, '-')}`);
      const exists = activeBucket.subscriptions.some((s) => s.channelId === cleanChannelId);

      setState((prev) => {
        const bucket = prev.buckets[profileId] || createDefaultBucket();
        const nextSubs = exists
          ? bucket.subscriptions.filter((s) => s.channelId !== cleanChannelId)
          : [{ ...channel, name: cleanName, channelId: cleanChannelId, subscribedAtMs: Date.now() }, ...bucket.subscriptions];
        return {
          ...prev,
          buckets: { ...prev.buckets, [profileId]: { ...bucket, subscriptions: nextSubs } },
        };
      });

      onNotify?.(exists ? `Berhenti langganan ${cleanName}` : `Berlangganan ${cleanName}`);

      if (user) {
        const colPath = `users/${user.uid}/profiles/${profileId}/subscriptions`;
        try {
          if (exists) {
            await deleteDoc(doc(db, colPath, cleanChannelId));
          } else {
            await setDoc(doc(db, colPath, cleanChannelId), {
              ownerId: user.uid,
              profileId,
              channelId: cleanChannelId,
              name: cleanName,
              url: channel.url.slice(0, 300),
              thumbnail: channel.thumbnail.slice(0, 300),
              subscribedAt: serverTimestamp(),
            });
          }
        } catch (error) {
          notifySyncError(error, exists ? OperationType.DELETE : OperationType.CREATE, `${colPath}/${cleanChannelId}`);
        }
      }

      // 2-Way sync with user's YouTube.com account when YouTube OAuth token is active
      const cachedYt = youtubeTokenRef.current;
      if (
        cachedYt &&
        cachedYt.expiresAt > Date.now() &&
        /^UC[a-zA-Z0-9_-]{22}$/.test(cleanChannelId)
      ) {
        try {
          if (exists) {
            await unsubscribeYouTubeChannel(cachedYt.token, cleanChannelId);
          } else {
            await subscribeYouTubeChannel(cachedYt.token, cleanChannelId);
          }
        } catch {
          // keep local/cloud subscription even if YouTube API call fails
        }
      }
    },
    [activeProfile.id, activeBucket.subscriptions, user, onNotify, notifySyncError]
  );

  const saveVideoToPlaylist = useCallback(
    async (playlistId: string, video: VideoItem) => {
      if (!VIDEO_ID_RE.test(video.videoId)) return;
      const profileId = activeProfile.id;
      const bucket = stateRef.current.buckets[profileId] || createDefaultBucket();
      const targetPl = bucket.playlists.find((p) => p.id === playlistId) || bucket.playlists[0];
      if (!targetPl) return;

      const compact: CompactPlaylistVideo = {
        videoId: video.videoId,
        title: (video.title.trim() || 'YouTube Video').slice(0, 160),
        channelName: (video.channelName.trim() || 'YouTube').slice(0, 80),
        channelId: video.channelId.slice(0, 64),
        thumbnail: video.thumbnail.slice(0, 240),
        durationSec: Math.max(0, Math.min(86400, Math.floor(video.durationSec || 0))),
        durationLabel: video.durationLabel.slice(0, 16),
      };

      const exists = targetPl.items.some((i) => i.videoId === video.videoId);
      const nextItems = exists
        ? targetPl.items.filter((i) => i.videoId !== video.videoId)
        : [compact, ...targetPl.items].slice(0, 100);

      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: {
              ...b,
              playlists: b.playlists.map((p) => (p.id === targetPl.id ? { ...p, items: nextItems } : p)),
            },
          },
        };
      });

      onNotify?.(exists ? `Dihapus dari ${targetPl.name}` : `Disimpan ke ${targetPl.name}`);

      // 2-Way YouTube Sync for synced YouTube playlists & Disukai (YouTube)
      const ytPlaylistId = extractYouTubePlaylistId(targetPl.id);
      if (targetPl.id === 'yt-liked-videos' || ytPlaylistId) {
        const token = await acquireYouTubeAccessToken(true).catch(() => null);
        if (token) {
          try {
            if (targetPl.id === 'yt-liked-videos') {
              await rateYouTubeVideo(token, video.videoId, exists ? 'none' : 'like');
            } else if (ytPlaylistId) {
              if (exists) {
                await removeVideoFromYouTubePlaylist(token, ytPlaylistId, video.videoId);
              } else {
                await addVideoToYouTubePlaylist(token, ytPlaylistId, video.videoId);
              }
            }
            onNotify?.(
              exists
                ? `Dihapus dari ${targetPl.name} (tersinkron ke YouTube)`
                : `Disimpan ke ${targetPl.name} (tersinkron ke YouTube)`
            );
          } catch (err) {
            if (err instanceof YouTubeApiSyncError && err.code === 'UNAUTHORIZED') {
              youtubeTokenRef.current = null;
              setYoutubeConnected(false);
            }
          }
        }
      }

      if (user) {
        const colPath = `users/${user.uid}/profiles/${profileId}/playlists`;
        const ref = doc(db, colPath, sanitizeId(targetPl.id));
        try {
          const snap = await getDoc(ref);
          if (snap.exists()) {
            await updateDoc(ref, { items: nextItems, updatedAt: serverTimestamp() });
          } else {
            await setDoc(ref, {
              ownerId: user.uid,
              profileId,
              name: targetPl.name.slice(0, 80),
              isWatchLater: targetPl.isWatchLater,
              items: nextItems,
              createdAt: serverTimestamp(),
              updatedAt: serverTimestamp(),
            });
          }
        } catch (error) {
          notifySyncError(error, OperationType.WRITE, `${colPath}/${targetPl.id}`);
        }
      }
    },
    [activeProfile.id, user, onNotify, notifySyncError, acquireYouTubeAccessToken]
  );

  const createPlaylist = useCallback(
    async (name: string) => {
      const cleanName = name.trim().slice(0, 80);
      if (!cleanName) return;
      const profileId = activeProfile.id;
      let id = sanitizeId(`pl-${Date.now()}`);
      let syncedToYouTube = false;

      // If YouTube token is already active, create the playlist on YouTube too for 2-way sync
      const token = await acquireYouTubeAccessToken(true).catch(() => null);
      if (token) {
        try {
          const createdYt = await createYouTubePlaylist(token, cleanName);
          id = createdYt.localId;
          syncedToYouTube = true;
        } catch (err) {
          if (err instanceof YouTubeApiSyncError && err.code === 'UNAUTHORIZED') {
            youtubeTokenRef.current = null;
            setYoutubeConnected(false);
          }
        }
      }

      const newPl: ProfilePlaylist = { id, name: cleanName, isWatchLater: false, items: [] };

      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: { ...b, playlists: [...b.playlists, newPl] },
          },
        };
      });
      onNotify?.(
        syncedToYouTube
          ? `Playlist "${cleanName}" dibuat & tersinkron ke YouTube`
          : `Playlist "${cleanName}" dibuat`
      );

      if (user) {
        const colPath = `users/${user.uid}/profiles/${profileId}/playlists`;
        try {
          await setDoc(doc(db, colPath, id), {
            ownerId: user.uid,
            profileId,
            name: cleanName,
            isWatchLater: false,
            items: [],
            createdAt: serverTimestamp(),
            updatedAt: serverTimestamp(),
          });
        } catch (error) {
          notifySyncError(error, OperationType.CREATE, `${colPath}/${id}`);
        }
      }
    },
    [activeProfile.id, user, onNotify, notifySyncError, acquireYouTubeAccessToken]
  );

  const deletePlaylist = useCallback(
    async (playlistId: string) => {
      const profileId = activeProfile.id;
      const bucket = stateRef.current.buckets[profileId] || createDefaultBucket();
      const target = bucket.playlists.find((p) => p.id === playlistId);
      if (!target || target.isWatchLater) return;

      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: {
              ...b,
              playlists: b.playlists.filter((p) => p.id !== playlistId),
            },
          },
        };
      });
      onNotify?.(`Playlist "${target.name}" dihapus`);

      if (user) {
        const colPath = `users/${user.uid}/profiles/${profileId}/playlists`;
        try {
          await deleteDoc(doc(db, colPath, sanitizeId(playlistId)));
        } catch (error) {
          notifySyncError(error, OperationType.DELETE, `${colPath}/${playlistId}`);
        }
      }
    },
    [activeProfile.id, user, onNotify, notifySyncError]
  );

  const recordWatchHistory = useCallback(
    (video: VideoItem, positionSec: number, durationSec: number) => {
      if (!VIDEO_ID_RE.test(video.videoId)) return;
      const profileId = activeProfile.id;
      const safePos = Math.max(0, Math.min(86400, Math.floor(positionSec)));
      const safeDur = Math.max(0, Math.min(86400, Math.floor(durationSec || video.durationSec || 0)));
      const safeTitle = (video.title.trim() || 'YouTube Video').slice(0, 200);
      const safeChannel = (video.channelName.trim() || 'YouTube').slice(0, 120);

      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        const existingEntry = b.history.find((h) => h.videoId === video.videoId);
        const nextEntry: WatchHistoryEntry = {
          videoId: video.videoId,
          title: safeTitle,
          channelName: safeChannel,
          channelId: video.channelId.slice(0, 64),
          thumbnail: video.thumbnail.slice(0, 300),
          durationSec: safeDur,
          lastPositionSec: safePos,
          notes: existingEntry?.notes || [],
          updatedAtMs: Date.now(),
        };
        const filtered = b.history.filter((h) => h.videoId !== video.videoId);
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: { ...b, history: [nextEntry, ...filtered].slice(0, 40) },
          },
        };
      });

      if (user) {
        const uid = user.uid;
        const timerKey = `hist:${profileId}:${video.videoId}`;
        if (debounceTimers.current[timerKey]) {
          clearTimeout(debounceTimers.current[timerKey]);
        }
        debounceTimers.current[timerKey] = setTimeout(async () => {
          delete debounceTimers.current[timerKey];
          const colPath = `users/${uid}/profiles/${profileId}/history`;
          const ref = doc(db, colPath, video.videoId);
          try {
            const snap = await getDoc(ref);
            if (snap.exists()) {
              await updateDoc(ref, {
                lastPositionSec: safePos,
                durationSec: safeDur,
                updatedAt: serverTimestamp(),
              });
            } else {
              await setDoc(ref, {
                ownerId: uid,
                profileId,
                videoId: video.videoId,
                title: safeTitle,
                channelName: safeChannel,
                channelId: video.channelId.slice(0, 64),
                thumbnail: video.thumbnail.slice(0, 300),
                durationSec: safeDur,
                lastPositionSec: safePos,
                notes: [],
                updatedAt: serverTimestamp(),
              });
            }
          } catch (error) {
            notifySyncError(error, OperationType.WRITE, `${colPath}/${video.videoId}`);
          }
        }, 4000);
      }
    },
    [activeProfile.id, user, notifySyncError]
  );

  const addTimestampNote = useCallback(
    async (video: VideoItem, timeSec: number, text: string) => {
      const clean = text.trim().slice(0, 140);
      if (!clean || !VIDEO_ID_RE.test(video.videoId)) return;
      const profileId = activeProfile.id;
      const safeTitle = (video.title.trim() || 'YouTube Video').slice(0, 200);
      const safeChannel = (video.channelName.trim() || 'YouTube').slice(0, 120);
      const safeTime = Math.max(0, Math.min(86400, Math.floor(timeSec)));
      const newNote: TimestampNote = {
        id: `n-${Date.now()}`,
        timeSec: safeTime,
        text: clean,
      };

      // Compute deterministically from stateRef before calling setState (React 19 concurrent safe)
      const currentBucket = stateRef.current.buckets[profileId] || createDefaultBucket();
      const existingEntry = currentBucket.history.find((h) => h.videoId === video.videoId);
      const nextNotes = [...(existingEntry?.notes || []), newNote].slice(-20);

      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        const existing = b.history.find((h) => h.videoId === video.videoId);
        const nextEntry: WatchHistoryEntry = existing
          ? { ...existing, notes: nextNotes, updatedAtMs: Date.now() }
          : {
              videoId: video.videoId,
              title: safeTitle,
              channelName: safeChannel,
              channelId: video.channelId.slice(0, 64),
              thumbnail: video.thumbnail.slice(0, 300),
              durationSec: Math.max(0, Math.min(86400, Math.floor(video.durationSec || 0))),
              lastPositionSec: safeTime,
              notes: nextNotes,
              updatedAtMs: Date.now(),
            };
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: {
              ...b,
              history: [nextEntry, ...b.history.filter((h) => h.videoId !== video.videoId)].slice(0, 40),
            },
          },
        };
      });

      if (user) {
        const colPath = `users/${user.uid}/profiles/${profileId}/history`;
        const ref = doc(db, colPath, video.videoId);
        try {
          const snap = await getDoc(ref);
          if (snap.exists()) {
            await updateDoc(ref, { notes: nextNotes, updatedAt: serverTimestamp() });
          } else {
            await setDoc(ref, {
              ownerId: user.uid,
              profileId,
              videoId: video.videoId,
              title: safeTitle,
              channelName: safeChannel,
              channelId: video.channelId.slice(0, 64),
              thumbnail: video.thumbnail.slice(0, 300),
              durationSec: Math.max(0, Math.min(86400, Math.floor(video.durationSec || 0))),
              lastPositionSec: safeTime,
              notes: nextNotes,
              updatedAt: serverTimestamp(),
            });
          }
        } catch (error) {
          notifySyncError(error, OperationType.WRITE, `${colPath}/${video.videoId}`);
        }
      }
    },
    [activeProfile.id, user, notifySyncError]
  );

  const removeTimestampNote = useCallback(
    async (videoId: string, noteId: string) => {
      if (!VIDEO_ID_RE.test(videoId)) return;
      const profileId = activeProfile.id;
      const currentBucket = stateRef.current.buckets[profileId] || createDefaultBucket();
      const targetEntry = currentBucket.history.find((h) => h.videoId === videoId);
      if (!targetEntry) return;
      const nextNotes = targetEntry.notes.filter((n) => n.id !== noteId);

      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: {
              ...b,
              history: b.history.map((h) =>
                h.videoId === videoId ? { ...h, notes: nextNotes } : h
              ),
            },
          },
        };
      });

      if (user) {
        const colPath = `users/${user.uid}/profiles/${profileId}/history`;
        const ref = doc(db, colPath, videoId);
        updateDoc(ref, { notes: nextNotes, updatedAt: serverTimestamp() }).catch((err) =>
          notifySyncError(err, OperationType.UPDATE, `${colPath}/${videoId}`)
        );
      }
    },
    [activeProfile.id, user, notifySyncError]
  );

  const removeHistoryEntry = useCallback(
    async (videoId: string) => {
      const profileId = activeProfile.id;
      setState((prev) => {
        const b = prev.buckets[profileId] || createDefaultBucket();
        return {
          ...prev,
          buckets: {
            ...prev.buckets,
            [profileId]: {
              ...b,
              history: b.history.filter((h) => h.videoId !== videoId),
            },
          },
        };
      });
      if (user && VIDEO_ID_RE.test(videoId)) {
        deleteDoc(doc(db, `users/${user.uid}/profiles/${profileId}/history`, videoId)).catch((err) =>
          notifySyncError(err, OperationType.DELETE, `users/${user.uid}/profiles/${profileId}/history/${videoId}`)
        );
      }
    },
    [activeProfile.id, user, notifySyncError]
  );

  const clearHistory = useCallback(async () => {
    const profileId = activeProfile.id;
    const currentBucket = stateRef.current.buckets[profileId] || createDefaultBucket();
    if (currentBucket.history.length === 0) return;

    setState((prev) => {
      const b = prev.buckets[profileId] || createDefaultBucket();
      return {
        ...prev,
        buckets: {
          ...prev.buckets,
          [profileId]: { ...b, history: [] },
        },
      };
    });
    onNotify?.('Riwayat profil dibersihkan');

    if (user) {
      const uid = user.uid;
      const colPath = `users/${uid}/profiles/${profileId}/history`;
      try {
        const snap = await getDocs(
          query(collection(db, colPath), where('ownerId', '==', uid), where('profileId', '==', profileId), limit(100))
        );
        await Promise.all(snap.docs.map((d) => deleteDoc(d.ref)));
      } catch (error) {
        notifySyncError(error, OperationType.DELETE, colPath);
      }
    }
  }, [activeProfile.id, user, onNotify, notifySyncError]);

  return {
    user,
    authReady,
    syncing,
    youtubeSyncing,
    youtubeConnected,
    ratingsMap,
    profiles: state.profiles,
    activeProfile,
    activeBucket,
    compactRail: state.compactRail,
    signInWithGoogle,
    syncYouTubeAccount,
    rateVideo,
    loadVideoRating,
    postComment,
    replyToComment,
    logout,
    switchProfile,
    toggleCompactRail,
    createProfile,
    updateProfileMeta,
    deleteProfile,
    updateProfileExtensions,
    recordSponsorSaved,
    exportProfilesJson,
    importProfilesJson,
    toggleSubscription,
    saveVideoToPlaylist,
    createPlaylist,
    deletePlaylist,
    recordWatchHistory,
    addTimestampNote,
    removeTimestampNote,
    removeHistoryEntry,
    clearHistory,
  };
}
