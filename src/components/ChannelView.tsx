import React, { useMemo, useState } from 'react';
import { ArrowLeft, Bell, ExternalLink, Flame, Info, Loader2, Play, TrendingUp, Video } from 'lucide-react';
import { isShortVideo } from '../lib/searchFilters';
import type { ChannelSubscription, VideoItem } from '../types';
import { VideoCard } from './VideoCard';

interface ChannelViewProps {
  channel: ChannelSubscription;
  videos: VideoItem[];
  loading: boolean;
  subscriberCount?: string | null;
  isSubscribed: boolean;
  watchLaterSet: Set<string>;
  onBack: () => void;
  onToggleSubscribe: (channel: ChannelSubscription) => void;
  onSelectVideo: (video: VideoItem, queue?: VideoItem[]) => void;
  onQuickSave: (video: VideoItem) => void;
}

type ChannelTab = 'videos' | 'shorts' | 'popular' | 'about';

export const ChannelView: React.FC<ChannelViewProps> = ({
  channel,
  videos,
  loading,
  subscriberCount,
  isSubscribed,
  watchLaterSet,
  onBack,
  onToggleSubscribe,
  onSelectVideo,
  onQuickSave,
}) => {
  const [tab, setTab] = useState<ChannelTab>('videos');

  const regularVideos = useMemo(() => videos.filter((v) => !isShortVideo(v)), [videos]);
  const shortVideos = useMemo(() => videos.filter((v) => isShortVideo(v)), [videos]);
  const popularVideos = useMemo(
    () => [...videos].sort((a, b) => (b.views || 0) - (a.views || 0)),
    [videos]
  );

  const displayedVideos =
    tab === 'videos' ? regularVideos : tab === 'shorts' ? shortVideos : popularVideos;

  return (
    <div className="mx-auto max-w-[1440px] space-y-5">
      {/* Back Button + Channel Hero Header */}
      <div className="rounded-2xl bg-[#121215] border border-[#26262C] overflow-hidden">
        <div className="h-24 sm:h-32 bg-gradient-to-r from-[var(--primary)]/30 via-[#18181C] to-[#09090B] relative px-4 pt-3">
          <button
            type="button"
            onClick={onBack}
            className="h-9 px-3 rounded-xl bg-black/60 hover:bg-black/80 border border-white/15 text-xs font-medium text-white inline-flex items-center gap-1.5 backdrop-blur-md transition-colors"
          >
            <ArrowLeft className="w-3.5 h-3.5" />
            <span>Kembali</span>
          </button>
        </div>

        <div className="px-4 sm:px-6 pb-5 -mt-8 relative z-10 flex flex-wrap items-end justify-between gap-4">
          <div className="flex items-end gap-4 min-w-0">
            <div className="w-16 h-16 sm:w-20 sm:h-20 rounded-2xl overflow-hidden bg-[#18181C] border-4 border-[#121215] shadow-xl flex items-center justify-center text-xl font-bold text-white shrink-0">
              {channel.thumbnail ? (
                <img
                  src={channel.thumbnail}
                  alt={channel.name}
                  referrerPolicy="no-referrer"
                  className="w-full h-full object-cover"
                />
              ) : (
                channel.name.slice(0, 1).toUpperCase()
              )}
            </div>
            <div className="min-w-0 pb-0.5">
              <h1 className="font-display text-lg sm:text-2xl font-bold text-white truncate">
                {channel.name}
              </h1>
              <p className="text-xs text-[#A1A1AA] tabular-nums">
                {[
                  subscriberCount || null,
                  videos.length > 0 ? `${videos.length} video dimuat` : null,
                ]
                  .filter(Boolean)
                  .join(' · ') || 'Channel YouTube'}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            {displayedVideos.length > 0 && tab !== 'about' && (
              <button
                type="button"
                onClick={() => onSelectVideo(displayedVideos[0], displayedVideos)}
                className="h-10 px-4 rounded-full bg-[#18181C] hover:bg-[#222228] border border-[#26262C] text-xs font-semibold text-[#F4F4F5] inline-flex items-center gap-1.5"
              >
                <Play className="w-3.5 h-3.5 fill-current" />
                <span>Putar Semua</span>
              </button>
            )}
            <button
              type="button"
              onClick={() => onToggleSubscribe(channel)}
              className={`h-10 px-5 rounded-full text-xs font-semibold inline-flex items-center gap-1.5 transition-colors ${
                isSubscribed
                  ? 'bg-[#18181C] border border-[#26262C] text-[#F4F4F5] hover:bg-[#222228]'
                  : 'bg-[#F4F4F5] text-[#09090B] hover:bg-white'
              }`}
            >
              {isSubscribed && <Bell className="w-3.5 h-3.5 text-[var(--primary)]" />}
              <span>{isSubscribed ? 'Langganan' : 'Subscribe'}</span>
            </button>
          </div>
        </div>

        {/* Channel Navigation Tabs */}
        <div className="px-4 sm:px-6 border-t border-[#26262C] flex items-center gap-1 overflow-x-auto">
          {(
            [
              { id: 'videos', label: `Video (${regularVideos.length})`, icon: <Video className="w-3.5 h-3.5" /> },
              { id: 'shorts', label: `Shorts (${shortVideos.length})`, icon: <Flame className="w-3.5 h-3.5" /> },
              { id: 'popular', label: 'Populer', icon: <TrendingUp className="w-3.5 h-3.5" /> },
              { id: 'about', label: 'Tentang', icon: <Info className="w-3.5 h-3.5" /> },
            ] as const
          ).map((item) => (
            <button
              key={item.id}
              type="button"
              onClick={() => setTab(item.id)}
              className={`h-11 px-3.5 text-xs font-semibold inline-flex items-center gap-1.5 border-b-2 transition-colors whitespace-nowrap ${
                tab === item.id
                  ? 'border-[var(--primary)] text-white'
                  : 'border-transparent text-[#A1A1AA] hover:text-white'
              }`}
            >
              {item.icon}
              <span>{item.label}</span>
            </button>
          ))}
        </div>
      </div>

      {/* Tab Content */}
      {loading ? (
        <div className="py-12 flex flex-col items-center justify-center gap-2 text-xs text-[#A1A1AA]">
          <Loader2 className="w-6 h-6 animate-spin text-[var(--primary)]" />
          <span>Memuat video channel {channel.name}...</span>
        </div>
      ) : tab === 'about' ? (
        <div className="rounded-2xl bg-[#121215] border border-[#26262C] p-5 space-y-3 text-sm text-[#D4D4D8]">
          <h2 className="font-display text-base font-bold text-white">Tentang {channel.name}</h2>
          {channel.channelId && (
            <p className="text-xs text-[#A1A1AA] font-mono-num">Channel ID: {channel.channelId}</p>
          )}
          {channel.url && (
            <a
              href={channel.url}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1.5 text-xs font-medium text-[var(--primary)] hover:underline"
            >
              <span>Buka di YouTube.com</span>
              <ExternalLink className="w-3.5 h-3.5" />
            </a>
          )}
        </div>
      ) : displayedVideos.length === 0 ? (
        <div className="rounded-2xl bg-[#121215] border border-[#26262C] p-10 text-center space-y-2">
          <p className="text-sm font-medium text-[#F4F4F5]">
            Belum ada konten di tab ini.
          </p>
          <p className="text-xs text-[#A1A1AA]">
            Coba pindah ke tab Video atau Populer.
          </p>
        </div>
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-x-4 gap-y-6">
          {displayedVideos.map((v) => (
            <VideoCard
              key={v.videoId}
              video={v}
              onSelect={(vid) => onSelectVideo(vid, displayedVideos)}
              onQuickSave={onQuickSave}
              isSaved={watchLaterSet.has(v.videoId)}
            />
          ))}
        </div>
      )}
    </div>
  );
};
