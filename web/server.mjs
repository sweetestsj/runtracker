import http from 'node:http';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { verifyAdminToken } from './lib/adminAuth.mjs';
import { injectBaseHref, isSafeApkId, normalizeBasePath, resolveRoute } from './lib/router.mjs';
import {
    deletePersonnelById,
    deleteVoicePackById,
    groupPersonnel,
    scanVoicePacks,
    toPublicVoicePack,
} from './lib/voicePacks.mjs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

export const DEFAULT_PORT = 4475;

const SECURITY_HEADERS = Object.freeze({
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    'Content-Security-Policy':
        "default-src 'self'; base-uri 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'",
});

function applySecurityHeaders(res) {
    for (const [key, value] of Object.entries(SECURITY_HEADERS)) {
        res.setHeader(key, value);
    }
}

function sendJson(res, statusCode, payload, method = 'GET') {
    const body = JSON.stringify(payload);
    applySecurityHeaders(res);
    res.writeHead(statusCode, {
        'Content-Type': 'application/json; charset=utf-8',
        'Content-Length': Buffer.byteLength(body),
        'Cache-Control': 'no-store',
    });
    if (method === 'HEAD') {
        res.end();
    } else {
        res.end(body);
    }
}

async function resolveContainedFile(baseDir, candidatePath) {
    try {
        const realBase = await fsp.realpath(baseDir);
        const realTarget = await fsp.realpath(candidatePath);
        if (realTarget !== realBase && !realTarget.startsWith(`${realBase}${path.sep}`)) {
            return null;
        }
        const stat = await fsp.stat(realTarget);
        if (!stat.isFile()) return null;
        return { filePath: realTarget, stat };
    } catch {
        return null;
    }
}

export async function scanApks(apkDir) {
    const results = [];
    const seenIds = new Set();

    const tryAdd = async (candidatePath, id, variant) => {
        if (!isSafeApkId(id) || seenIds.has(id)) return;
        const resolved = await resolveContainedFile(apkDir, candidatePath);
        if (!resolved) return;
        seenIds.add(id);
        results.push({
            id,
            variant,
            filename: id,
            sizeBytes: resolved.stat.size,
            modifiedAtIso: resolved.stat.mtime.toISOString(),
            downloadPath: `./apk/${id}`,
            filePath: resolved.filePath,
        });
    };

    await tryAdd(path.join(apkDir, 'debug', 'app-debug.apk'), 'app-debug.apk', 'debug');
    await tryAdd(path.join(apkDir, 'release', 'app-release-unsigned.apk'), 'app-release-unsigned.apk', 'release');

    try {
        const entries = await fsp.readdir(apkDir, { withFileTypes: true });
        for (const entry of entries) {
            if (!entry.isFile()) continue;
            if (!isSafeApkId(entry.name) || entry.name === 'debug' || entry.name === 'release') continue;
            const lower = entry.name.toLowerCase();
            const variant = lower.includes('release')
                ? 'release'
                : lower.includes('debug')
                  ? 'debug'
                  : 'apk';
            await tryAdd(path.join(apkDir, entry.name), entry.name, variant);
        }
    } catch {
        // apkDir may not exist yet before first build; return empty list cleanly.
    }

    return results;
}

function findApkById(apks, id) {
    if (id === 'debug') {
        return apks.find((a) => a.variant === 'debug' || a.id === 'app-debug.apk') || null;
    }
    if (id === 'release') {
        return apks.find((a) => a.variant === 'release' || a.id === 'app-release-unsigned.apk') || null;
    }
    return apks.find((a) => a.id === id) || null;
}

function sanitizeBuildSha(value) {
    if (typeof value !== 'string') return 'dev';
    const trimmed = value.trim();
    if (!trimmed) return 'dev';
    if (!/^[A-Za-z0-9._+-]{1,64}$/.test(trimmed)) return 'dev';
    if (!/[A-Za-z0-9]/.test(trimmed)) return 'dev';
    return trimmed;
}

