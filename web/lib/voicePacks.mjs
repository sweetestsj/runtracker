import fsp from 'node:fs/promises';
import path from 'node:path';
import { isSafeVoicePackFilename, isSafeVoicePackSlug } from './router.mjs';

const SAFE_SAMPLE_FILENAME_RE = /^[a-zA-Z0-9._-]+\.(wav|mp3|ogg|m4a)$/;
const MAX_META_BYTES = 128 * 1024;

function isSafeSampleFilename(name) {
    if (typeof name !== 'string' || name.length < 5 || name.length > 128) return false;
    if (name.startsWith('.') || name.includes('..') || name.includes('/') || name.includes('\\') || name.includes('\0')) {
        return false;
    }
    return SAFE_SAMPLE_FILENAME_RE.test(name);
}

async function resolveContainedRegularFile(baseDir, candidatePath) {
    try {
        const lstat = await fsp.lstat(candidatePath);
        if (lstat.isSymbolicLink() || !lstat.isFile()) return null;
        const realBase = await fsp.realpath(baseDir);
        const realTarget = await fsp.realpath(candidatePath);
        if (!realTarget.startsWith(`${realBase}${path.sep}`)) {
            return null;
        }
        return { filePath: realTarget, stat: lstat };
    } catch {
        return null;
    }
}

async function readPackMetadata(voicePacksDir, packId) {
    const metaPath = path.join(voicePacksDir, `${packId}.meta.json`);
    const resolved = await resolveContainedRegularFile(voicePacksDir, metaPath);
    if (!resolved || resolved.stat.size > MAX_META_BYTES) return null;
    try {
        const raw = await fsp.readFile(resolved.filePath, 'utf8');
        const parsed = JSON.parse(raw);
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
        return { meta: parsed, filePath: resolved.filePath };
    } catch {
        return null;
    }
}

function normalizePackRecord(packId, filename, stat, meta) {
    const personId =
        meta && typeof meta.personId === 'string' && isSafeVoicePackSlug(meta.personId)
            ? meta.personId
            : 'unassigned';
    const personName =
        meta && typeof meta.personName === 'string' && meta.personName.trim()
            ? meta.personName.trim().slice(0, 120)
            : personId;
    const displayName =
        meta && typeof meta.displayName === 'string' && meta.displayName.trim()
            ? meta.displayName.trim().slice(0, 120)
            : packId;
    const clipCount =
        meta && typeof meta.clipCount === 'number' && Number.isInteger(meta.clipCount) && meta.clipCount >= 0
            ? meta.clipCount
            : 0;
    const createdAtIso =
        meta && typeof meta.createdAtIso === 'string' && meta.createdAtIso.trim()
            ? meta.createdAtIso.trim().slice(0, 64)
            : stat.mtime.toISOString();
    const sampleFilename =
        meta && isSafeSampleFilename(meta.sampleFilename) ? meta.sampleFilename : null;

    return {
        packId,
        filename,
        displayName,
        personId,
        personName,
        clipCount,
        sizeBytes: stat.size,
        createdAtIso,
        downloadPath: `./voice-packs/${filename}`,
        sampleFilename,
    };
}

export async function scanVoicePacks(voicePacksDir) {
    const results = [];
    let entries;
    try {
        entries = await fsp.readdir(voicePacksDir, { withFileTypes: true });
    } catch {
        return results;
    }

    for (const entry of entries) {
        if (entry.isSymbolicLink() || !entry.isFile()) continue;
        if (!isSafeVoicePackFilename(entry.name)) continue;
        const packId = entry.name.slice(0, -'.zip'.length);
        if (!isSafeVoicePackSlug(packId)) continue;

        const candidatePath = path.join(voicePacksDir, entry.name);
        const resolved = await resolveContainedRegularFile(voicePacksDir, candidatePath);
        if (!resolved) continue;

        const metaEntry = await readPackMetadata(voicePacksDir, packId);
        const record = normalizePackRecord(packId, entry.name, resolved.stat, metaEntry?.meta || null);
        results.push({ ...record, filePath: resolved.filePath });
    }

    results.sort((a, b) => {
        const personCmp = a.personName.toLowerCase().localeCompare(b.personName.toLowerCase());
        if (personCmp !== 0) return personCmp;
        const nameCmp = a.displayName.toLowerCase().localeCompare(b.displayName.toLowerCase());
        if (nameCmp !== 0) return nameCmp;
        return a.packId.localeCompare(b.packId);
    });
    return results;
}

