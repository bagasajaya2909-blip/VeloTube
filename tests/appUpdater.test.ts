import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { checkForAppUpdate, compareSemver } from '../src/lib/appUpdater';

describe('appUpdater', () => {
  it('compares semver versions accurately with or without leading v', () => {
    assert.ok(compareSemver('1.2.0', '1.1.0') > 0);
    assert.ok(compareSemver('v2.0.0', '1.9.9') > 0);
    assert.equal(compareSemver('v1.2.0', '1.2.0'), 0);
    assert.ok(compareSemver('1.1.9', '1.2.0') < 0);
  });

  it('detects newer GitHub release APK asset and marks hasUpdate accurately', async () => {
    const fakeFetch: typeof fetch = async () =>
      new Response(
        JSON.stringify({
          tag_name: 'v1.3.0',
          name: 'VeloTube v1.3.0',
          body: 'New features!',
          html_url: 'https://github.com/bagasajaya2909-blip/VeloTube/releases/tag/v1.3.0',
          published_at: '2026-12-24T00:00:00Z',
          assets: [
            {
              name: 'VeloTube-release.apk',
              browser_download_url:
                'https://github.com/bagasajaya2909-blip/VeloTube/releases/download/v1.3.0/VeloTube-release.apk',
              size: 2400000,
            },
          ],
        }),
        { status: 200 }
      );

    const newer = await checkForAppUpdate('1.2.0', fakeFetch);
    assert.equal(newer.hasUpdate, true);
    assert.equal(newer.tagName, 'v1.3.0');
    assert.equal(newer.apkSizeBytes, 2400000);
    assert.ok(newer.apkUrl?.endsWith('VeloTube-release.apk'));

    const same = await checkForAppUpdate('1.3.0', fakeFetch);
    assert.equal(same.hasUpdate, false);
  });
});
