import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  addVideoToYouTubePlaylist,
  createYouTubePlaylist,
  extractYouTubePlaylistId,
  fetchYouTubeAccountData,
  formatDurationSeconds,
  getYouTubeVideoRating,
  mergeSyncedPlaylists,
  mergeSyncedSubscriptions,
  parseIsoDurationToSeconds,
  postYouTubeComment,
  rateYouTubeVideo,
  removeVideoFromYouTubePlaylist,
  replyToYouTubeComment,
  subscribeYouTubeChannel,
  unsubscribeYouTubeChannel,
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

  it('rates videos, reads current rating, and posts public comments via YouTube Data API v3', async () => {
    const calls: Array<{ url: string; method: string; body?: string }> = [];
    const fakeFetch: typeof fetch = async (input, init) => {
      const url = String(input);
      const method = init?.method || 'GET';
      calls.push({ url, method, body: typeof init?.body === 'string' ? init.body : undefined });

      if (url.includes('/videos/rate?')) {
        return new Response(null, { status: 204 });
      }
      if (url.includes('/videos/getRating?')) {
        return new Response(JSON.stringify({ items: [{ videoId: 'dQw4w9WgXcQ', rating: 'like' }] }), {
          status: 200,
        });
      }
      if (url.includes('/commentThreads?')) {
        return new Response(
          JSON.stringify({
            id: 'UgxComment123',
            snippet: {
              topLevelComment: {
                snippet: {
                  authorDisplayName: 'Bagas',
                  authorProfileImageUrl: 'https://img.example/avatar.jpg',
                  textOriginal: 'Mantap banget videonya!',
                  likeCount: 0,
                },
              },
            },
          }),
          { status: 200 }
        );
      }
      return new Response('{}', { status: 404 });
    };

    await rateYouTubeVideo('tok', 'dQw4w9WgXcQ', 'like', fakeFetch);
    assert.equal(calls[0].method, 'POST');
    assert.ok(calls[0].url.includes('/videos/rate?id=dQw4w9WgXcQ&rating=like'));

    const rating = await getYouTubeVideoRating('tok', 'dQw4w9WgXcQ', fakeFetch);
    assert.equal(rating, 'like');

    const posted = await postYouTubeComment('tok', 'dQw4w9WgXcQ', '  Mantap banget videonya!  ', fakeFetch);
    assert.equal(posted.id, 'UgxComment123');
    assert.equal(posted.author, 'Bagas');
    assert.equal(posted.text, 'Mantap banget videonya!');
    assert.equal(posted.published, 'Baru saja');
  });

  it('handles 2-way subscribe (including duplicate tolerance) and unsubscribe', async () => {
    const validChannelId = 'UC1234567890123456789012';
    const calls: Array<{ url: string; method: string }> = [];
    const fakeFetch: typeof fetch = async (input, init) => {
      const url = String(input);
      const method = init?.method || 'GET';
      calls.push({ url, method });

      if (method === 'POST' && url.includes('/subscriptions?part=snippet')) {
        return new Response(
          JSON.stringify({
            error: {
              code: 400,
              message: 'The subscription that you are trying to create already exists.',
              errors: [{ reason: 'subscriptionDuplicate' }],
            },
          }),
          { status: 400 }
        );
      }
      if (method === 'GET' && url.includes('/subscriptions?part=id&mine=true')) {
        return new Response(JSON.stringify({ items: [{ id: 'sub_abc_999' }] }), { status: 200 });
      }
      if (method === 'DELETE' && url.includes('/subscriptions?id=sub_abc_999')) {
        return new Response(null, { status: 204 });
      }
      return new Response('{}', { status: 404 });
    };

    // Should silently succeed on duplicate subscription
    await subscribeYouTubeChannel('tok', validChannelId, fakeFetch);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].method, 'POST');

    // Should ignore non-UC synthetic IDs without calling network
    await subscribeYouTubeChannel('tok', 'name:LocalChannel', fakeFetch);
    assert.equal(calls.length, 1);

    // Should look up subscription ID and DELETE it
    await unsubscribeYouTubeChannel('tok', validChannelId, fakeFetch);
    assert.equal(calls.length, 3);
    assert.equal(calls[1].method, 'GET');
    assert.equal(calls[2].method, 'DELETE');
    assert.ok(calls[2].url.includes('id=sub_abc_999'));
  });

  it('creates YouTube playlists, adds/removes items, and replies to comments', async () => {
    assert.equal(extractYouTubePlaylistId('yt-PL1234567890abcd'), 'PL1234567890abcd');
    assert.equal(extractYouTubePlaylistId('yt-liked-videos'), null);
    assert.equal(extractYouTubePlaylistId('watch-later'), null);

    const calls: Array<{ url: string; method: string }> = [];
    const fakeFetch: typeof fetch = async (input, init) => {
      const url = String(input);
      const method = init?.method || 'GET';
      calls.push({ url, method });

      if (method === 'POST' && url.includes('/playlists?part=snippet,status')) {
        return new Response(
          JSON.stringify({ id: 'PL_CREATED_12345', snippet: { title: 'Favorit Baru' } }),
          { status: 200 }
        );
      }
      if (method === 'POST' && url.includes('/playlistItems?part=snippet')) {
        return new Response(JSON.stringify({ id: 'PLI_ADDED_1' }), { status: 200 });
      }
      if (method === 'GET' && url.includes('/playlistItems?part=id')) {
        return new Response(JSON.stringify({ items: [{ id: 'PLI_ADDED_1' }] }), { status: 200 });
      }
      if (method === 'DELETE' && url.includes('/playlistItems?id=PLI_ADDED_1')) {
        return new Response(null, { status: 204 });
      }
      if (method === 'POST' && url.includes('/comments?part=snippet')) {
        return new Response(
          JSON.stringify({
            id: 'UgxReply999',
            snippet: {
              authorDisplayName: 'Bagas',
              textOriginal: 'Setuju banget!',
              likeCount: 0,
            },
          }),
          { status: 200 }
        );
      }
      return new Response('{}', { status: 404 });
    };

    const createdPl = await createYouTubePlaylist('tok', 'Favorit Baru', fakeFetch);
    assert.equal(createdPl.youtubeId, 'PL_CREATED_12345');
    assert.equal(createdPl.localId, 'yt-PL_CREATED_12345');

    await addVideoToYouTubePlaylist('tok', 'PL_CREATED_12345', 'dQw4w9WgXcQ', fakeFetch);
    await removeVideoFromYouTubePlaylist('tok', 'PL_CREATED_12345', 'dQw4w9WgXcQ', fakeFetch);
    assert.equal(calls.filter((c) => c.method === 'DELETE').length, 1);

    const reply = await replyToYouTubeComment('tok', 'UgxParent1', '  Setuju banget! ', fakeFetch);
    assert.equal(reply.id, 'UgxReply999');
    assert.equal(reply.text, 'Setuju banget!');
  });
});
