import assert from 'node:assert/strict';
import http from 'node:http';
import { after, before, describe, it } from 'node:test';
import {
  createApp,
  decodeXmlEntities,
  formatDuration,
  formatViews,
  parseChaptersFromDescription,
  parseYouTubeAtomFeed,
  validateYouTubeUrl,
} from '../server.ts';

describe('server helper functions', () => {
  it('decodes named, decimal, and hexadecimal XML/HTML entities without double-unescaping', () => {
    assert.equal(
      decodeXmlEntities('Rock &amp; Roll &#39;Live&#x27; &quot;2026&quot; &apos;OK&apos; &lt;3&gt;'),
      `Rock & Roll 'Live' "2026" 'OK' <3>`
    );
    assert.equal(decodeXmlEntities('&amp;lt;script&amp;gt;'), '&lt;script&gt;');
  });

  it('formats durations and views safely', () => {
    assert.equal(formatDuration(0), '0:00');
    assert.equal(formatDuration(65), '1:05');
    assert.equal(formatDuration(3661), '1:01:01');
    assert.equal(formatDuration(Number.NaN), '0:00');
    assert.equal(formatViews(1500), '1.5 rb');
    assert.equal(formatViews(2_500_000), '2.5 jt');
  });

  it('parses chapters from descriptions cleanly', () => {
    const chapters = parseChaptersFromDescription('0:00 Intro\n1:25 - Main Topic\n1:02:03 Finale');
    assert.equal(chapters.length, 3);
    assert.deepEqual(chapters[0], { timeSec: 0, label: 'Intro', timestamp: '0:00' });
    assert.deepEqual(chapters[1], { timeSec: 85, label: 'Main Topic', timestamp: '1:25' });
    assert.deepEqual(chapters[2], { timeSec: 3723, label: 'Finale', timestamp: '1:02:03' });
  });

  it('parses YouTube Atom feeds with publishedAtMs and protects against invalid dates', () => {
    const xml = `
      <feed>
        <title>Channel &amp; Co</title>
        <entry>
          <yt:videoId>dQw4w9WgXcQ</yt:videoId>
          <title>Older Video &#x27;Test&#x27;</title>
          <author><name>Creator</name></author>
          <published>2026-12-20T10:00:00+00:00</published>
          <media:statistics views="12000" />
        </entry>
        <entry>
          <yt:videoId>abcDEF12345</yt:videoId>
          <title>Bad Date Video #shorts</title>
          <published>not-a-date</published>
        </entry>
      </feed>
    `;
    const items = parseYouTubeAtomFeed(xml, 'UC1234567890123456789012');
    assert.equal(items.length, 2);
    assert.equal(items[0].title, "Older Video 'Test'");
    assert.ok((items[0].publishedAtMs || 0) > 0);
    assert.equal(items[1].publishedLabel, '');
    assert.equal(items[1].publishedAtMs, 0);
    assert.equal(items[1].isShort, true);
  });

  it('validates YouTube URLs strictly against SSRF, custom ports, and credentials', () => {
    const ok = validateYouTubeUrl('http://www.youtube.com/watch?v=dQw4w9WgXcQ');
    assert.equal(ok.ok, true);
    if (ok.ok) assert.equal(ok.url.protocol, 'https:');

    assert.equal(validateYouTubeUrl('https://evil.example.com/watch?v=dQw4w9WgXcQ').ok, false);
    assert.equal(validateYouTubeUrl('https://www.youtube.com:8080/@channel').ok, false);
    assert.equal(validateYouTubeUrl('https://user:pass@www.youtube.com/@channel').ok, false);
    assert.equal(validateYouTubeUrl('javascript:alert(1)').ok, false);
  });
});

describe('Express API security and validation', () => {
  let server: http.Server;
  let baseUrl: string;

  before(async () => {
    const app = createApp();
    server = http.createServer(app);
    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    const addr = server.address();
    if (!addr || typeof addr === 'string') throw new Error('Failed to bind test server');
    baseUrl = `http://127.0.0.1:${addr.port}`;
  });

  after(async () => {
    await new Promise<void>((resolve, reject) => server.close((err) => (err ? reject(err) : resolve())));
  });

  it('serves /api/health with security headers and hides x-powered-by', async () => {
    const res = await fetch(`${baseUrl}/api/health`);
    assert.equal(res.status, 200);
    assert.equal(res.headers.get('x-powered-by'), null);
    assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
    assert.equal(res.headers.get('x-frame-options'), 'SAMEORIGIN');
    const body = (await res.json()) as { status: string };
    assert.equal(body.status, 'ok');
  });

  it('returns 404 JSON for unknown /api routes', async () => {
    const res = await fetch(`${baseUrl}/api/does-not-exist`);
    assert.equal(res.status, 404);
    const body = (await res.json()) as { error: string };
    assert.ok(body.error.length > 0);
  });

  it('rejects invalid video IDs and non-YouTube or custom-port URLs with 400', async () => {
    const badVideo = await fetch(`${baseUrl}/api/youtube/video/not-valid`);
    assert.equal(badVideo.status, 400);

    const badHost = await fetch(`${baseUrl}/api/youtube/resolve?url=${encodeURIComponent('https://example.com/@test')}`);
    assert.equal(badHost.status, 400);

    const badPort = await fetch(`${baseUrl}/api/youtube/resolve?url=${encodeURIComponent('https://youtube.com:8443/@test')}`);
    assert.equal(badPort.status, 400);

    const badComments = await fetch(`${baseUrl}/api/youtube/comments/short`);
    assert.equal(badComments.status, 400);
  });
});
