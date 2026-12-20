import test from 'node:test';
import assert from 'node:assert/strict';
import { isSafeApkId, normalizeBasePath, resolveRoute } from '../lib/router.mjs';

test('normalizeBasePath normalizes leading/trailing slashes and rejects unsafe paths', () => {
    assert.equal(normalizeBasePath(undefined), '/runtracker');
    assert.equal(normalizeBasePath(''), '/runtracker');
    assert.equal(normalizeBasePath('runtracker/'), '/runtracker');
    assert.equal(normalizeBasePath('/runtracker///'), '/runtracker');
    assert.equal(normalizeBasePath('/'), '');
    assert.equal(normalizeBasePath('/../bad'), '/runtracker');
    assert.equal(normalizeBasePath('/bad\\path'), '/runtracker');
    assert.equal(normalizeBasePath('/bad?query'), '/runtracker');
});

test('resolveRoute handles bare basePath 308 redirect and both prefixed and unprefixed routes', () => {
    // Bare /runtracker (with or without query string) redirects 308 -> /runtracker/
    assert.deepEqual(resolveRoute('/runtracker', '/runtracker'), {
        kind: 'redirect',
        status: 308,
        location: '/runtracker/',
    });
    assert.deepEqual(resolveRoute('/runtracker?foo=1', '/runtracker'), {
        kind: 'redirect',
        status: 308,
        location: '/runtracker/',
    });

    // Prefixed routes (direct local access http://127.0.0.1:4475/runtracker/...)
    assert.deepEqual(resolveRoute('/runtracker/', '/runtracker'), {
        kind: 'asset',
        file: 'index.html',
        contentType: 'text/html; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/runtracker/app.js?v=1', '/runtracker'), {
        kind: 'asset',
        file: 'app.js',
        contentType: 'application/javascript; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/runtracker/styles.css', '/runtracker'), {
        kind: 'asset',
        file: 'styles.css',
        contentType: 'text/css; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/runtracker/lib/gpxSummary.mjs', '/runtracker'), {
        kind: 'asset',
        file: 'lib/gpxSummary.mjs',
        contentType: 'application/javascript; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/runtracker/healthz', '/runtracker'), { kind: 'healthz' });
    assert.deepEqual(resolveRoute('/runtracker/api/apks', '/runtracker'), { kind: 'api_apks' });
    assert.deepEqual(resolveRoute('/runtracker/apk/debug', '/runtracker'), { kind: 'apk', id: 'debug' });
    assert.deepEqual(resolveRoute('/runtracker/apk/app-debug.apk', '/runtracker'), {
        kind: 'apk',
        id: 'app-debug.apk',
    });

    // Unprefixed routes (after Tailscale Funnel --set-path=/runtracker strips prefix)
    assert.deepEqual(resolveRoute('/', '/runtracker'), {
        kind: 'asset',
        file: 'index.html',
        contentType: 'text/html; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/healthz', '/runtracker'), { kind: 'healthz' });
    assert.deepEqual(resolveRoute('/api/apks', '/runtracker'), { kind: 'api_apks' });
    assert.deepEqual(resolveRoute('/apk/app-release-unsigned.apk', '/runtracker'), {
        kind: 'apk',
        id: 'app-release-unsigned.apk',
    });
    assert.deepEqual(resolveRoute('/apk/release', '/runtracker'), { kind: 'apk', id: 'release' });
});

test('resolveRoute and isSafeApkId fail closed on path traversal, encoded dots, null bytes, and non-allowlisted files', () => {
    const hostileUrls = [
        '/../etc/passwd',
        '/runtracker/../server.mjs',
        '/runtracker//',
        '/runtracker/apk/..',
        '/runtracker/apk/..%2fsecret.apk',
        '/runtracker/apk/../secret.apk',
        '/runtracker/apk/%2e%2e/secret.apk',
        '/runtracker/apk/%2E%2E%2Fsecret.apk',
        '/runtracker/apk/%252e%252e/secret.apk',
        '/runtracker/%252e%252e/server.mjs',
        '/runtracker/apk/foo\\bar.apk',
        '/runtracker/apk/app%00.apk',
        '/runtracker/apk/app..debug.apk',
        '/runtracker/apk/.hidden.apk',
        '/runtracker/apk/not-an-apk.txt',
        '/runtracker/apk/nested/app-debug.apk',
        '/runtracker/server.mjs',
        '/runtracker/lib/router.mjs',
        '/test/router.test.mjs',
        '/runtracker/%ZZ',
        '',
        'relative/path',
    ];

    for (const url of hostileUrls) {
        assert.deepEqual(resolveRoute(url, '/runtracker'), { kind: 'not_found' }, `Expected not_found for ${url}`);
    }

    assert.equal(isSafeApkId('app-debug.apk'), true);
    assert.equal(isSafeApkId('debug'), true);
    assert.equal(isSafeApkId('release'), true);
    assert.equal(isSafeApkId('custom_build-1.2.apk'), true);
    assert.equal(isSafeApkId('app..debug.apk'), false);
    assert.equal(isSafeApkId('bad/name.apk'), false);
    assert.equal(isSafeApkId('bad\\name.apk'), false);
});

test('web/lib pure-core modules contain zero fs/http/DOM/eval/innerHTML usage and UI avoids innerHTML', async () => {
    const fs = await import('node:fs/promises');
    const path = await import('node:path');
    const url = await import('node:url');
    const rootDir = path.resolve(path.dirname(url.fileURLToPath(import.meta.url)), '..');

    for (const rel of ['lib/router.mjs', 'lib/gpxSummary.mjs']) {
        const src = await fs.readFile(path.join(rootDir, rel), 'utf8');
        for (const forbidden of ['node:fs', 'node:http', 'node:path', 'document.', 'window.', 'innerHTML', 'eval(']) {
            assert.equal(src.includes(forbidden), false, `${rel} must not reference ${forbidden}`);
        }
    }

    const appJs = await fs.readFile(path.join(rootDir, 'public/app.js'), 'utf8');
    assert.equal(appJs.includes('innerHTML'), false, 'public/app.js must never use innerHTML');
    assert.equal(appJs.includes('eval('), false, 'public/app.js must never use eval(');
});
