import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { applySearchFilters, DEFAULT_SEARCH_FILTERS } from '../src/lib/searchFilters';
import type { VideoItem } from '../src/types';

function makeVideo(patch: Partial<VideoItem>): VideoItem {
  return {
    videoId: 'aaaaaaaaaaa',
    title: 'Sample',
    channelName: 'Ch',
    channelId: 'UC1234567890123456789012',
    channelUrl: '',
    thumbnail: '',
    durationSec: 300,
    durationLabel: '5:00',
    views: 1000,
    viewsLabel: '1K',
    publishedLabel: '',
    description: '',
    isShort: false,
    ...patch,
  };
}

describe('searchFilters', () => {
  const sample = [
    makeVideo({ videoId: 's1', title: 'Short Clip', durationSec: 45, views: 50000, isShort: true }),
    makeVideo({ videoId: 'v1', title: 'Medium Vid', durationSec: 600, views: 12000, isShort: false }),
    makeVideo({ videoId: 'v2', title: 'Long Podcast', durationSec: 2400, views: 90000, isShort: false }),
  ];

  it('filters by type (shorts vs regular videos)', () => {
    const shortsOnly = applySearchFilters(sample, { ...DEFAULT_SEARCH_FILTERS, type: 'shorts' });
    assert.deepEqual(shortsOnly.map((v) => v.videoId), ['s1']);

    const videosOnly = applySearchFilters(sample, { ...DEFAULT_SEARCH_FILTERS, type: 'video' });
    assert.deepEqual(videosOnly.map((v) => v.videoId), ['v1', 'v2']);
  });

  it('filters by duration bucket and sorts by views or duration', () => {
    const longOnly = applySearchFilters(sample, { ...DEFAULT_SEARCH_FILTERS, duration: 'long' });
    assert.deepEqual(longOnly.map((v) => v.videoId), ['v2']);

    const byViews = applySearchFilters(sample, { ...DEFAULT_SEARCH_FILTERS, sort: 'views' });
    assert.deepEqual(byViews.map((v) => v.videoId), ['v2', 's1', 'v1']);

    const byDuration = applySearchFilters(sample, { ...DEFAULT_SEARCH_FILTERS, sort: 'duration' });
    assert.deepEqual(byDuration.map((v) => v.videoId), ['v2', 'v1', 's1']);
  });
});
