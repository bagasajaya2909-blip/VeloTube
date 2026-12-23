import React, { useState } from 'react';
import { CheckCircle2, Download, ExternalLink, Loader2, RefreshCw, Sparkles, X } from 'lucide-react';
import { APP_VERSION, downloadApkUpdate, type AppReleaseInfo } from '../lib/appUpdater';
import { formatFileSize } from '../lib/mediaDownloader';

interface UpdateModalProps {
  open: boolean;
  release: AppReleaseInfo | null;
  checking: boolean;
  error: string | null;
  onCheckAgain: () => void;
  onClose: () => void;
  onNotify: (msg: string) => void;
}

export const UpdateModal: React.FC<UpdateModalProps> = ({
  open,
  release,
  checking,
  error,
  onCheckAgain,
  onClose,
  onNotify,
}) => {
  const [downloading, setDownloading] = useState(false);

  if (!open) return null;

  const handleDownload = async () => {
    if (!release || downloading) return;
    setDownloading(true);
    try {
      const res = await downloadApkUpdate(release);
      onNotify(`Mengunduh APK ${release.tagName} ke ${res.savedPath} · ketuk notifikasi untuk install`);
      onClose();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : 'Gagal mengunduh APK pembaruan');
    } finally {
      setDownloading(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/75 backdrop-blur-sm p-0 sm:p-4"
      onClick={onClose}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby="update-modal-title"
        onClick={(e) => e.stopPropagation()}
        className="w-full sm:max-w-md rounded-t-3xl sm:rounded-2xl bg-[#121215] border border-[#26262C] p-5 pb-safe space-y-4 max-h-[85vh] overflow-y-auto"
      >
        <div className="w-10 h-1 rounded-full bg-[#3F3F46] mx-auto sm:hidden" />

        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Sparkles className="w-4 h-4 text-[var(--primary)]" />
            <h2 id="update-modal-title" className="font-display text-base font-bold text-white">
              Pembaruan Aplikasi
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Tutup"
            className="w-9 h-9 rounded-xl bg-[#18181C] hover:bg-[#222228] text-[#A1A1AA] hover:text-white flex items-center justify-center"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="flex items-center justify-between px-3.5 py-2.5 rounded-xl bg-[#09090B] border border-[#26262C] text-xs">
          <span className="text-[#A1A1AA]">Versi terpasang</span>
          <span className="font-mono-num font-semibold text-white">v{APP_VERSION}</span>
        </div>

        {checking ? (
          <div className="py-8 flex flex-col items-center justify-center gap-2.5 text-xs text-[#A1A1AA]">
            <Loader2 className="w-6 h-6 animate-spin text-[var(--primary)]" />
            <span>Memeriksa rilis terbaru di GitHub...</span>
          </div>
        ) : error ? (
          <div className="rounded-xl bg-[#09090B] border border-[var(--primary)]/40 p-4 space-y-3 text-center">
            <p className="text-xs text-[#F4F4F5]">{error}</p>
            <button
              type="button"
              onClick={onCheckAgain}
              className="h-9 px-4 rounded-xl bg-[var(--primary)] text-white text-xs font-semibold inline-flex items-center gap-1.5"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Coba Lagi</span>
            </button>
          </div>
        ) : release?.hasUpdate ? (
          <div className="space-y-3.5">
            <div className="rounded-xl bg-[#16A34A]/10 border border-[#16A34A]/35 p-3.5 space-y-1">
              <div className="flex items-center justify-between gap-2">
                <span className="text-sm font-bold text-[#4ADE80]">
                  Tersedia {release.tagName}
                </span>
                {release.apkSizeBytes > 0 && (
                  <span className="font-mono-num text-[11px] text-[#A1A1AA]">
                    {formatFileSize(release.apkSizeBytes)}
                  </span>
                )}
              </div>
              <p className="text-xs text-[#D4D4D8]">
                Bisa langsung dipasang menimpa versi lama tanpa perlu uninstall.
              </p>
            </div>

            {release.notes && (
              <div className="rounded-xl bg-[#09090B] border border-[#26262C] p-3 max-h-44 overflow-y-auto">
                <p className="text-[11px] font-semibold text-[#A1A1AA] mb-1.5">Catatan Rilis</p>
                <p className="text-xs text-[#D4D4D8] whitespace-pre-line leading-relaxed">
                  {release.notes}
                </p>
              </div>
            )}

            <div className="flex flex-col sm:flex-row gap-2">
              <button
                type="button"
                disabled={downloading}
                onClick={() => void handleDownload()}
                className="flex-1 h-11 px-4 rounded-xl bg-[var(--primary)] hover:bg-[var(--primary-hover)] disabled:opacity-60 text-white text-xs font-semibold inline-flex items-center justify-center gap-2 transition-colors"
              >
                {downloading ? (
                  <Loader2 className="w-4 h-4 animate-spin" />
                ) : (
                  <Download className="w-4 h-4" />
                )}
                <span>{downloading ? 'Memulai Unduhan...' : `Unduh APK ${release.tagName}`}</span>
              </button>
              <a
                href={release.htmlUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="h-11 px-3.5 rounded-xl bg-[#18181C] hover:bg-[#222228] border border-[#26262C] text-xs font-medium text-[#F4F4F5] inline-flex items-center justify-center gap-1.5"
              >
                <ExternalLink className="w-3.5 h-3.5" />
                <span>GitHub</span>
              </a>
            </div>
          </div>
        ) : (
          <div className="rounded-xl bg-[#09090B] border border-[#26262C] p-6 text-center space-y-2.5">
            <CheckCircle2 className="w-8 h-8 text-[#4ADE80] mx-auto" />
            <p className="text-sm font-semibold text-white">VeloTube sudah versi terbaru!</p>
            <p className="text-xs text-[#A1A1AA]">
              Versi terbaru di GitHub: {release?.tagName || `v${APP_VERSION}`}
            </p>
            <button
              type="button"
              onClick={onCheckAgain}
              className="mt-1 h-9 px-4 rounded-xl bg-[#18181C] hover:bg-[#222228] border border-[#26262C] text-xs font-medium text-[#F4F4F5] inline-flex items-center gap-1.5"
            >
              <RefreshCw className="w-3.5 h-3.5" />
              <span>Periksa Ulang</span>
            </button>
          </div>
        )}
      </div>
    </div>
  );
};
