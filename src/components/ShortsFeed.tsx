import React, { useEffect, useRef, useState } from 'react';
import {
  Bell,
  Bookmark,
  Check,
  ExternalLink,
  Flame,
  Loader2,
  RefreshCw,
  Share2,
  ThumbsDown,
  ThumbsUp,
} from 'lucide-react';
import type { ChannelSubscription, UserVideoRating, VideoItem } from '../types';

interface ShortsFeedProps {
  videos: VideoItem[];
  loading: boolean;
  subscriptions: ChannelSubscription[];
  watchLaterSet: Set<string>;
  ratingsMap: Record<string, UserVideoRating>;
  onRefresh: () => void;
  onOpenWatch: (video: VideoItem) => void;
  onOpenChannel: (channel: ChannelSubscription) => void;
  onToggleSubscribe: (channel: ChannelSubscription) => void;
  onToggleSave: (video: VideoItem) => void;
  onRateVideo: (videoId: string, rating: UserVideoRating) => void;
  onShareVideo: (video: VideoItem) => void;
}

export const ShortsFeed: React.FC<ShortsFeedProps> = ({
  videos,
  loading,
  subscriptions,
  watchLaterSet,
  ratingsMap,
  onRefresh,
  onOpenWatch,
  onOpenChannel,
  onToggleSubscribe,
  onToggleSave,
  onRateVideo,
  onShareVideo,
}) => {
  const [activeIndex, setActiveIndex] = useState(0);
  const slideRefs = useRef<Array<HTMLDivElement | null>>([]);
  const containerRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    setActiveIndex(0);
    if (containerRef.current) {
      containerRef.current.scrollTop = 0;
    }
  }, [videos]);

  useEffect(() => {
    const root = containerRef.current;
    if (!root || videos.length === 0) return;

    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting && entry.intersectionRatio >= 0.6) {
            const idx = Number((entry.target as HTMLElement).dataset.shortIdx);
            if (Number.isFinite(idx)) {
              setActiveIndex(idx);
            }
          }
        }
      },
      { root, threshold: [0.6, 0.85] }
    );

    slideRefs.current.forEach((el) => {
      if (el) observer.observe(el);
    });
    return () => observer.disconnect();
  }, [videos]);

  if (loading && videos.length === 0) {
    return (
      <div className="h-[calc(100vh-9.5rem)] lg:h-[calc(100vh-5.5rem)] flex flex-col items-center justify-center gap-3 text-sm text-[#A1A1AA]">
        <Loader2 className="w-7 h-7 animate-spin text-[var(--primary)]" />
        <span>Memuat YouTube Shorts...</span>
      </div>
    );
  }

  if (videos.length === 0) {
    return (
      <div className="mx-auto max-w-md rounded-2xl bg-[#121215] border border-[#26262C] p-10 text-center space-y-3 mt-6">
        <Flame className="w-8 h-8 text-[var(--primary)] mx-auto" />
        <p className="text-sm font-semibold text-white">Shorts belum dimuat</p>
        <p className="text-xs text-[#A1A1AA]">
          Klik tombol di bawah untuk mengambil feed YouTube Shorts terbaru.
        </p>
        <button
          type="button"
          onClick={onRefresh}
          className="h-10 px-4 rounded-xl bg-[var(--primary)] text-white text-xs font-semibold inline-flex items-center gap-2"
        >
          <RefreshCw className="w-3.5 h-3.5" />
          <span>Muat Shorts</span>
        </button>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-[460px] flex flex-col gap-2">
      <div className="flex items-center justify-between px-1">
        <div className="flex items-center gap-2">
          <Flame className="w-4 h-4 text-[var(--primary)]" />
          <span className="font-display text-sm font-bold text-white">Shorts</span>
          <span className="text-[11px] font-mono-num text-[#71717A]">
            {activeIndex + 1} / {videos.length}
          </span>
        </div>
        <button
          type="button"
          disabled={loading}
          onClick={onRefresh}
          className="h-8 px-2.5 rounded-lg bg-[#121215] hover:bg-[#18181C] border border-[#26262C] text-[11px] font-medium text-[#D4D4D8] inline-flex items-center gap-1.5"
        >
          <RefreshCw className={`w-3 h-3 text-[var(--primary)] ${loading ? 'animate-spin' : ''}`} />
          <span>Segarkan</span>
        </button>
      </div>

      <div
        ref={containerRef}
        data-no-ptr="true"
        className="h-[calc(100vh-11.5rem)] lg:h-[calc(100vh-7.5rem)] overflow-y-scroll snap-y snap-mandatory rounded-2xl bg-black border border-[#26262C] scroll-smooth"
      >
        {videos.map((short, idx) => {
          const isActive = idx === activeIndex;
          const isSaved = watchLaterSet.has(short.videoId);
          const rating = ratingsMap[short.videoId] || 'none';
          const isSub = subscriptions.some(
            (s) =>
              (short.channelId && s.channelId === short.channelId) ||
              s.name.toLowerCase() === short.channelName.toLowerCase()
          );

          const channelObj: ChannelSubscription = {
            channelId:
              short.channelId ||
              `ch-${short.channelName.toLowerCase().replace(/[^a-z0-9]+/g, '-')}`,
            name: short.channelName,
            url: short.channelUrl || `https://www.youtube.com/watch?v=${short.videoId}`,
            thumbnail: short.thumbnail,
          };

          return (
            <div
              key={short.videoId}
              data-short-idx={idx}
              ref={(el) => {
                slideRefs.current[idx] = el;
              }}
              className="relative h-full w-full snap-start snap-always bg-black flex items-center justify-center overflow-hidden"
            >
              {isActive ? (
                <iframe
                  key={short.videoId}
                  src={`https://www.youtube-nocookie.com/embed/${short.videoId}?autoplay=1&loop=1&playlist=${short.videoId}&playsinline=1&rel=0&modestbranding=1&controls=1`}
                  title={short.title}
                  allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture"
                  allowFullScreen
                  className="w-full h-full border-0"
                />
              ) : (
                <img
                  src={short.thumbnail}
                  alt={short.title}
                  loading="lazy"
                  referrerPolicy="no-referrer"
                  className="w-full h-full object-cover opacity-75"
                />
              )}

              {/* Subtle bottom gradient for metadata readability */}
              <div className="pointer-events-none absolute inset-x-0 bottom-0 h-44 bg-gradient-to-t from-black/90 via-black/45 to-transparent" />

              {/* Right-Edge Authentic YouTube Shorts Action Stack */}
              <div className="absolute right-2.5 bottom-20 z-20 flex flex-col items-center gap-3">
                <button
                  type="button"
                  onClick={() => onRateVideo(short.videoId, rating === 'like' ? 'none' : 'like')}
                  aria-label="Suka"
                  className="flex flex-col items-center gap-1"
                >
                  <span
                    className={`w-11 h-11 rounded-full backdrop-blur-md border flex items-center justify-center transition-colors ${
                      rating === 'like'
                        ? 'bg-[var(--primary)] border-[var(--primary)] text-white'
                        : 'bg-black/65 border-white/15 text-white hover:bg-black/85'
                    }`}
                  >
                    <ThumbsUp className="w-5 h-5" />
                  </span>
                  <span className="text-[10px] font-medium text-white drop-shadow">Suka</span>
                </button>

                <button
                  type="button"
                  onClick={() =>
                    onRateVideo(short.videoId, rating === 'dislike' ? 'none' : 'dislike')
                  }
                  aria-label="Tidak suka"
                  className="flex flex-col items-center gap-1"
                >
                  <span
                    className={`w-11 h-11 rounded-full backdrop-blur-md border flex items-center justify-center transition-colors ${
                      rating === 'dislike'
                        ? 'bg-white text-[#09090B] border-white'
                        : 'bg-black/65 border-white/15 text-white hover:bg-black/85'
                    }`}
                  >
                    <ThumbsDown className="w-5 h-5" />
                  </span>
                  <span className="text-[10px] font-medium text-white drop-shadow">Dislike</span>
                </button>

                <button
                  type="button"
                  onClick={() => onToggleSave(short)}
                  aria-label="Simpan"
                  className="flex flex-col items-center gap-1"
                >
                  <span
                    className={`w-11 h-11 rounded-full backdrop-blur-md border flex items-center justify-center transition-colors ${
                      isSaved
                        ? 'bg-[var(--primary)] border-[var(--primary)] text-white'
                        : 'bg-black/65 border-white/15 text-white hover:bg-black/85'
                    }`}
                  >
                    {isSaved ? <Check className="w-5 h-5" /> : <Bookmark className="w-5 h-5" />}
                  </span>
                  <span className="text-[10px] font-medium text-white drop-shadow">Simpan</span>
                </button>

                <button
                  type="button"
                  onClick={() => onShareVideo(short)}
                  aria-label="Bagikan"
                  className="flex flex-col items-center gap-1"
                >
                  <span className="w-11 h-11 rounded-full bg-black/65 hover:bg-black/85 backdrop-blur-md border border-white/15 text-white flex items-center justify-center transition-colors">
                    <Share2 className="w-5 h-5" />
                  </span>
                  <span className="text-[10px] font-medium text-white drop-shadow">Bagikan</span>
                </button>

                <button
                  type="button"
                  onClick={() => onOpenWatch(short)}
                  aria-label="Buka di pemutar penuh"
                  title="Buka di pemutar penuh (Komentar & Unduh)"
                  className="flex flex-col items-center gap-1"
                >
                  <span className="w-11 h-11 rounded-full bg-black/65 hover:bg-black/85 backdrop-blur-md border border-white/15 text-white flex items-center justify-center transition-colors">
                    <ExternalLink className="w-4 h-4" />
                  </span>
                  <span className="text-[10px] font-medium text-white drop-shadow">Detail</span>
                </button>
              </div>

              {/* Bottom-Left Channel & Title Info */}
              <div className="absolute left-3 right-16 bottom-12 z-20 space-y-2">
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => onOpenChannel(channelObj)}
                    className="flex items-center gap-2 min-w-0 text-left"
                  >
                    <span className="w-8 h-8 rounded-full bg-[#18181C] border border-white/25 flex items-center justify-center text-xs font-bold text-white shrink-0">
                      {short.channelName.slice(0, 1).toUpperCase()}
                    </span>
                    <span className="text-xs font-semibold text-white truncate drop-shadow">
                      {short.channelName}
                    </span>
                  </button>
                  <button
                    type="button"
                    onClick={() => onToggleSubscribe(channelObj)}
                    className={`h-7 px-3 rounded-full text-[11px] font-semibold inline-flex items-center gap-1 shrink-0 transition-colors ${
                      isSub
                        ? 'bg-white/20 text-white border border-white/25'
                        : 'bg-white text-[#09090B]'
                    }`}
                  >
                    {isSub && <Bell className="w-3 h-3" />}
                    <span>{isSub ? 'Langganan' : 'Subscribe'}</span>
                  </button>
                </div>
                <p className="text-xs font-medium text-[#F4F4F5] line-clamp-2 drop-shadow leading-snug">
                  {short.title}
                </p>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
