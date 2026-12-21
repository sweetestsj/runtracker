import test from 'node:test';
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import fsp from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { promisify } from 'node:util';
import url from 'node:url';
import { verifyAdminToken } from '../lib/adminAuth.mjs';
import { isSafeVoicePackFilename, isSafeVoicePackSlug, resolveRoute } from '../lib/router.mjs';
import { createServer } from '../server.mjs';

const execFileAsync = promisify(execFile);
const REPO_ROOT = path.resolve(path.dirname(url.fileURLToPath(import.meta.url)), '../..');
const GENERATOR_SCRIPT = path.join(REPO_ROOT, 'scripts/generate-voice-pack.py');
const ADMIN_TOKEN = 'super-secret-admin-token-123';

async function listenEphemeral(server) {
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const addr = server.address();
    return `http://127.0.0.1:${addr.port}`;
}

test('router resolves /admin, public voice packs, and admin API routes safely', () => {
    assert.deepEqual(resolveRoute('/runtracker/admin', '/runtracker'), {
        kind: 'asset',
        file: 'admin.html',
        contentType: 'text/html; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/admin', '/runtracker'), {
        kind: 'asset',
        file: 'admin.html',
        contentType: 'text/html; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/runtracker/admin.js', '/runtracker'), {
        kind: 'asset',
        file: 'admin.js',
        contentType: 'application/javascript; charset=utf-8',
    });
    assert.deepEqual(resolveRoute('/runtracker/api/voice-packs', '/runtracker'), {
        kind: 'api_voice_packs',
    });
    assert.deepEqual(resolveRoute('/voice-packs/alex-coach.zip', '/runtracker'), {
        kind: 'voice_pack',
        filename: 'alex-coach.zip',
    });
    assert.deepEqual(resolveRoute('/runtracker/api/admin/personnel', '/runtracker'), {
        kind: 'api_admin_personnel',
    });
    assert.deepEqual(resolveRoute('/api/admin/voice-packs/alex-coach', '/runtracker'), {
        kind: 'api_admin_voice_pack',
        packId: 'alex-coach',
    });
    assert.deepEqual(resolveRoute('/runtracker/api/admin/personnel/alex-kim', '/runtracker'), {
        kind: 'api_admin_person',
        personId: 'alex-kim',
    });

    // Hostile traversal & invalid slug/filename rejection
    for (const bad of [
        '/voice-packs/../secret.zip',
        '/voice-packs/.hidden.zip',
        '/voice-packs/notzip.txt',
        '/api/admin/voice-packs/BadUpper',
        '/api/admin/voice-packs/../evil',
        '/api/admin/personnel/foo%2fbar',
        '/api/admin/personnel/a..b',
    ]) {
        assert.deepEqual(resolveRoute(bad, '/runtracker'), { kind: 'not_found' }, `Expected not_found for ${bad}`);
    }

    assert.equal(isSafeVoicePackSlug('alex-kim_01'), true);
    assert.equal(isSafeVoicePackSlug('../evil'), false);
    assert.equal(isSafeVoicePackFilename('alex-coach.zip'), true);
    assert.equal(isSafeVoicePackFilename('alex..coach.zip'), false);
});

test('adminAuth fails closed with 403 when unset/short and 401 when missing/wrong', () => {
    assert.equal(verifyAdminToken({ 'x-admin-token': 'short12' }, '').status, 403);
    assert.equal(verifyAdminToken({ 'x-admin-token': 'short12' }, 'short').status, 403);
    assert.equal(verifyAdminToken({}, ADMIN_TOKEN).status, 401);
    assert.equal(verifyAdminToken({ 'x-admin-token': 'wrong-token' }, ADMIN_TOKEN).status, 401);
    assert.equal(verifyAdminToken({ 'x-admin-token': ADMIN_TOKEN }, ADMIN_TOKEN).ok, true);
    assert.equal(verifyAdminToken({ authorization: `Bearer ${ADMIN_TOKEN}` }, ADMIN_TOKEN).ok, true);
});

