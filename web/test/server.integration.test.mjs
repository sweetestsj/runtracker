import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { createServer } from '../server.mjs';

async function startTestServer(apkDir, basePath = '/runtracker', buildSha) {
    const opts = { apkDir, basePath };
    if (buildSha !== undefined) {
        opts.buildSha = buildSha;
    }
    const server = createServer(opts);
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const addr = server.address();
    return {
        server,
        baseUrl: `http://127.0.0.1:${addr.port}`,
    };
}

test('Companion HTTP server handles redirects, dual-prefix routes, APK streaming, 404 traversal guards, and security headers', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-web-test-'));
    const debugDir = path.join(tmpDir, 'debug');
    const releaseDir = path.join(tmpDir, 'release');
    await fs.mkdir(debugDir, { recursive: true });
    await fs.mkdir(releaseDir, { recursive: true });

    const debugBytes = Buffer.from('PK\x03\x04fake-debug-apk-bytes');
    const releaseBytes = Buffer.from('PK\x03\x04fake-release-apk-bytes');
    await fs.writeFile(path.join(debugDir, 'app-debug.apk'), debugBytes);
    await fs.writeFile(path.join(releaseDir, 'app-release-unsigned.apk'), releaseBytes);

    const { server, baseUrl } = await startTestServer(tmpDir, '/runtracker');
    t.after(async () => {
        await new Promise((resolve) => server.close(resolve));
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    // 1. Bare /runtracker redirects 308 -> /runtracker/
    const redirResp = await fetch(`${baseUrl}/runtracker`, { redirect: 'manual' });
    assert.equal(redirResp.status, 308);
    assert.equal(redirResp.headers.get('location'), '/runtracker/');

    // 2. Both prefixed (/runtracker/) and unprefixed (/) serve index.html with CSP & nosniff headers
    for (const p of ['/runtracker/', '/']) {
        const resp = await fetch(`${baseUrl}${p}`);
        assert.equal(resp.status, 200);
        assert.equal(resp.headers.get('x-content-type-options'), 'nosniff');
        assert.equal(resp.headers.get('referrer-policy'), 'no-referrer');
        const csp = resp.headers.get('content-security-policy') || '';
        assert.ok(csp.includes("default-src 'self'"));
        assert.ok(csp.includes("base-uri 'self'"));
        const html = await resp.text();
        assert.ok(html.includes('<base href="/runtracker/" />'));
        assert.equal(resp.headers.get('content-length'), String(Buffer.byteLength(html, 'utf8')));
        assert.ok(html.includes('./styles.css'));
        assert.ok(html.includes('./app.js'));
    }

    // 3. Static JS/CSS/ESM modules resolve cleanly
    for (const assetPath of ['/runtracker/app.js', '/runtracker/styles.css', '/runtracker/lib/gpxSummary.mjs']) {
        const resp = await fetch(`${baseUrl}${assetPath}`);
        assert.equal(resp.status, 200, `Expected 200 for ${assetPath}`);
    }

    // 4. Healthz works on both prefixed and unprefixed paths and reports default buildSha
    for (const healthPath of ['/runtracker/healthz', '/healthz']) {
        const resp = await fetch(`${baseUrl}${healthPath}`);
        assert.equal(resp.status, 200);
        const body = await resp.json();
        assert.equal(body.status, 'ok');
        assert.equal(body.basePath, '/runtracker');
        assert.equal(body.buildSha, 'dev');
    }

    // 5. /api/apks works on both prefixed and unprefixed paths
    for (const apiPath of ['/runtracker/api/apks', '/api/apks']) {
        const resp = await fetch(`${baseUrl}${apiPath}`);
        assert.equal(resp.status, 200);
        const body = await resp.json();
        assert.equal(body.apks.length, 2);
        assert.equal(body.apks[0].id, 'app-debug.apk');
        assert.equal(body.apks[0].variant, 'debug');
        assert.equal(body.apks[0].downloadPath, './apk/app-debug.apk');
        assert.equal(body.apks[1].id, 'app-release-unsigned.apk');
        assert.equal(body.apks[1].variant, 'release');
    }

    // 6. APK downloads stream exact bytes with Android package MIME type & attachment disposition
    for (const [urlPath, expectedBytes, expectedFilename] of [
        ['/runtracker/apk/debug', debugBytes, 'app-debug.apk'],
        ['/runtracker/apk/app-debug.apk', debugBytes, 'app-debug.apk'],
        ['/apk/release', releaseBytes, 'app-release-unsigned.apk'],
        ['/apk/app-release-unsigned.apk', releaseBytes, 'app-release-unsigned.apk'],
    ]) {
        const resp = await fetch(`${baseUrl}${urlPath}`);
        assert.equal(resp.status, 200);
        assert.equal(resp.headers.get('content-type'), 'application/vnd.android.package-archive');
        assert.equal(resp.headers.get('content-disposition'), `attachment; filename="${expectedFilename}"`);
        assert.equal(resp.headers.get('content-length'), String(expectedBytes.length));
        const buf = Buffer.from(await resp.arrayBuffer());
        assert.deepEqual(buf, expectedBytes);
    }

    // 7. Missing APK and path traversal attempts fail closed with 404
    for (const badPath of [
        '/runtracker/apk/nonexistent.apk',
        '/runtracker/apk/%2e%2e/server.mjs',
        '/runtracker/server.mjs',
        '/test/server.integration.test.mjs',
    ]) {
        const resp = await fetch(`${baseUrl}${badPath}`);
        assert.equal(resp.status, 404, `Expected 404 for ${badPath}`);
    }

    // 7b. Symlink inside apkDir pointing outside apkDir must be rejected cleanly
    const outsideSecret = path.join(os.tmpdir(), `outside-secret-${Date.now()}.apk`);
    await fs.writeFile(outsideSecret, Buffer.from('secret-outside-apkdir'));
    const symlinkApk = path.join(tmpDir, 'escaped.apk');
    await fs.symlink(outsideSecret, symlinkApk);
    t.after(async () => {
        await fs.rm(outsideSecret, { force: true });
    });

    const symlinkApiResp = await fetch(`${baseUrl}/runtracker/api/apks`);
    assert.equal(symlinkApiResp.status, 200);
    const symlinkApiPayload = await symlinkApiResp.json();
    assert.equal(symlinkApiPayload.apks.some((a) => a.id === 'escaped.apk'), false);

    const symlinkDownloadResp = await fetch(`${baseUrl}/runtracker/apk/escaped.apk`);
    assert.equal(symlinkDownloadResp.status, 404);

    // 8. Unsupported HTTP methods return 405, HEAD returns headers without body
    for (const method of ['POST', 'DELETE', 'PUT']) {
        const methodResp = await fetch(`${baseUrl}/runtracker/api/apks`, { method });
        assert.equal(methodResp.status, 405, `Expected 405 for ${method}`);
    }

    const headRootResp = await fetch(`${baseUrl}/`, { method: 'HEAD' });
    assert.equal(headRootResp.status, 200);
    assert.equal((await headRootResp.arrayBuffer()).byteLength, 0);

    const headApkResp = await fetch(`${baseUrl}/runtracker/apk/app-debug.apk`, { method: 'HEAD' });
    assert.equal(headApkResp.status, 200);
    assert.equal(headApkResp.headers.get('content-length'), String(debugBytes.length));
    assert.equal((await headApkResp.arrayBuffer()).byteLength, 0);

    const headHealthResp = await fetch(`${baseUrl}/runtracker/healthz`, { method: 'HEAD' });
    assert.equal(headHealthResp.status, 200);
    assert.equal((await headHealthResp.arrayBuffer()).byteLength, 0);
});

test('Tailscale Funnel stripped GET / injects <base href="/runtracker/"> with exact UTF-8 Content-Length and resolves all assets on both prefixes', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-tailscale-test-'));
    const debugDir = path.join(tmpDir, 'debug');
    await fs.mkdir(debugDir, { recursive: true });
    await fs.writeFile(path.join(debugDir, 'app-debug.apk'), Buffer.from('PK\x03\x04tailscale-apk'));

    const { server, baseUrl } = await startTestServer(tmpDir, '/runtracker');
    t.after(async () => {
        await new Promise((resolve) => server.close(resolve));
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    // Simulate Tailscale Funnel stripping /runtracker when user opens https://example.ts.net/runtracker (no trailing slash)
    const getResp = await fetch(`${baseUrl}/`);
    assert.equal(getResp.status, 200);
    const csp = getResp.headers.get('content-security-policy') || '';
    assert.ok(csp.includes("base-uri 'self'"));

    const html = await getResp.text();
    const expectedByteLen = String(Buffer.byteLength(html, 'utf8'));
    assert.equal(getResp.headers.get('content-length'), expectedByteLen);

    // HEAD / and HEAD /runtracker/ must report identical Content-Length to GET /
    for (const headPath of ['/', '/runtracker/', '/index.html', '/runtracker/index.html']) {
        const headResp = await fetch(`${baseUrl}${headPath}`, { method: 'HEAD' });
        assert.equal(headResp.status, 200, `Expected 200 for HEAD ${headPath}`);
        assert.equal(headResp.headers.get('content-length'), expectedByteLen);
        assert.equal((await headResp.arrayBuffer()).byteLength, 0);
    }

    const baseMatch = /<base\s+href="([^"]+)"\s*\/?>/i.exec(html);
    assert.ok(baseMatch, 'Expected <base href="..."> tag in index.html');
    assert.equal(baseMatch[1], '/runtracker/');
    assert.ok(baseMatch.index < html.indexOf('./styles.css'), '<base> must precede relative stylesheet link');
    assert.equal((html.match(/<base\b/gi) || []).length, 1);

    // Browser resolves relative URLs against baseURI even when opened without a trailing slash
    const pageUrlWithoutSlash = 'https://example.ts.net/runtracker';
    const baseUri = new URL(baseMatch[1], pageUrlWithoutSlash);
    assert.equal(baseUri.href, 'https://example.ts.net/runtracker/');

    const apiResolved = new URL('./api/apks', baseUri);
    assert.equal(apiResolved.pathname, '/runtracker/api/apks');
    const apiResp = await fetch(`${baseUrl}${apiResolved.pathname}`);
    assert.equal(apiResp.status, 200);
    const apiPayload = await apiResp.json();
    assert.equal(apiPayload.apks.length, 1);

    const relativeTargets = [
        './styles.css',
        './app.js',
        './api/apks',
        apiPayload.apks[0].downloadPath,
    ];
    for (const rel of relativeTargets) {
        const prefixedPath = new URL(rel, baseUri).pathname;
        assert.ok(prefixedPath.startsWith('/runtracker/'), `Expected ${rel} to resolve under /runtracker/`);
        const unprefixedPath = prefixedPath.slice('/runtracker'.length);

        const prefixedResp = await fetch(`${baseUrl}${prefixedPath}`);
        assert.equal(prefixedResp.status, 200, `Expected 200 for ${prefixedPath}`);
        const unprefixedResp = await fetch(`${baseUrl}${unprefixedPath}`);
        assert.equal(unprefixedResp.status, 200, `Expected 200 for ${unprefixedPath}`);

        if (rel === './styles.css') {
            const css = await prefixedResp.text();
            assert.ok(css.includes('[hidden]'), 'styles.css must guard native [hidden] attribute');
            assert.ok(css.includes('display: none !important'));
        }
    }

    // app.js ES module import './lib/gpxSummary.mjs' resolves relative to /runtracker/app.js
    const gpxModPath = new URL('./lib/gpxSummary.mjs', new URL('./app.js', baseUri)).pathname;
    assert.equal(gpxModPath, '/runtracker/lib/gpxSummary.mjs');
    assert.equal((await fetch(`${baseUrl}${gpxModPath}`)).status, 200);
    assert.equal((await fetch(`${baseUrl}/lib/gpxSummary.mjs`)).status, 200);
});