export function toPublicVoicePack(pack) {
    const { filePath: _filePath, sampleFilename: _sample, ...publicFields } = pack;
    return publicFields;
}

export function groupPersonnel(packs) {
    const byPerson = new Map();
    for (const pack of packs) {
        const publicPack = toPublicVoicePack(pack);
        let group = byPerson.get(publicPack.personId);
        if (!group) {
            group = {
                personId: publicPack.personId,
                personName: publicPack.personName,
                packCount: 0,
                packs: [],
            };
            byPerson.set(publicPack.personId, group);
        }
        group.packs.push(publicPack);
        group.packCount = group.packs.length;
    }
    return Array.from(byPerson.values()).sort((a, b) => {
        const nameCmp = a.personName.toLowerCase().localeCompare(b.personName.toLowerCase());
        if (nameCmp !== 0) return nameCmp;
        return a.personId.localeCompare(b.personId);
    });
}

async function unlinkIfContainedRegularFile(voicePacksDir, filename) {
    const candidate = path.join(voicePacksDir, filename);
    const resolved = await resolveContainedRegularFile(voicePacksDir, candidate);
    if (!resolved) return false;
    await fsp.unlink(resolved.filePath);
    return true;
}

export async function deleteVoicePackById(voicePacksDir, packId) {
    if (!isSafeVoicePackSlug(packId)) {
        return { deleted: false, removedFiles: [] };
    }

    const removedFiles = [];
    const metaEntry = await readPackMetadata(voicePacksDir, packId);
    const sampleFilename =
        metaEntry && isSafeSampleFilename(metaEntry.meta.sampleFilename)
            ? metaEntry.meta.sampleFilename
            : null;

    if (await unlinkIfContainedRegularFile(voicePacksDir, `${packId}.zip`)) {
        removedFiles.push(`${packId}.zip`);
    }
    if (await unlinkIfContainedRegularFile(voicePacksDir, `${packId}.meta.json`)) {
        removedFiles.push(`${packId}.meta.json`);
    }
    if (sampleFilename && (await unlinkIfContainedRegularFile(voicePacksDir, sampleFilename))) {
        removedFiles.push(sampleFilename);
    }

    return { deleted: removedFiles.length > 0, removedFiles };
}

export async function deletePersonnelById(voicePacksDir, personId) {
    if (!isSafeVoicePackSlug(personId)) {
        return { deleted: false, removedPackIds: [], removedFiles: [] };
    }

    const targetPackIds = new Set();
    const packs = await scanVoicePacks(voicePacksDir);
    for (const pack of packs) {
        if (pack.personId === personId) {
            targetPackIds.add(pack.packId);
        }
    }

    // Also remove any orphaned <packId>.meta.json belonging to this personId
    try {
        const entries = await fsp.readdir(voicePacksDir, { withFileTypes: true });
        for (const entry of entries) {
            if (entry.isSymbolicLink() || !entry.isFile()) continue;
            if (!entry.name.endsWith('.meta.json')) continue;
            const packId = entry.name.slice(0, -'.meta.json'.length);
            if (!isSafeVoicePackSlug(packId)) continue;
            const metaEntry = await readPackMetadata(voicePacksDir, packId);
            if (metaEntry && metaEntry.meta.personId === personId) {
                targetPackIds.add(packId);
            }
        }
    } catch {
        // Directory may not exist yet
    }

    const removedPackIds = [];
    const removedFiles = [];
    for (const packId of targetPackIds) {
        const result = await deleteVoicePackById(voicePacksDir, packId);
        if (result.deleted) {
            removedPackIds.push(packId);
            removedFiles.push(...result.removedFiles);
        }
    }

    return {
        deleted: removedPackIds.length > 0,
        removedPackIds,
        removedFiles,
    };
}