test('end-to-end generator -> public download -> fail-closed admin delete voice & remove person', async () => {
    const tmpRoot = await fsp.mkdtemp(path.join(os.tmpdir(), 'rt-voice-e2e-'));
    const voicePacksDir = path.join(tmpRoot, 'voice_packs');
    const apkDir = path.join(tmpRoot, 'apks');
    const sampleFile = path.join(tmpRoot, 'source-sample.wav');
    await fsp.mkdir(voicePacksDir, { recursive: true });
    await fsp.mkdir(apkDir, { recursive: true });
    await fsp.writeFile(sampleFile, Buffer.from('RIFFfakewave'));

    try {
        // Generate 2 packs for Alex Kim (one with --store-sample) and 1 for Sam Lee
        await execFileAsync('python3', [
            GENERATOR_SCRIPT,
            '--person', 'Alex Kim',
            '--name', 'Coach Alex',
            '--pack-id', 'alex-coach',
            '--sample', sampleFile,
            '--store-sample',
            '--engine', 'dry-run',
            '--out-dir', voicePacksDir,
        ]);
        await execFileAsync('python3', [
            GENERATOR_SCRIPT,
            '--person', 'Alex Kim',
            '--name', 'Calm Alex',
            '--pack-id', 'alex-calm',
            '--engine', 'dry-run',
            '--out-dir', voicePacksDir,
        ]);
        await execFileAsync('python3', [
            GENERATOR_SCRIPT,
            '--person', 'Sam Lee',
            '--name', 'Sprint Sam',
            '--pack-id', 'sam-sprint',
            '--engine', 'dry-run',
            '--out-dir', voicePacksDir,
        ]);

        // Add symlink attempting escape outside voicePacksDir — must be ignored and never served/deleted
        const outsideSecret = path.join(tmpRoot, 'outside.zip');
        await fsp.writeFile(outsideSecret, Buffer.from('SECRET'));
        await fsp.symlink(outsideSecret, path.join(voicePacksDir, 'escape-link.zip'));

        // 1. Server with NO adminToken -> admin routes MUST return 403
        const lockedServer = createServer({ apkDir, voicePacksDir, adminToken: '' });
        const lockedBase = await listenEphemeral(lockedServer);
        try {
            const lockedAdmin = await fetch(`${lockedBase}/runtracker/api/admin/personnel`, {
                headers: { 'X-Admin-Token': ADMIN_TOKEN },
            });
            assert.equal(lockedAdmin.status, 403);
            const lockedDel = await fetch(`${lockedBase}/runtracker/api/admin/voice-packs/alex-coach`, {
                method: 'DELETE',
                headers: { 'X-Admin-Token': ADMIN_TOKEN },
            });
            assert.equal(lockedDel.status, 403);
        } finally {
            await new Promise((r) => lockedServer.close(r));
        }

        // 2. Server with configured ADMIN_TOKEN
        const server = createServer({ apkDir, voicePacksDir, adminToken: ADMIN_TOKEN });
        const base = await listenEphemeral(server);
        try {
            // /runtracker/admin injects <base href="/runtracker/" />
            const adminHtmlRes = await fetch(`${base}/runtracker/admin`);
            assert.equal(adminHtmlRes.status, 200);
            const adminHtml = await adminHtmlRes.text();
            assert.ok(adminHtml.includes('<base href="/runtracker/" />'));

            // Public list returns 3 packs (ignoring escape-link.zip) and never leaks filePath/sampleFilename
            const listRes = await fetch(`${base}/runtracker/api/voice-packs`);
            assert.equal(listRes.status, 200);
            const listJson = await listRes.json();
            assert.equal(listJson.voicePacks.length, 3);
            assert.equal(listJson.voicePacks.some((p) => p.packId === 'escape-link'), false);
            const alexCoach = listJson.voicePacks.find((p) => p.packId === 'alex-coach');
            assert.ok(alexCoach);
            assert.equal(alexCoach.clipCount, 80);
            assert.equal(alexCoach.filePath, undefined);
            assert.equal(alexCoach.sampleFilename, undefined);

            // Public ZIP download streams application/zip; symlink returns 404
            const zipRes = await fetch(`${base}/runtracker/voice-packs/alex-coach.zip`);
            assert.equal(zipRes.status, 200);
            assert.equal(zipRes.headers.get('content-type'), 'application/zip');
            const zipBytes = Buffer.from(await zipRes.arrayBuffer());
            assert.ok(zipBytes.length > 100);
            assert.equal(zipBytes[0], 0x50); // 'P'
            assert.equal(zipBytes[1], 0x4b); // 'K'

            const symRes = await fetch(`${base}/runtracker/voice-packs/escape-link.zip`);
            assert.equal(symRes.status, 404);

            // Wrong token returns 401; wrong method on DELETE endpoint returns 405
            assert.equal((await fetch(`${base}/runtracker/api/admin/personnel`)).status, 401);
            assert.equal(
                (await fetch(`${base}/runtracker/api/admin/personnel`, { headers: { 'X-Admin-Token': 'nope' } })).status,
                401,
            );
            assert.equal((await fetch(`${base}/runtracker/api/admin/voice-packs/alex-coach`)).status, 405);

            // Valid admin token lists personnel grouped by personId
            const personnelRes = await fetch(`${base}/runtracker/api/admin/personnel`, {
                headers: { 'X-Admin-Token': ADMIN_TOKEN },
            });
            assert.equal(personnelRes.status, 200);
            const personnelJson = await personnelRes.json();
            assert.equal(personnelJson.personnel.length, 2);
            const alexGroup = personnelJson.personnel.find((p) => p.personId === 'alex-kim');
            assert.equal(alexGroup.packCount, 2);

            // Delete single voice pack (alex-coach) -> deletes zip, meta.json, AND tracked sample
            const delVoiceRes = await fetch(`${base}/runtracker/api/admin/voice-packs/alex-coach`, {
                method: 'DELETE',
                headers: { Authorization: `Bearer ${ADMIN_TOKEN}` },
            });
            assert.equal(delVoiceRes.status, 200);
            const delVoiceJson = await delVoiceRes.json();
            assert.equal(delVoiceJson.ok, true);
            assert.ok(delVoiceJson.removedFiles.includes('alex-coach.zip'));
            assert.ok(delVoiceJson.removedFiles.includes('alex-coach.meta.json'));
            assert.ok(delVoiceJson.removedFiles.includes('alex-coach.sample.wav'));

            // Delete remaining Alex Kim packs via Remove Person endpoint
            const delPersonRes = await fetch(`${base}/runtracker/api/admin/personnel/alex-kim`, {
                method: 'DELETE',
                headers: { 'X-Admin-Token': ADMIN_TOKEN },
            });
            assert.equal(delPersonRes.status, 200);
            const delPersonJson = await delPersonRes.json();
            assert.deepEqual(delPersonJson.removedPackIds, ['alex-calm']);

            // Confirm only Sam Lee remains and outside secret is untouched
            const afterList = await (await fetch(`${base}/api/voice-packs`)).json();
            assert.deepEqual(afterList.voicePacks.map((p) => p.packId), ['sam-sprint']);
            assert.equal(await fsp.readFile(outsideSecret, 'utf8'), 'SECRET');
        } finally {
            await new Promise((r) => server.close(r));
        }
    } finally {
        await fsp.rm(tmpRoot, { recursive: true, force: true });
    }
});

test('admin.js and adminAuth.mjs follow pure/no-innerHTML/sessionStorage-only rules', async () => {
    const authSrc = await fsp.readFile(path.join(REPO_ROOT, 'web/lib/adminAuth.mjs'), 'utf8');
    for (const forbidden of ['node:fs', 'node:http', 'document.', 'window.', 'innerHTML', 'eval(']) {
        assert.equal(authSrc.includes(forbidden), false, `adminAuth.mjs must not reference ${forbidden}`);
    }
    const adminJs = await fsp.readFile(path.join(REPO_ROOT, 'web/public/admin.js'), 'utf8');
    assert.equal(adminJs.includes('innerHTML'), false);
    assert.equal(adminJs.includes('localStorage'), false);
    assert.equal(adminJs.includes('eval('), false);
    assert.ok(adminJs.includes('sessionStorage'));
});
