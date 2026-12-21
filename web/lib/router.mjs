const SAFE_APK_FILENAME_RE = /^[a-zA-Z0-9._-]+\.apk$/;
const SAFE_BASE_SEGMENT_RE = /^[a-zA-Z0-9/_-]+$/;

export function normalizeBasePath(rawBasePath) {
    if (typeof rawBasePath !== 'string') return '/runtracker';
    const trimmed = rawBasePath.trim();
    if (trimmed === '' || trimmed === '/') {
        return trimmed === '/' ? '' : '/runtracker';
    }
    if (
        trimmed.includes('..') ||
        trimmed.includes('\\') ||
        trimmed.includes('\0') ||
        trimmed.includes('?') ||
        trimmed.includes('#')
    ) {
        return '/runtracker';
    }
    const withLeading = trimmed.startsWith('/') ? trimmed : `/${trimmed}`;
    const collapsed = withLeading.replace(/\/+/g, '/');
    const stripped = collapsed.length > 1 ? collapsed.replace(/\/+$/, '') : collapsed;
    if (stripped === '/') return '';
    if (!SAFE_BASE_SEGMENT_RE.test(stripped)) return '/runtracker';
    return stripped;
}

const HEAD_OPEN_RE = /<head(?:\s[^>]*)?>/i;
const HEAD_CLOSE_RE = /<\/head\s*>/i;
const BASE_TAG_RE = /<base\b[^>]*>/i;
const BASE_PLACEHOLDER_RE = /<!--\s*BASE_HREF\s*-->/i;

function escapeHtmlAttr(value) {
    return String(value).replace(/[&"'<>]/g, (ch) => {
        switch (ch) {
            case '&':
                return '&amp;';
            case '"':
                return '&quot;';
            case "'":
                return '&#39;';
            case '<':
                return '&lt;';
            case '>':
                return '&gt;';
            default:
                return ch;
        }
    });
}

export function buildBaseHref(basePath = '/runtracker') {
    const norm = normalizeBasePath(basePath);
    return norm === '' ? '/' : `${norm}/`;
}

export function injectBaseHref(html, basePath = '/runtracker') {
    if (typeof html !== 'string') return '';
    const baseTag = `<base href="${escapeHtmlAttr(buildBaseHref(basePath))}" />`;

    const headOpenMatch = HEAD_OPEN_RE.exec(html);
    if (!headOpenMatch) {
        return html;
    }

    const headStart = headOpenMatch.index + headOpenMatch[0].length;
    const rest = html.slice(headStart);
    const headCloseMatch = HEAD_CLOSE_RE.exec(rest);
    const headEnd = headCloseMatch ? headStart + headCloseMatch.index : html.length;
    const headContent = html.slice(headStart, headEnd);

    if (BASE_TAG_RE.test(headContent)) {
        const updatedHead = headContent.replace(BASE_TAG_RE, () => baseTag);
        return `${html.slice(0, headStart)}${updatedHead}${html.slice(headEnd)}`;
    }

    if (BASE_PLACEHOLDER_RE.test(headContent)) {
        const updatedHead = headContent.replace(BASE_PLACEHOLDER_RE, () => baseTag);
        return `${html.slice(0, headStart)}${updatedHead}${html.slice(headEnd)}`;
    }

    return `${html.slice(0, headStart)}\n    ${baseTag}${html.slice(headStart)}`;
}

const STATIC_ASSETS = new Map([
    ['/', { file: 'index.html', contentType: 'text/html; charset=utf-8' }],
    ['/index.html', { file: 'index.html', contentType: 'text/html; charset=utf-8' }],
    ['/app.js', { file: 'app.js', contentType: 'application/javascript; charset=utf-8' }],
    ['/admin', { file: 'admin.html', contentType: 'text/html; charset=utf-8' }],
    ['/admin/', { file: 'admin.html', contentType: 'text/html; charset=utf-8' }],
    ['/admin.html', { file: 'admin.html', contentType: 'text/html; charset=utf-8' }],
    ['/admin.js', { file: 'admin.js', contentType: 'application/javascript; charset=utf-8' }],
    ['/styles.css', { file: 'styles.css', contentType: 'text/css; charset=utf-8' }],
    ['/lib/gpxSummary.mjs', { file: 'lib/gpxSummary.mjs', contentType: 'application/javascript; charset=utf-8' }],
]);

const SAFE_VOICE_PACK_SLUG_RE = /^[a-z0-9][a-z0-9_-]{0,63}$/;
const SAFE_VOICE_PACK_FILENAME_RE = /^[a-zA-Z0-9._-]+\.zip$/;

