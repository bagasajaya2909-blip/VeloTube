import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  fetchYouTubeAccountData,
  formatDurationSeconds,
  mergeSyncedPlaylists,
  mergeSyncedSubscriptions,
  parseIsoDurationToSeconds,
  YouTubeApiSyncError,
} from '../src/lib/youtubeAccountSync';

describe('youtubeAccountSync helpers', () => {
  it('parses ISO-8601 durations and formats labels accurately', () => {
    assert.equal(parseIsoDurationToSeconds('PT1H2M3S'), 3723);
    assert.equal(parseIsoDurationToSeconds('PT14M5S'), 845);
    assert.equal(parseIsoDurationToSeconds('PT42S'), 42);
    assert.equal(parseIsoDurationToSeconds('invalid'), 0);

    assert.equal(formatDurationSeconds(3723), '1:02:03');
    assert.equal(formatDurationSeconds(845), '14:05');
    assert.equal(formatDurationSeconds(0), '');
  });

  it('fetches subscriptions, liked videos, and playlist items while filtering deleted entries', async () => {
    const fakeFetch: typeof fetch = async (input) => {
      const url = String(input);
      if (url.includes('/subscriptions?')) {
        return new Response(
          JSON.stringify({
            items: [
              {
                snippet: {
                  title: 'GadgetIn',
                  resourceId: { channelId: 'UC123' },
                  thumbnails: { medium: { url: 'https://img.example/ch1.jpg' } },
                },
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes('/playlists?')) {
        return new Response(
          JSON.stringify({
            items: [
              { id: 'PL_MUSIC', snippet: { title: 'Lagu Santai' }, contentDetails: { itemCount: 2 } },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes('/videos?')) {
        return new Response(
          JSON.stringify({
            items: [
              {
                id: 'vidLike1',
                snippet: { title: 'Video Favorit', channelTitle: 'Ch A', channelId: 'UCa' },
                contentDetails: { duration: 'PT3M10S' },
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes('/playlistItems?')) {
        return new Response(
          JSON.stringify({
            items: [
              {
                snippet: {
                  title: 'Track 1',
                  videoOwnerChannelTitle: 'Artist 1',
                  resourceId: { videoId: 'vidTrack1' },
                },
              },
              {
                snippet: {
                  title: 'Deleted video',
                  resourceId: { videoId: 'vidDead' },
                },
              },
            ],
          }),
          { status: 200 }
        );
      }
      return new Response('{}', { status: 404 });
    };

    const result = await fetchYouTubeAccountData('fake-token', fakeFetch);
    assert.equal(result.subscriptions.length, 1);
    assert.equal(result.subscriptions[0].channelId, 'UC123');
    assert.equal(result.likedCount, 1);
    assert.equal(result.playlists.length, 2);
    assert.equal(result.playlists[0].id, 'yt-liked-videos');
    assert.equal(result.playlists[0].items[0].durationLabel, '3:10');
    assert.equal(result.playlists[1].id, 'yt-PL_MUSIC');
    assert.equal(result.playlists[1].items.length, 1);
    assert.equal(result.playlists[1].items[0].videoId, 'vidTrack1');
  });

  it('throws API_NOT_ENABLED when YouTube Data API v3 is disabled', async () => {
    const fakeFetch: typeof fetch = async () =>
      new Response(
        JSON.stringify({
          error: {
            code: 403,
            message: 'YouTube Data API v3 has not been used in project before or it is disabled.',
            errors: [{ reason: 'accessNotConfigured' }],
          },
        }),
        { status: 403 }
      );

    await assert.rejects(
      () => fetchYouTubeAccountData('fake-token', fakeFetch),
      (err: unknown) => err instanceof YouTubeApiSyncError && err.code === 'API_NOT_ENABLED'
    );
  });

  it('merges playlists and subscriptions without duplicating or deleting local items', () => {
    const mergedPlaylists = mergeSyncedPlaylists(
      [
        { id: 'watch-later', name: 'Tonton Nanti', isWatchLater: true, items: [] },
        { id: 'yt-PL1', name: 'Old Name', isWatchLater: false, items: [] },
      ],
      [
        { id: 'yt-PL1', name: 'Updated Name', isWatchLater: false, items: [] },
        { id: 'yt-PL2', name: 'New YT Playlist', isWatchLater: false, items: [] },
      ]
    );
    assert.equal(mergedPlaylists.length, 3);
    assert.equal(mergedPlaylists[0].id, 'watch-later');
    assert.equal(mergedPlaylists[1].name, 'Updated Name');
    assert.equal(mergedPlaylists[2].id, 'yt-PL2');

    const mergedSubs = mergeSyncedSubscriptions(
      [{ channelId: 'UC1', name: 'Local Ch', url: 'https://youtube.com/channel/UC1', thumbnail: '' }],
      [
        { channelId: 'UC1', name: 'Local Ch', url: 'https://youtube.com/channel/UC1', thumbnail: 'https://img/1.jpg' },
        { channelId: 'UC2', name: 'New Ch', url: 'https://youtube.com/channel/UC2', thumbnail: 'https://img/2.jpg' },
      ]
    );
    assert.equal(mergedSubs.length, 2);
    assert.equal(mergedSubs[0].thumbnail, 'https://img/1.jpg');
    assert.equal(mergedSubs[1].channelId, 'UC2');
  });
});
