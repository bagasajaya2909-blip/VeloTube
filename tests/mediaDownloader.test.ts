import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  base64ToArrayBuffer,
  bytesToBase64,
  floatToInt16Pcm,
  mergeUint8Chunks,
  parseInvidiousStreams,
  sanitizeDownloadFilename,
} from '../src/lib/mediaDownloader';

describe('mediaDownloader helpers', () => {
  it('sanitizes filenames safely and preserves extension', () => {
    assert.equal(sanitizeDownloadFilename('Lagu / Baru: *Test* "2026"?', 'mp3'), 'Lagu Baru Test 2026.mp3');
    assert.equal(sanitizeDownloadFilename('   ', 'mp4'), 'VeloTube_Media.mp4');
    const longTitle = 'A'.repeat(120);
    const res = sanitizeDownloadFilename(longTitle, 'm4a');
    assert.ok(res.endsWith('.m4a'));
    assert.ok(res.length <= 76);
  });

  it('converts float PCM to Int16 PCM with proper clamping', () => {
    const pcm = floatToInt16Pcm(new Float32Array([-1.5, -1, 0, 0.5, 1, 2]));
    assert.equal(pcm[0], -32768);
    assert.equal(pcm[1], -32768);
    assert.equal(pcm[2], 0);
    assert.equal(pcm[3], 16384);
    assert.equal(pcm[4], 32767);
    assert.equal(pcm[5], 32767);
  });

  it('round-trips binary bytes through base64 and merges Uint8Array chunks', () => {
    const merged = mergeUint8Chunks([new Uint8Array([1, 2, 3]), new Uint8Array([250, 255])]);
    assert.deepEqual(Array.from(merged), [1, 2, 3, 250, 255]);

    const b64 = bytesToBase64(merged);
    const decoded = new Uint8Array(base64ToArrayBuffer(b64));
    assert.deepEqual(Array.from(decoded), [1, 2, 3, 250, 255]);
  });

  it('parses Invidious formatStreams and adaptiveFormats sorted by quality', () => {
    const parsed = parseInvidiousStreams({
      formatStreams: [
        { url: 'https://cdn.example/360.mp4', type: 'video/mp4; codecs="avc1"', qualityLabel: '360p' },
        { url: 'https://cdn.example/720.mp4', type: 'video/mp4; codecs="avc1"', qualityLabel: '720p' },
        { url: 'http://insecure.example/bad.mp4', type: 'video/mp4', qualityLabel: '1080p' },
      ],
      adaptiveFormats: [
        { url: 'https://cdn.example/opus.webm', type: 'audio/webm; codecs="opus"', bitrate: '160000' },
        { url: 'https://cdn.example/aac.m4a', type: 'audio/mp4; codecs="mp4a"', bitrate: '128000' },
      ],
    });

    assert.equal(parsed.videos.length, 2);
    assert.equal(parsed.videos[0].height, 720);
    assert.equal(parsed.videos[1].height, 360);
    assert.equal(parsed.audios.length, 2);
    assert.equal(parsed.audios[0].ext, 'm4a');
    assert.equal(parsed.audios[1].ext, 'webm');
  });
});