export function createServer({
    apkDir = process.env.APK_DIR || '/apks',
    voicePacksDir = process.env.VOICE_PACKS_DIR || '/voice_packs',
    adminToken = process.env.RUNTRACKER_ADMIN_TOKEN || '',
    publicDir = path.join(__dirname, 'public'),
    libDir = __dirname,
    basePath = process.env.BASE_PATH || '/runtracker',
    buildSha = process.env.BUILD_SHA || 'dev',
} = {}) {
    const normalizedBase = normalizeBasePath(basePath);
    const normalizedBuildSha = sanitizeBuildSha(buildSha);

    return http.createServer(async (req, res) => {
        const method = (req.method || 'GET').toUpperCase();
        const route = resolveRoute(req.url || '/', normalizedBase);

        const isDeleteRoute = route.kind === 'api_admin_voice_pack' || route.kind === 'api_admin_person';
        if (isDeleteRoute) {
            if (method !== 'DELETE') {
                applySecurityHeaders(res);
                res.writeHead(405, {
                    Allow: 'DELETE',
                    'Content-Type': 'application/json; charset=utf-8',
                    'Cache-Control': 'no-store',
                });
                res.end(JSON.stringify({ error: 'Method not allowed' }));
                return;
            }
        } else if (method !== 'GET' && method !== 'HEAD') {
            applySecurityHeaders(res);
            res.writeHead(405, {
                Allow: 'GET, HEAD',
                'Content-Type': 'application/json; charset=utf-8',
                'Cache-Control': 'no-store',
            });
            res.end(JSON.stringify({ error: 'Method not allowed' }));
            return;
        }

        if (route.kind === 'redirect') {
            applySecurityHeaders(res);
            res.writeHead(route.status, {
                Location: route.location,
                'Content-Length': '0',
            });
            res.end();
            return;
        }

        if (route.kind === 'healthz') {
            sendJson(
                res,
                200,
                {
                    status: 'ok',
                    basePath: normalizedBase || '/',
                    buildSha: normalizedBuildSha,
                },
                method,
            );
            return;
        }

        if (route.kind === 'api_apks') {
            const apks = await scanApks(apkDir);
            const publicApks = apks.map(({ filePath: _ignored, ...rest }) => rest);
            sendJson(
                res,
                200,
                {
                    basePath: normalizedBase || '/',
                    apks: publicApks,
                },
                method,
            );
            return;
        }

        if (route.kind === 'apk') {
            const apks = await scanApks(apkDir);
            const match = findApkById(apks, route.id);
            if (!match) {
                sendJson(res, 404, { error: 'APK not found' }, method);
                return;
            }
            const safeFilename = match.filename.replace(/["\\\r\n]/g, '_');
            applySecurityHeaders(res);
            res.writeHead(200, {
                'Content-Type': 'application/vnd.android.package-archive',
                'Content-Disposition': `attachment; filename="${safeFilename}"`,
                'Content-Length': String(match.sizeBytes),
                'Cache-Control': 'no-store',
            });
            if (method === 'HEAD') {
                res.end();
                return;
            }
            const stream = fs.createReadStream(match.filePath);
            stream.on('error', () => {
                if (!res.headersSent) {
                    sendJson(res, 500, { error: 'Failed to read APK' }, method);
                } else {
                    res.destroy();
                }
            });
            stream.pipe(res);
            return;
        }

        if (route.kind === 'api_voice_packs') {
            const packs = await scanVoicePacks(voicePacksDir);
            sendJson(
                res,
                200,
                {
                    basePath: normalizedBase || '/',
                    voicePacks: packs.map(toPublicVoicePack),
                },
                method,
            );
            return;
        }

        if (route.kind === 'voice_pack') {
            const packs = await scanVoicePacks(voicePacksDir);
            const match = packs.find((p) => p.filename === route.filename) || null;
            if (!match) {
                sendJson(res, 404, { error: 'Voice pack not found' }, method);
                return;
            }
            const safeFilename = match.filename.replace(/["\\\r\n]/g, '_');
            applySecurityHeaders(res);
            res.writeHead(200, {
                'Content-Type': 'application/zip',
                'Content-Disposition': `attachment; filename="${safeFilename}"`,
                'Content-Length': String(match.sizeBytes),
                'Cache-Control': 'no-store',
            });
            if (method === 'HEAD') {
                res.end();
                return;
            }
            const stream = fs.createReadStream(match.filePath);
            stream.on('error', () => {
                if (!res.headersSent) {
                    sendJson(res, 500, { error: 'Failed to read voice pack' }, method);
                } else {
                    res.destroy();
                }
            });
            stream.pipe(res);
            return;
        }

        if (route.kind === 'api_admin_personnel') {
            const auth = verifyAdminToken(req.headers, adminToken);
            if (!auth.ok) {
                sendJson(res, auth.status, { error: auth.error }, method);
                return;
            }
            const packs = await scanVoicePacks(voicePacksDir);
            sendJson(
                res,
                200,
                {
                    basePath: normalizedBase || '/',
                    personnel: groupPersonnel(packs),
                },
                method,
            );
            return;
        }

        if (route.kind === 'api_admin_voice_pack') {
            const auth = verifyAdminToken(req.headers, adminToken);
            if (!auth.ok) {
                sendJson(res, auth.status, { error: auth.error }, method);
                return;
            }
            const result = await deleteVoicePackById(voicePacksDir, route.packId);
            if (!result.deleted) {
                sendJson(res, 404, { error: 'Voice pack not found' }, method);
                return;
            }
            sendJson(res, 200, { ok: true, packId: route.packId, removedFiles: result.removedFiles }, method);
            return;
        }

        if (route.kind === 'api_admin_person') {
            const auth = verifyAdminToken(req.headers, adminToken);
            if (!auth.ok) {
                sendJson(res, auth.status, { error: auth.error }, method);
                return;
            }
            const result = await deletePersonnelById(voicePacksDir, route.personId);
            if (!result.deleted) {
                sendJson(res, 404, { error: 'Person not found' }, method);
                return;
            }
            sendJson(
                res,
                200,
                {
                    ok: true,
                    personId: route.personId,
                    removedPackIds: result.removedPackIds,
                    removedFiles: result.removedFiles,
                },
                method,
            );
            return;
        }

        if (route.kind === 'asset') {
            const isLib = route.file.startsWith('lib/');
            const base = isLib ? path.join(libDir, 'lib') : publicDir;
            const relFile = isLib ? route.file.slice('lib/'.length) : route.file;
            const resolved = await resolveContainedFile(base, path.join(base, relFile));
            if (!resolved) {
                sendJson(res, 404, { error: 'Asset not found' }, method);
                return;
            }
            if (route.file === 'index.html' || route.file === 'admin.html') {
                let rawHtml;
                try {
                    rawHtml = await fsp.readFile(resolved.filePath, 'utf8');
                } catch {
                    sendJson(res, 500, { error: 'Failed to read asset' }, method);
                    return;
                }
                const body = Buffer.from(injectBaseHref(rawHtml, normalizedBase || '/'), 'utf8');
                applySecurityHeaders(res);
                res.writeHead(200, {
                    'Content-Type': route.contentType,
                    'Content-Length': String(body.length),
                    'Cache-Control': 'no-cache',
                });
                if (method === 'HEAD') {
                    res.end();
                    return;
                }
                res.end(body);
                return;
            }
            applySecurityHeaders(res);
            res.writeHead(200, {
                'Content-Type': route.contentType,
                'Content-Length': String(resolved.stat.size),
                'Cache-Control': 'public, max-age=300',
            });
            if (method === 'HEAD') {
                res.end();
                return;
            }
            const stream = fs.createReadStream(resolved.filePath);
            stream.on('error', () => {
                if (!res.headersSent) {
                    sendJson(res, 500, { error: 'Failed to read asset' }, method);
                } else {
                    res.destroy();
                }
            });
            stream.pipe(res);
            return;
        }

        sendJson(res, 404, { error: 'Not found' }, method);
    });
}

const isMainEntry =
    typeof process.argv[1] === 'string' &&
    path.resolve(process.argv[1]) === path.resolve(__filename);

if (isMainEntry) {
    const port = Number.parseInt(process.env.PORT || String(DEFAULT_PORT), 10);
    const safePort = Number.isInteger(port) && port >= 0 && port <= 65535 ? port : DEFAULT_PORT;
    const host = process.env.HOST || '0.0.0.0';
    const basePath = normalizeBasePath(process.env.BASE_PATH || '/runtracker');
    const server = createServer();

    server.listen(safePort, host, () => {
        console.log(`RunTracker Companion listening on http://${host}:${safePort}${basePath}/`);
    });

    const shutdown = () => {
        server.close(() => process.exit(0));
    };
    process.on('SIGTERM', shutdown);
    process.on('SIGINT', shutdown);
}