function hasUnsafePathChars(raw) {
    if (raw.includes('\0') || raw.includes('\\') || raw.includes('..')) {
        return true;
    }
    if (/%2e/i.test(raw) || /%2f/i.test(raw) || /%5c/i.test(raw) || /%00/i.test(raw)) {
        return true;
    }
    return false;
}

export function isSafeApkId(id) {
    if (typeof id !== 'string' || id.length === 0 || id.length > 128) return false;
    if (id.includes('..') || id.includes('/') || id.includes('\\') || id.includes('\0')) return false;
    if (id === 'debug' || id === 'release') return true;
    if (id.startsWith('.')) return false;
    return SAFE_APK_FILENAME_RE.test(id);
}

export function isSafeVoicePackSlug(id) {
    return typeof id === 'string' && SAFE_VOICE_PACK_SLUG_RE.test(id);
}

export function isSafeVoicePackFilename(name) {
    if (typeof name !== 'string' || name.length < 5 || name.length > 128) return false;
    if (name.startsWith('.') || name.includes('..') || name.includes('/') || name.includes('\\') || name.includes('\0')) {
        return false;
    }
    return SAFE_VOICE_PACK_FILENAME_RE.test(name);
}

export function resolveRoute(rawUrl, basePath = '/runtracker') {
    if (typeof rawUrl !== 'string' || rawUrl.length === 0 || rawUrl.length > 2048) {
        return { kind: 'not_found' };
    }

    const qIdx = rawUrl.indexOf('?');
    const hIdx = rawUrl.indexOf('#');
    const cutIdx =
        qIdx >= 0 && hIdx >= 0 ? Math.min(qIdx, hIdx) : qIdx >= 0 ? qIdx : hIdx >= 0 ? hIdx : rawUrl.length;
    const rawPathname = rawUrl.slice(0, cutIdx);
    if (!rawPathname.startsWith('/')) {
        return { kind: 'not_found' };
    }

    if (hasUnsafePathChars(rawPathname)) {
        return { kind: 'not_found' };
    }

    let decodedPathname;
    try {
        decodedPathname = decodeURIComponent(rawPathname);
    } catch {
        return { kind: 'not_found' };
    }

    if (hasUnsafePathChars(decodedPathname)) {
        return { kind: 'not_found' };
    }

    const normBase = normalizeBasePath(basePath);

    if (normBase !== '' && decodedPathname === normBase) {
        return {
            kind: 'redirect',
            status: 308,
            location: `${normBase}/`,
        };
    }

    let subPath;
    if (normBase !== '' && decodedPathname.startsWith(`${normBase}/`)) {
        subPath = decodedPathname.slice(normBase.length);
    } else {
        subPath = decodedPathname;
    }

    if (subPath === '/healthz') {
        return { kind: 'healthz' };
    }

    if (subPath === '/api/apks') {
        return { kind: 'api_apks' };
    }

    if (subPath === '/api/voice-packs') {
        return { kind: 'api_voice_packs' };
    }

    if (subPath.startsWith('/voice-packs/')) {
        const filename = subPath.slice('/voice-packs/'.length);
        if (!isSafeVoicePackFilename(filename)) {
            return { kind: 'not_found' };
        }
        return { kind: 'voice_pack', filename };
    }

    if (subPath === '/api/admin/personnel') {
        return { kind: 'api_admin_personnel' };
    }

    if (subPath.startsWith('/api/admin/voice-packs/')) {
        const packId = subPath.slice('/api/admin/voice-packs/'.length);
        if (!isSafeVoicePackSlug(packId)) {
            return { kind: 'not_found' };
        }
        return { kind: 'api_admin_voice_pack', packId };
    }

    if (subPath.startsWith('/api/admin/personnel/')) {
        const personId = subPath.slice('/api/admin/personnel/'.length);
        if (!isSafeVoicePackSlug(personId)) {
            return { kind: 'not_found' };
        }
        return { kind: 'api_admin_person', personId };
    }

    if (subPath.startsWith('/apk/')) {
        const id = subPath.slice('/apk/'.length);
        if (!isSafeApkId(id)) {
            return { kind: 'not_found' };
        }
        return { kind: 'apk', id };
    }

    const asset = STATIC_ASSETS.get(subPath);
    if (asset) {
        return {
            kind: 'asset',
            file: asset.file,
            contentType: asset.contentType,
        };
    }

    return { kind: 'not_found' };
}
