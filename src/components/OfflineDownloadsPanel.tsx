import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ExternalLink,
  Film,
  FolderDown,
  HardDrive,
  Loader2,
  Music,
  Pause,
  Play,
  RefreshCw,
  Repeat,
  SkipBack,
  SkipForward,
  Trash2,
  WifiOff,
  X,
} from 'lucide-react';
import {
  deleteOfflineDownload,
  formatFileSize,
  listOfflineDownloads,
  openOfflineDownloadExternal,
  type OfflineDownloadItem,
} from '../lib/mediaDownloader';

interface OfflineDownloadsPanelProps {
  onNotify: (msg: string) => void;
}

const SPEED_OPTIONS = [0.75, 1, 1.25, 1.5, 2];

export const OfflineDownloadsPanel: React.FC<OfflineDownloadsPanelProps> = ({ onNotify }) => {
  const [items, setItems] = useState<OfflineDownloadItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [filter, setFilter] = useState<'all' | 'video' | 'audio'>('all');
  const [playingItem, setPlayingItem] = useState<OfflineDownloadItem | null>(null);
  const [isPlaying, setIsPlaying] = useState(false);
  const [loopOne, setLoopOne] = useState(false);
  const [speed, setSpeed] = useState(1);
  const mediaRef = useRef<HTMLVideoElement | HTMLAudioElement | null>(null);

  const loadDownloads = useCallback(async () => {
    setLoading(true);
    try {
      const list = await listOfflineDownloads();
      setItems(list);
    } catch (err) {
      onNotify(err instanceof Error ? err.message : 'Gagal membaca daftar unduhan');
    } finally {
      setLoading(false);
    }
  }, [onNotify]);

  useEffect(() => {
    void loadDownloads();
  }, [loadDownloads]);

  useEffect(() => {
    if (mediaRef.current) {
      mediaRef.current.playbackRate = speed;
    }
  }, [speed, playingItem]);

  const filteredItems = items.filter((item) =>
    filter === 'all' ? true : item.kind === filter
  );

  const totalBytes = items.reduce((sum, i) => sum + (i.sizeBytes || 0), 0);

  const handlePlayItem = (item: OfflineDownloadItem) => {
    if (!item.streamUrl) {
      if (item.contentUri) {
        void openOfflineDownloadExternal(item).catch((err) =>
          onNotify(err instanceof Error ? err.message : 'File tidak bisa diputar di browser web')
        );
      } else {
        onNotify('Pemutaran langsung offline tersedia di aplikasi Android VeloTube');
      }
      return;
    }
    setPlayingItem(item);
    setIsPlaying(true);
  };

  const handleStepTrack = (delta: number) => {
    if (!playingItem || filteredItems.length <= 1) return;
    const playable = filteredItems.filter((i) => Boolean(i.streamUrl));
    if (playable.length === 0) return;
    const idx = playable.findIndex((i) => i.id === playingItem.id);
    if (idx < 0) return;
    const nextIdx = (idx + delta + playable.length) % playable.length;
    setPlayingItem(playable[nextIdx]);
    setIsPlaying(true);
  };

  const handleDelete = async (item: OfflineDownloadItem) => {
    try {
      await deleteOfflineDownload(item);
      if (playingItem?.id === item.id) {
        setPlayingItem(null);
      }
      setItems((prev) => prev.filter((i) => i.id !== item.id));
      onNotify(`Dihapus: ${item.title}`);
    } catch (err) {
      onNotify(err instanceof Error ? err.message : 'Gagal menghapus file');
    }
  };

  const handleOpenExternal = async (item: OfflineDownloadItem) => {
    try {
      await openOfflineDownloadExternal(item);
    } catch (err) {
      onNotify(err instanceof Error ? err.message : 'Gagal membuka di pemutar perangkat');
    }
  };

  return (
    <div className="space-y-4">
      {/* Header & Storage Summary */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl bg-[#121215] border border-[#26262C] p-4">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-xl bg-[var(--primary)]/15 border border-[var(--primary)]/40 flex items-center justify-center text-[var(--primary)] shrink-0">
            <WifiOff className="w-5 h-5" />
          </div>
          <div>
            <h2 className="font-display text-sm sm:text-base font-bold text-white">
              Pustaka Offline (Download/VeloTube)
            </h2>
            <p className="text-xs text-[#A1A1AA] font-mono-num">
              {items.length} file tersimpan{totalBytes > 0 ? ` · ${formatFileSize(totalBytes)}` : ''} · Putar tanpa internet
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <div className="inline-flex items-center rounded-xl bg-[#09090B] border border-[#26262C] p-0.5">
            {(
              [
                { id: 'all', label: 'Semua' },
                { id: 'video', label: 'Video' },
                { id: 'audio', label: 'Audio' },
              ] as const
            ).map((opt) => (
              <button
                key={opt.id}
                type="button"
                onClick={() => setFilter(opt.id)}
                className={`h-8 px-3 rounded-lg text-xs font-semibold transition-colors ${
                  filter === opt.id
                    ? 'bg-[var(--primary)] text-white'
                    : 'text-[#A1A1AA] hover:text-white'
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>

          <button
            type="button"
            disabled={loading}
            onClick={() => void loadDownloads()}
            aria-label="Segarkan daftar unduhan"
            className="h-9 px-3 rounded-xl bg-[#18181C] hover:bg-[#222228] border border-[#26262C] text-xs font-medium text-[#F4F4F5] inline-flex items-center gap-1.5"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            <span className="hidden sm:inline">Segarkan</span>
          </button>
        </div>
      </div>

      {/* Embedded Offline Video / Audio Player */}
      {playingItem && playingItem.streamUrl && (
        <div className="rounded-2xl bg-[#121215] border border-[var(--primary)]/50 overflow-hidden shadow-2xl">
          <div className="px-4 py-2.5 bg-[#09090B] border-b border-[#26262C] flex items-center justify-between gap-2">
            <div className="flex items-center gap-2 min-w-0">
              <span className="px-2 py-0.5 rounded-md bg-[var(--primary)]/20 text-[var(--primary)] text-[10px] font-bold uppercase shrink-0">
                Offline
              </span>
              <p className="text-xs font-semibold text-white truncate">{playingItem.title}</p>
            </div>
            <button
              type="button"
              onClick={() => setPlayingItem(null)}
              aria-label="Tutup pemutar offline"
              className="w-8 h-8 rounded-lg hover:bg-[#18181C] text-[#A1A1AA] hover:text-white flex items-center justify-center shrink-0"
            >
              <X className="w-4 h-4" />
            </button>
          </div>

          {playingItem.kind === 'video' ? (
            <div className="bg-black aspect-video max-h-[60vh] mx-auto flex items-center justify-center">
              <video
                key={playingItem.id}
                ref={(el) => {
                  mediaRef.current = el;
                }}
                src={playingItem.streamUrl}
                poster={playingItem.thumbnail || undefined}
                controls
                autoPlay
                playsInline
                loop={loopOne}
                onPlay={() => setIsPlaying(true)}
                onPause={() => setIsPlaying(false)}
                onEnded={() => {
                  if (!loopOne) handleStepTrack(1);
                }}
                className="w-full h-full object-contain"
              />
            </div>
          ) : (
            <div className="p-5 bg-gradient-to-br from-[#18181C] to-[#09090B] space-y-4">
              <div className="flex items-center gap-4">
                <div
                  className={`w-16 h-16 rounded-full overflow-hidden border-2 border-[var(--primary)]/60 bg-[#121215] flex items-center justify-center shrink-0 vinyl-spin ${
                    isPlaying ? '' : 'vinyl-paused'
                  }`}
                >
                  {playingItem.thumbnail ? (
                    <img
                      src={playingItem.thumbnail}
                      alt={playingItem.title}
                      referrerPolicy="no-referrer"
                      className="w-full h-full object-cover"
                    />
                  ) : (
                    <Music className="w-7 h-7 text-[var(--primary)]" />
                  )}
                </div>
                <div className="min-w-0 flex-1">
                  <p className="text-sm font-bold text-white line-clamp-2">{playingItem.title}</p>
                  <p className="text-xs text-[#A1A1AA] truncate mt-0.5">
                    {playingItem.channelName || playingItem.filename}
                  </p>
                </div>
              </div>

              <audio
                key={playingItem.id}
                ref={(el) => {
                  mediaRef.current = el;
                }}
                src={playingItem.streamUrl}
                controls
                autoPlay
                loop={loopOne}
                onPlay={() => setIsPlaying(true)}
                onPause={() => setIsPlaying(false)}
                onEnded={() => {
                  if (!loopOne) handleStepTrack(1);
                }}
                className="w-full"
              />
            </div>
          )}

          {/* Offline Transport Strip */}
          <div className="px-4 py-2.5 bg-[#09090B] border-t border-[#26262C] flex flex-wrap items-center justify-between gap-2 text-xs">
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => handleStepTrack(-1)}
                aria-label="Sebelumnya"
                className="w-8 h-8 rounded-lg bg-[#18181C] hover:bg-[#222228] text-white flex items-center justify-center"
              >
                <SkipBack className="w-3.5 h-3.5" />
              </button>
              <button
                type="button"
                onClick={() => {
                  const el = mediaRef.current;
                  if (!el) return;
                  if (el.paused) void el.play();
                  else el.pause();
                }}
                aria-label={isPlaying ? 'Jeda' : 'Putar'}
                className="w-9 h-8 rounded-lg bg-[var(--primary)] text-white flex items-center justify-center"
              >
                {isPlaying ? <Pause className="w-4 h-4" /> : <Play className="w-4 h-4 ml-0.5" />}
              </button>
              <button
                type="button"
                onClick={() => handleStepTrack(1)}
                aria-label="Berikutnya"
                className="w-8 h-8 rounded-lg bg-[#18181C] hover:bg-[#222228] text-white flex items-center justify-center"
              >
                <SkipForward className="w-3.5 h-3.5" />
              </button>
              <button
                type="button"
                onClick={() => setLoopOne((v) => !v)}
                className={`h-8 px-2.5 rounded-lg inline-flex items-center gap-1 font-medium transition-colors ${
                  loopOne
                    ? 'bg-[var(--primary)]/20 text-[var(--primary)] border border-[var(--primary)]/40'
                    : 'bg-[#18181C] text-[#A1A1AA] hover:text-white'
                }`}
              >
                <Repeat className="w-3.5 h-3.5" />
                <span>Loop</span>
              </button>
            </div>

            <div className="flex items-center gap-1 bg-[#121215] rounded-lg p-0.5 border border-[#26262C]">
              {SPEED_OPTIONS.map((rate) => (
                <button
                  key={rate}
                  type="button"
                  onClick={() => setSpeed(rate)}
                  className={`px-2 py-1 rounded-md font-mono-num text-[11px] transition-colors ${
                    speed === rate
                      ? 'bg-[var(--primary)] text-white font-semibold'
                      : 'text-[#A1A1AA] hover:text-white'
                  }`}
                >
                  {rate}x
                </button>
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Downloads List */}
      {loading ? (
        <div className="py-12 flex flex-col items-center justify-center gap-2 text-xs text-[#A1A1AA]">
          <Loader2 className="w-6 h-6 animate-spin text-[var(--primary)]" />
          <span>Memindai folder Download/VeloTube...</span>
        </div>
      ) : filteredItems.length === 0 ? (
        <div className="rounded-2xl bg-[#121215] border border-[#26262C] p-10 text-center space-y-2.5">
          <FolderDown className="w-8 h-8 text-[#71717A] mx-auto" />
          <p className="text-sm font-semibold text-[#F4F4F5]">Belum ada unduhan offline</p>
          <p className="text-xs text-[#A1A1AA] max-w-sm mx-auto">
            Buka video lalu tekan tombol <strong>Unduh</strong> untuk menyimpan Video MP4 atau Audio MP3 agar bisa diputar kapan saja tanpa kuota internet.
          </p>
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-3">
          {filteredItems.map((item) => {
            const active = playingItem?.id === item.id;
            return (
              <div
                key={item.id}
                className={`rounded-2xl border p-3 flex items-center gap-3 transition-colors ${
                  active
                    ? 'bg-[#18181C] border-[var(--primary)]/60'
                    : 'bg-[#121215] border-[#26262C] hover:border-[#3F3F46]'
                }`}
              >
                <button
                  type="button"
                  onClick={() => handlePlayItem(item)}
                  className="relative w-24 aspect-video rounded-xl overflow-hidden bg-[#09090B] border border-[#26262C] flex items-center justify-center shrink-0 group"
                >
                  {item.thumbnail ? (
                    <img
                      src={item.thumbnail}
                      alt={item.title}
                      referrerPolicy="no-referrer"
                      className="w-full h-full object-cover"
                    />
                  ) : item.kind === 'audio' ? (
                    <Music className="w-6 h-6 text-[var(--primary)]" />
                  ) : (
                    <Film className="w-6 h-6 text-[var(--primary)]" />
                  )}
                  <div className="absolute inset-0 bg-black/45 flex items-center justify-center group-hover:bg-black/30 transition-colors">
                    <span className="w-8 h-8 rounded-full bg-[var(--primary)] text-white flex items-center justify-center shadow-lg">
                      {active && isPlaying ? (
                        <Pause className="w-3.5 h-3.5" />
                      ) : (
                        <Play className="w-3.5 h-3.5 ml-0.5" />
                      )}
                    </span>
                  </div>
                  <span className="absolute bottom-1 right-1 px-1.5 py-0.5 rounded bg-black/80 text-[9px] font-bold uppercase text-white">
                    {item.ext}
                  </span>
                </button>

                <div className="min-w-0 flex-1 space-y-1">
                  <button
                    type="button"
                    onClick={() => handlePlayItem(item)}
                    className="text-left block w-full"
                  >
                    <p className="text-xs font-semibold text-[#F4F4F5] line-clamp-2 leading-snug hover:text-white">
                      {item.title}
                    </p>
                  </button>
                  <div className="flex items-center gap-1.5 text-[11px] text-[#A1A1AA] font-mono-num">
                    <HardDrive className="w-3 h-3 shrink-0" />
                    <span className="truncate">
                      {item.sizeBytes > 0 ? formatFileSize(item.sizeBytes) : item.savedPath}
                    </span>
                  </div>
                  <div className="flex items-center gap-1.5 pt-0.5">
                    {item.contentUri && (
                      <button
                        type="button"
                        onClick={() => void handleOpenExternal(item)}
                        className="h-7 px-2 rounded-lg bg-[#18181C] hover:bg-[#222228] border border-[#26262C] text-[11px] text-[#D4D4D8] inline-flex items-center gap-1"
                        title="Buka di aplikasi pemutar HP"
                      >
                        <ExternalLink className="w-3 h-3" />
                        <span>Buka</span>
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={() => void handleDelete(item)}
                      aria-label={`Hapus ${item.title}`}
                      className="h-7 px-2 rounded-lg bg-[#18181C] hover:bg-[var(--primary)]/20 border border-[#26262C] text-[11px] text-[#A1A1AA] hover:text-[var(--primary)] inline-flex items-center gap-1"
                    >
                      <Trash2 className="w-3 h-3" />
                      <span>Hapus</span>
                    </button>
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
};