test('Companion HTTP server with basePath "/" injects <base href="/"> with matching GET/HEAD Content-Length', async (t) => {
    const missingDir = path.join(os.tmpdir(), `root-basepath-${Date.now()}`);
    const { server, baseUrl } = await startTestServer(missingDir, '/');
    t.after(async () => {
        await new Promise((resolve) => server.close(resolve));
    });

    const getResp = await fetch(`${baseUrl}/`);
    assert.equal(getResp.status, 200);
    const html = await getResp.text();
    const expectedByteLen = String(Buffer.byteLength(html, 'utf8'));
    assert.ok(html.includes('<base href="/" />'));
    assert.equal(html.includes('<base href="/runtracker/" />'), false);
    assert.equal(getResp.headers.get('content-length'), expectedByteLen);
    assert.ok((getResp.headers.get('content-security-policy') || '').includes("base-uri 'self'"));

    const headResp = await fetch(`${baseUrl}/`, { method: 'HEAD' });
    assert.equal(headResp.status, 200);
    assert.equal(headResp.headers.get('content-length'), expectedByteLen);
    assert.equal((await headResp.arrayBuffer()).byteLength, 0);
});

test('Companion HTTP server handles missing APK directory gracefully', async (t) => {
    const missingDir = path.join(os.tmpdir(), `missing-apk-dir-${Date.now()}`);
    const { server, baseUrl } = await startTestServer(missingDir, '/runtracker');
    t.after(async () => {
        await new Promise((resolve) => server.close(resolve));
    });

    const apiResp = await fetch(`${baseUrl}/runtracker/api/apks`);
    assert.equal(apiResp.status, 200);
    const payload = await apiResp.json();
    assert.deepEqual(payload.apks, []);

    const dlResp = await fetch(`${baseUrl}/runtracker/apk/app-debug.apk`);
    assert.equal(dlResp.status, 404);
});

