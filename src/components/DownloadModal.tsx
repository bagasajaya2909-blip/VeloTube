import React, { useCallback, useEffect, useState } from 'react';
import {
  CheckCircle2,
  Download,
  Film,
  FolderDown,
  Loader2,
  Music,
  RefreshCw,
  X,
} from 'lucide-react';
import {
  convertAndDownloadMp3,
  downloadDirectMedia,
  recordDownloadMeta,
  resolveDownloadStreams,
  type DownloadMediaOption,
  type ResolvedDownloadStreams,
} from '../lib/mediaDownloader';
import type { VideoItem, VideoQualityOption } from '../types';

interface DownloadModalProps {
  open: boolean;
  video: VideoItem | null;
  playback?: {
    streamUrl?: string | null;
    audioUrl?: string | null;
    qualities?: VideoQualityOption[];
  };
  onClose: () => void;
  onNotify: (msg: string) => void;
}

export const DownloadModal: React.FC<DownloadModalProps> = ({
  open,
  video,
  playback,
  onClose,
  onNotify,
}) => {
  const [tab, setTab] = useState<'audio' | 'video'>('audio');
  const [loading, setLoading] = useState(false);
  const [resolved, setResolved] = useState<ResolvedDownloadStreams | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [progressPct, setProgressPct] = useState(0);
  const [progressStage, setProgressStage] = useState('');
  const [lastSaved, setLastSaved] = useState<string | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const loadStreams = useCallback(async () => {
    if (!video) return;
    setLoading(true);
    setErrorMsg(null);
    try {
      const data = await resolveDownloadStreams(video.videoId, playback);
      setResolved(data);
      if (data.audios.length === 0 && data.videos.length > 0) {
        setTab('video');
      }
      if (data.videos.length === 0 && data.audios.length === 0) {
        setErrorMsg('Stream unduhan belum tersedia untuk video ini · coba Muat Ulang.');
      }
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Gagal mengambil tautan unduhan.');
    } finally {
      setLoading(false);
    }
  }, [video, playback]);

  useEffect(() => {
    if (!open || !video) return;
    setLastSaved(null);
    setErrorMsg(null);
    setBusyId(null);
    setProgressPct(0);
    setProgressStage('');
    void loadStreams();
  }, [open, video, loadStreams]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !busyId) onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [open, busyId, onClose]);

  if (!open || !video) return null;

  const primaryAudioUrl = resolved?.audios[0]?.url || resolved?.videos[0]?.url || null;
  const isLongVideo = video.durationSec > 1800; // > 30 mins

  const handleDirectDownload = async (option: DownloadMediaOption) => {
    if (busyId) return;
    setBusyId(option.id);
    setErrorMsg(null);
    try {
      const saved = await downloadDirectMedia({
        url: option.url,
        title: video.title,
        ext: option.ext,
        mimeType: option.mimeType,
      });
      recordDownloadMeta({
        filename: saved.filename,
        title: video.title,
        channelName: video.channelName,
        thumbnail: video.thumbnail,
        videoId: video.videoId,
        kind: option.kind,
        ext: option.ext,
        savedPath: saved.savedPath,
      });
      setLastSaved(saved.savedPath);
      onNotify(`Mengunduh ke ${saved.savedPath}`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Gagal memulai unduhan';
      setErrorMsg(msg);
      onNotify(msg);
    } finally {
      setBusyId(null);
    }
  };

  const handleMp3Convert = async (bitrateKbps: 128 | 192) => {
    if (busyId || !primaryAudioUrl) return;
    const id = `mp3-${bitrateKbps}`;
    setBusyId(id);
    setErrorMsg(null);
    setProgressPct(5);
    setProgressStage('Menyiapkan konversi MP3...');
    try {
      const saved = await convertAndDownloadMp3({
        audioUrl: primaryAudioUrl,
        title: video.title,
        bitrateKbps,
        onProgress: (pct, stage) => {
          setProgressPct(pct);
          setProgressStage(stage);
        },
      });
      recordDownloadMeta({
        filename: saved.filename,
        title: video.title,
        channelName: video.channelName,
        thumbnail: video.thumbnail,
        videoId: video.videoId,
        kind: 'audio',
        ext: 'mp3',
        savedPath: saved.savedPath,
      });
      setLastSaved(saved.savedPath);
      onNotify(`MP3 tersimpan: ${saved.savedPath}`);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Konversi MP3 gagal · coba Audio M4A Instan';
      setErrorMsg(msg);
      onNotify(msg);
    } finally {
      setBusyId(null);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/75 backdrop-blur-sm p-0 sm:p-4"
      onClick={() => {
        if (!busyId) onClose();
      }}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby="download-modal-title"
        onClick={(e) => e.stopPropagation()}
        className="w-full sm:max-w-md rounded-t-3xl sm:rounded-2xl bg-[#121215] border border-[#26262C] p-5 pb-safe space-y-4 max-h-[90vh] overflow-y-auto"
      >
        <div className="w-10 h-1 rounded-full bg-[#3F3F46] mx-auto sm:hidden" />

        {/* Header */}
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Download className="w-4 h-4 text-[var(--primary)]" />
            <h2 id="download-modal-title" className="font-display text-base font-bold text-[#F4F4F5]">
              Unduh Video / MP3
            </h2>
          </div>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              disabled={loading || Boolean(busyId)}
              onClick={() => void loadStreams()}
              title="Muat ulang link unduhan"
              aria-label="Muat ulang link unduhan"
              className="w-9 h-9 rounded-xl bg-[#18181C] hover:bg-[#222228] disabled:opacity-50 text-[#A1A1AA] hover:text-white flex items-center justify-center"
            >
              <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
            </button>
            <button
              type="button"
              disabled={Boolean(busyId)}
              onClick={onClose}
              aria-label="Tutup"
              className="w-9 h-9 rounded-xl bg-[#18181C] hover:bg-[#222228] disabled:opacity-50 text-[#A1A1AA] hover:text-white flex items-center justify-center"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
        </div>

        {/* Compact Video Preview */}
        <div className="flex items-center gap-3 p-2.5 rounded-xl bg-[#09090B] border border-[#26262C]">
          <img
            src={video.thumbnail}
            alt={video.title}
            referrerPolicy="no-referrer"
            className="w-20 aspect-video rounded-lg object-cover shrink-0 bg-[#18181C]"
          />
          <div className="min-w-0 flex-1">
            <p className="text-xs font-semibold text-[#F4F4F5] line-clamp-2 leading-snug">
              {video.title}
            </p>
            <p className="text-[11px] text-[#A1A1AA] truncate mt-0.5">
              {video.channelName}
              {video.durationLabel ? ` · ${video.durationLabel}` : ''}
            </p>
          </div>
        </div>

        {/* Format Tabs */}
        <div className="grid grid-cols-2 gap-2 p-1 rounded-xl bg-[#09090B] border border-[#26262C]">
          <button
            type="button"
            disabled={Boolean(busyId)}
            onClick={() => setTab('audio')}
            className={`h-9 rounded-lg text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors ${
              tab === 'audio'
                ? 'bg-[var(--primary)] text-white'
                : 'text-[#A1A1AA] hover:text-white'
            }`}
          >
            <Music className="w-3.5 h-3.5" />
            <span>Audio (MP3 / M4A)</span>
          </button>
          <button
            type="button"
            disabled={Boolean(busyId)}
            onClick={() => setTab('video')}
            className={`h-9 rounded-lg text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors ${
              tab === 'video'
                ? 'bg-[var(--primary)] text-white'
                : 'text-[#A1A1AA] hover:text-white'
            }`}
          >
            <Film className="w-3.5 h-3.5" />
            <span>Video (MP4)</span>
          </button>
        </div>

        {/* MP3 Live Conversion Progress */}
        {busyId?.startsWith('mp3-') && (
          <div className="rounded-xl bg-[#09090B] border border-[var(--primary)]/40 p-3 space-y-2">
            <div className="flex items-center justify-between text-xs">
              <span className="text-[#F4F4F5] font-medium truncate">{progressStage}</span>
              <span className="font-mono-num text-[var(--primary)] font-semibold">{progressPct}%</span>
            </div>
            <div className="h-2 w-full rounded-full bg-[#18181C] overflow-hidden">
              <div
                className="h-full bg-[var(--primary)] transition-[width] duration-150"
                style={{ width: `${progressPct}%` }}
              />
            </div>
          </div>
        )}

        {/* Saved Success Banner */}
        {lastSaved && !busyId && (
          <div className="rounded-xl bg-[#16A34A]/15 border border-[#16A34A]/40 px-3 py-2.5 flex items-center gap-2 text-xs text-[#4ADE80]">
            <CheckCircle2 className="w-4 h-4 shrink-0" />
            <span className="truncate">Tersimpan di {lastSaved}</span>
          </div>
        )}

        {/* Error Banner */}
        {errorMsg && (
          <div className="rounded-xl bg-[#E11D48]/12 border border-[#E11D48]/40 px-3 py-2.5 text-xs text-[#FDA4AF]">
            {errorMsg}
          </div>
        )}

        {/* Stream Options */}
        {loading ? (
          <div className="py-8 flex flex-col items-center justify-center gap-2 text-xs text-[#A1A1AA]">
            <Loader2 className="w-5 h-5 animate-spin text-[var(--primary)]" />
            <span>Mengambil daftar kualitas unduhan...</span>
          </div>
        ) : tab === 'audio' ? (
          <div className="space-y-2">
            {primaryAudioUrl ? (
              <>
                <button
                  type="button"
                  disabled={Boolean(busyId)}
                  onClick={() => void handleMp3Convert(128)}
                  className="w-full p-3 rounded-xl bg-[#18181C] hover:bg-[#222228] disabled:opacity-60 border border-[#26262C] flex items-center justify-between gap-3 text-left transition-colors"
                >
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-white">MP3 · 128 kbps</p>
                    <p className="text-[11px] text-[#A1A1AA]">
                      Format .mp3 universal · ukuran hemat
                    </p>
                  </div>
                  <span className="h-8 px-3 rounded-lg bg-[var(--primary)] text-white text-xs font-semibold inline-flex items-center gap-1.5 shrink-0">
                    {busyId === 'mp3-128' ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <Download className="w-3.5 h-3.5" />
                    )}
                    <span>MP3</span>
                  </span>
                </button>

                <button
                  type="button"
                  disabled={Boolean(busyId)}
                  onClick={() => void handleMp3Convert(192)}
                  className="w-full p-3 rounded-xl bg-[#18181C] hover:bg-[#222228] disabled:opacity-60 border border-[#26262C] flex items-center justify-between gap-3 text-left transition-colors"
                >
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-white">MP3 · 192 kbps (HD)</p>
                    <p className="text-[11px] text-[#A1A1AA]">
                      Format .mp3 kualitas jernih
                    </p>
                  </div>
                  <span className="h-8 px-3 rounded-lg bg-[#26262C] text-[#F4F4F5] text-xs font-semibold inline-flex items-center gap-1.5 shrink-0">
                    {busyId === 'mp3-192' ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <Download className="w-3.5 h-3.5" />
                    )}
                    <span>MP3</span>
                  </span>
                </button>

                {isLongVideo && (
                  <p className="text-[11px] text-[#FBBF24] px-1">
                    Video berdurasi panjang: untuk unduh super cepat tanpa proses konversi, pilih Audio M4A Instan di bawah.
                  </p>
                )}

                {resolved?.audios.map((opt) => (
                  <button
                    key={opt.id}
                    type="button"
                    disabled={Boolean(busyId)}
                    onClick={() => void handleDirectDownload(opt)}
                    className="w-full p-3 rounded-xl bg-[#09090B] hover:bg-[#18181C] disabled:opacity-60 border border-[#26262C] flex items-center justify-between gap-3 text-left transition-colors"
                  >
                    <div className="min-w-0">
                      <p className="text-sm font-semibold text-[#F4F4F5]">{opt.label}</p>
                      <p className="text-[11px] text-[#A1A1AA]">{opt.sublabel}</p>
                    </div>
                    <span className="h-8 px-3 rounded-lg bg-[#18181C] border border-[#26262C] text-[#F4F4F5] text-xs font-medium inline-flex items-center gap-1.5 shrink-0">
                      {busyId === opt.id ? (
                        <Loader2 className="w-3.5 h-3.5 animate-spin" />
                      ) : (
                        <Download className="w-3.5 h-3.5" />
                      )}
                      <span>.{opt.ext.toUpperCase()}</span>
                    </span>
                  </button>
                ))}
              </>
            ) : (
              <div className="py-6 text-center text-xs text-[#A1A1AA]">
                Stream audio belum ditemukan. Klik ikon muat ulang di kanan atas.
              </div>
            )}
          </div>
        ) : (
          <div className="space-y-2">
            {resolved && resolved.videos.length > 0 ? (
              resolved.videos.map((opt) => (
                <button
                  key={opt.id}
                  type="button"
                  disabled={Boolean(busyId)}
                  onClick={() => void handleDirectDownload(opt)}
                  className="w-full p-3 rounded-xl bg-[#18181C] hover:bg-[#222228] disabled:opacity-60 border border-[#26262C] flex items-center justify-between gap-3 text-left transition-colors"
                >
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-white">Video {opt.label}</p>
                    <p className="text-[11px] text-[#A1A1AA]">{opt.sublabel}</p>
                  </div>
                  <span className="h-8 px-3 rounded-lg bg-[var(--primary)] text-white text-xs font-semibold inline-flex items-center gap-1.5 shrink-0">
                    {busyId === opt.id ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <Download className="w-3.5 h-3.5" />
                    )}
                    <span>MP4</span>
                  </span>
                </button>
              ))
            ) : (
              <div className="py-6 text-center text-xs text-[#A1A1AA]">
                Stream video MP4 belum ditemukan. Klik ikon muat ulang di kanan atas.
              </div>
            )}
          </div>
        )}

        {/* Footer Storage Location */}
        <div className="pt-2 border-t border-[#26262C] flex items-center gap-2 text-[11px] text-[#71717A]">
          <FolderDown className="w-3.5 h-3.5 shrink-0" />
          <span>File otomatis tersimpan di folder Download/VeloTube/ di HP Anda.</span>
        </div>
      </div>
    </div>
  );
};
