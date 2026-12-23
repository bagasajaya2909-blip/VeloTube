import type { SearchFilters, VideoItem } from '../types';

export const DEFAULT_SEARCH_FILTERS: SearchFilters = {
  type: 'all',
  duration: 'all',
  sort: 'relevance',
};

export function isShortVideo(video: VideoItem): boolean {
  return video.isShort || (video.durationSec > 0 && video.durationSec <= 65);
}

export function applySearchFilters(videos: VideoItem[], filters: SearchFilters): VideoItem[] {
  let result = videos.filter((v) => {
    if (filters.type === 'shorts' && !isShortVideo(v)) return false;
    if (filters.type === 'video' && isShortVideo(v)) return false;

    if (filters.duration !== 'all' && v.durationSec > 0) {
      if (filters.duration === 'short' && v.durationSec > 240) return false;
      if (filters.duration === 'medium' && (v.durationSec <= 240 || v.durationSec > 1200)) {
        return false;
      }
      if (filters.duration === 'long' && v.durationSec <= 1200) return false;
    }

    return true;
  });

  if (filters.sort === 'views') {
    result = [...result].sort((a, b) => (b.views || 0) - (a.views || 0));
  } else if (filters.sort === 'duration') {
    result = [...result].sort((a, b) => (b.durationSec || 0) - (a.durationSec || 0));
  }

  return result;
}