test('Companion HTTP server exposes sanitized buildSha on /healthz and /runtracker/healthz', async (t) => {
    const missingDir = path.join(os.tmpdir(), `missing-apk-buildsha-${Date.now()}`);

    const cases = [
        { input: '2a084ff', expected: '2a084ff' },
        { input: '  abc1234-dirty  ', expected: 'abc1234-dirty' },
        { input: 'v1.0.0+1', expected: 'v1.0.0+1' },
        { input: '', expected: 'dev' },
        { input: '   ', expected: 'dev' },
        { input: '.', expected: 'dev' },
        { input: '..', expected: 'dev' },
        { input: '---', expected: 'dev' },
        { input: '+++', expected: 'dev' },
        { input: '._+-', expected: 'dev' },
        { input: '<script>alert(1)</script>', expected: 'dev' },
        { input: 'a'.repeat(100), expected: 'dev' },
        { input: 12345, expected: 'dev' },
    ];

    for (const { input, expected } of cases) {
        const { server, baseUrl } = await startTestServer(missingDir, '/runtracker', input);
        try {
            for (const healthPath of ['/runtracker/healthz', '/healthz']) {
                const resp = await fetch(`${baseUrl}${healthPath}`);
                assert.equal(resp.status, 200);
                const body = await resp.json();
                assert.equal(body.status, 'ok');
                assert.equal(body.basePath, '/runtracker');
                assert.equal(body.buildSha, expected, `input=${JSON.stringify(input)} path=${healthPath}`);
            }
        } finally {
            await new Promise((resolve) => server.close(resolve));
        }
    }

    const prevEnv = process.env.BUILD_SHA;
    process.env.BUILD_SHA = 'deadbeef';
    let envServer;
    try {
        const started = await startTestServer(missingDir, '/runtracker');
        envServer = started.server;
        for (const healthPath of ['/runtracker/healthz', '/healthz']) {
            const resp = await fetch(`${started.baseUrl}${healthPath}`);
            assert.equal(resp.status, 200);
            const body = await resp.json();
            assert.equal(body.buildSha, 'deadbeef');
        }
    } finally {
        if (prevEnv === undefined) {
            delete process.env.BUILD_SHA;
        } else {
            process.env.BUILD_SHA = prevEnv;
        }
        if (envServer) {
            await new Promise((resolve) => envServer.close(resolve));
        }
    }
});
