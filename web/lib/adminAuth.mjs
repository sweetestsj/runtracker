import crypto from 'node:crypto';

export const MIN_ADMIN_TOKEN_LENGTH = 8;

export function extractAdminToken(headers) {
    if (!headers || typeof headers !== 'object') return '';
    const direct = headers['x-admin-token'];
    if (typeof direct === 'string' && direct.trim().length > 0) {
        return direct.trim();
    }
    const auth = headers['authorization'];
    if (typeof auth === 'string') {
        const match = /^Bearer\s+(.+)$/i.exec(auth.trim());
        if (match && match[1].trim().length > 0) {
            return match[1].trim();
        }
    }
    return '';
}

/**
 * Constant-time admin token verifier using SHA-256 digests so Buffer lengths
 * are always fixed at 32 bytes. Fails closed with 403 when RUNTRACKER_ADMIN_TOKEN
 * is unset or shorter than MIN_ADMIN_TOKEN_LENGTH.
 */
export function verifyAdminToken(headers, configuredToken) {
    if (typeof configuredToken !== 'string' || configuredToken.trim().length < MIN_ADMIN_TOKEN_LENGTH) {
        return {
            ok: false,
            status: 403,
            error: 'Admin token not configured — set RUNTRACKER_ADMIN_TOKEN to enable web admin deletions',
        };
    }

    const presented = extractAdminToken(headers);
    if (!presented) {
        return {
            ok: false,
            status: 401,
            error: 'Missing admin token',
        };
    }

    const expectedDigest = crypto.createHash('sha256').update(configuredToken.trim(), 'utf8').digest();
    const presentedDigest = crypto.createHash('sha256').update(presented, 'utf8').digest();
    if (!crypto.timingSafeEqual(expectedDigest, presentedDigest)) {
        return {
            ok: false,
            status: 401,
            error: 'Invalid admin token',
        };
    }

    return { ok: true };
}
