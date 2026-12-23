import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  decodeEntities,
  extractYtInitialDataVideos,
  parseAtomFeed,
  parseChapters,
  sha256HexPrefix,
} from '../src/lib/nativeYoutubeService.ts';

describe('nativeYoutubeService standalone helpers', () => {
  it('computes 4-char SHA-256 hex prefix for SponsorBlock privacy API', async () => {
    const prefix = await sha256HexPrefix('dQw4w9WgXcQ', 4);
    assert.match(prefix, /^[0-9a-f]{4}$/);
    assert.equal(prefix.length, 4);
  });

  it('decodes XML/HTML entities safely', () => {
    assert.equal(decodeEntities('A &amp; B &#x27;C&#39; &quot;D&quot;'), `A & B 'C' "D"`);
  });

  it('parses chapters cleanly', () => {
    const chapters = parseChapters('0:00 Start\n02:30 - Demo\n1:00:05 End');
    assert.equal(chapters.length, 3);
    assert.equal(chapters[1].timeSec, 150);
    assert.equal(chapters[2].timestamp, '1:00:05');
  });

  it('extracts videos from YouTube ytInitialData HTML fallback', () => {
    const html = `<script>var ytInitialData = {"contents":{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"runs":[{"text":"Test Direct Video"}]},"ownerText":{"runs":[{"text":"Test Channel","navigationEndpoint":{"browseEndpoint":{"browseId":"UC1234567890123456789012","canonicalBaseUrl":"/@test"}}}]},"lengthText":{"simpleText":"3:32"},"viewCountText":{"simpleText":"1,234,567 views"},"publishedTimeText":{"simpleText":"2 days ago"}}}};</script>`;
    const videos = extractYtInitialDataVideos(html);
    assert.equal(videos.length, 1);
    assert.equal(videos[0].videoId, 'dQw4w9WgXcQ');
    assert.equal(videos[0].title, 'Test Direct Video');
    assert.equal(videos[0].channelId, 'UC1234567890123456789012');
    assert.equal(videos[0].durationSec, 212);
    assert.equal(videos[0].isShort, false);
  });

  it('parses Atom XML feed entries with chronological timestamps', () => {
    const xml = `<feed><title>My Channel</title><entry><yt:videoId>abcDEF12345</yt:videoId><title>Hello</title><published>2026-12-22T00:00:00Z</published></entry></feed>`;
    const items = parseAtomFeed(xml, 'UC1234567890123456789012');
    assert.equal(items.length, 1);
    assert.ok(items[0].publishedAtMs > 0);
  });
});
