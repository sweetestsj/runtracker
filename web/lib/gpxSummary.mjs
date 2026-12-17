const EARTH_RADIUS_METERS = 6_371_000.0;
const METERS_PER_KM = 1_000.0;
const METERS_PER_MILE = 1_609.344;
const FEET_PER_METER = 3.28084;
const ELEVATION_HYSTERESIS_METERS = 3.0;
const MAX_INPUT_CHARS = 25 * 1024 * 1024;

export function isValidCoord(lat, lon) {
    return (
        typeof lat === 'number' &&
        typeof lon === 'number' &&
        Number.isFinite(lat) &&
        Number.isFinite(lon) &&
        lat >= -90 &&
        lat <= 90 &&
        lon >= -180 &&
        lon <= 180
    );
}

export function haversineMeters(lat1, lon1, lat2, lon2) {
    if (!isValidCoord(lat1, lon1) || !isValidCoord(lat2, lon2)) return 0;
    const toRad = Math.PI / 180;
    const dLat = (lat2 - lat1) * toRad;
    const dLon = (lon2 - lon1) * toRad;
    const rLat1 = lat1 * toRad;
    const rLat2 = lat2 * toRad;
    const sinLat = Math.sin(dLat / 2);
    const sinLon = Math.sin(dLon / 2);
    const a = sinLat * sinLat + Math.cos(rLat1) * Math.cos(rLat2) * sinLon * sinLon;
    const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0, 1 - a)));
    const dist = EARTH_RADIUS_METERS * c;
    return Number.isFinite(dist) && dist >= 0 ? dist : 0;
}

export function computeElevationGain(altitudes, hysteresisMeters = ELEVATION_HYSTERESIS_METERS) {
    if (!Array.isArray(altitudes) || altitudes.length === 0) return 0;
    let anchor = null;
    let gain = 0;
    for (const alt of altitudes) {
        if (typeof alt !== 'number' || !Number.isFinite(alt)) continue;
        if (anchor === null) {
            anchor = alt;
            continue;
        }
        const diff = alt - anchor;
        if (diff >= hysteresisMeters) {
            gain += diff;
            anchor = alt;
        } else if (-diff >= hysteresisMeters) {
            anchor = alt;
        }
    }
    return Number.isFinite(gain) && gain > 0 ? gain : 0;
}

export function normalizePolylineSegments(segments, width = 320, height = 160, padding = 14) {
    if (!Array.isArray(segments) || segments.length === 0) return [];
    const validSegments = [];
    let minLat = Infinity;
    let maxLat = -Infinity;
    let minLon = Infinity;
    let maxLon = -Infinity;

    for (const seg of segments) {
        if (!Array.isArray(seg)) continue;
        const pts = [];
        for (const pt of seg) {
            if (!pt || !isValidCoord(pt.lat, pt.lon)) continue;
            pts.push({ lat: pt.lat, lon: pt.lon });
            if (pt.lat < minLat) minLat = pt.lat;
            if (pt.lat > maxLat) maxLat = pt.lat;
            if (pt.lon < minLon) minLon = pt.lon;
            if (pt.lon > maxLon) maxLon = pt.lon;
        }
        if (pts.length > 0) validSegments.push(pts);
    }

    if (validSegments.length === 0) return [];

    const midLat = (minLat + maxLat) / 2;
    const cosLat = Math.max(0.1, Math.cos((midLat * Math.PI) / 180));
    const spanX = (maxLon - minLon) * cosLat;
    const spanY = maxLat - minLat;

    const innerW = Math.max(1, width - padding * 2);
    const innerH = Math.max(1, height - padding * 2);

    if (spanX <= 1e-9 && spanY <= 1e-9) {
        const cx = Number((width / 2).toFixed(2));
        const cy = Number((height / 2).toFixed(2));
        return validSegments.map((seg) => seg.map(() => ({ x: cx, y: cy })));
    }

    const scaleX = spanX > 1e-9 ? innerW / spanX : Infinity;
    const scaleY = spanY > 1e-9 ? innerH / spanY : Infinity;
    const scale = Math.min(scaleX, scaleY);
    const drawW = spanX * scale;
    const drawH = spanY * scale;
    const offsetX = padding + (innerW - drawW) / 2;
    const offsetY = padding + (innerH - drawH) / 2;

    return validSegments.map((seg) =>
        seg.map((pt) => {
            const x = offsetX + (pt.lon - minLon) * cosLat * scale;
            const y = offsetY + (maxLat - pt.lat) * scale;
            return {
                x: Number(x.toFixed(2)),
                y: Number(y.toFixed(2)),
            };
        }),
    );
}

export function decodeXmlEntities(text) {
    if (typeof text !== 'string' || text.length === 0) return '';
    return text.replace(/&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);/g, (match, entity) => {
        switch (entity) {
            case 'amp':
                return '&';
            case 'lt':
                return '<';
            case 'gt':
                return '>';
            case 'quot':
                return '"';
            case 'apos':
                return "'";
            default: {
                if (entity.startsWith('#x')) {
                    const code = Number.parseInt(entity.slice(2), 16);
                    return Number.isFinite(code) && code > 0 && code <= 0x10ffff
                        ? String.fromCodePoint(code)
                        : match;
                }
                if (entity.startsWith('#')) {
                    const code = Number.parseInt(entity.slice(1), 10);
                    return Number.isFinite(code) && code > 0 && code <= 0x10ffff
                        ? String.fromCodePoint(code)
                        : match;
                }
                return match;
            }
        }
    });
}

function extractFirstTagText(block, tagName) {
    const re = new RegExp(`<${tagName}(?:\\s[^>]*)?>([\\s\\S]*?)<\\/${tagName}>`, 'i');
    const m = re.exec(block);
    if (!m) return '';
    const raw = m[1];
    const cdata = /^\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*$/.exec(raw);
    if (cdata) return cdata[1].trim();
    return decodeXmlEntities(raw).trim();
}

function parseAttributes(attrString) {
    const attrs = {};
    const re = /([a-zA-Z_:][a-zA-Z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')/g;
    let m;
    while ((m = re.exec(attrString)) !== null) {
        attrs[m[1]] = decodeXmlEntities(m[2] ?? m[3] ?? '');
    }
    return attrs;
}

export function parseGpx(xmlText) {
    if (typeof xmlText !== 'string' || xmlText.length === 0 || xmlText.length > MAX_INPUT_CHARS) {
        return { ok: false, error: 'GPX input is empty or exceeds size limit' };
    }
    const trimmed = xmlText.trim();
    if (!/<gpx[\s>]/i.test(trimmed) || !/<\/gpx>/i.test(trimmed)) {
        return { ok: false, error: 'Invalid GPX document: missing <gpx> root element' };
    }

    const stripped = trimmed.replace(/<!--[\s\S]*?-->/g, '');
    const metadataMatch = /<metadata(?:\s[^>]*)?>([\s\S]*?)<\/metadata>/i.exec(stripped);
    const metadataBlock = metadataMatch ? metadataMatch[1] : '';
    const trkMatch = /<trk(?:\s[^>]*)?>([\s\S]*?)<\/trk>/i.exec(stripped);
    const trkBlock = trkMatch ? trkMatch[1] : stripped;

    const title = extractFirstTagText(trkBlock, 'name') || extractFirstTagText(metadataBlock, 'name') || 'Untitled Run';
    const notes = extractFirstTagText(trkBlock, 'desc');
    const runType = extractFirstTagText(trkBlock, 'type') || 'RUN';
    const metadataTimeRaw = extractFirstTagText(metadataBlock, 'time');

    const segMatches = [...trkBlock.matchAll(/<trkseg(?:\s[^>]*)?>([\s\S]*?)<\/trkseg>/gi)];
    const rawSegBlocks = segMatches.length > 0 ? segMatches.map((m) => m[1]) : [trkBlock];

    const segments = [];
    const allAltitudes = [];
    let distanceMeters = 0;
    let pointCount = 0;
    let firstTsMs = null;
    let lastTsMs = null;

    const trkptRe = /<trkpt\b([^>]*?)(?:\/>|>([\s\S]*?)<\/trkpt>)/gi;

    for (const segBody of rawSegBlocks) {
        const segPoints = [];
        trkptRe.lastIndex = 0;
        let ptMatch;
        while ((ptMatch = trkptRe.exec(segBody)) !== null) {
            const attrs = parseAttributes(ptMatch[1] || '');
            const lat = Number(attrs.lat);
            const lon = Number(attrs.lon);
            if (!isValidCoord(lat, lon)) continue;

            const inner = ptMatch[2] || '';
            const eleRaw = extractFirstTagText(inner, 'ele');
            const ele = eleRaw !== '' ? Number(eleRaw) : NaN;
            if (Number.isFinite(ele)) {
                allAltitudes.push(ele);
            }

            const timeRaw = extractFirstTagText(inner, 'time');
            const tsMs = timeRaw !== '' ? Date.parse(timeRaw) : NaN;
            if (Number.isFinite(tsMs)) {
                if (firstTsMs === null) firstTsMs = tsMs;
                if (lastTsMs === null || tsMs >= lastTsMs) {
                    lastTsMs = tsMs;
                }
            }

            if (segPoints.length > 0) {
                const prev = segPoints[segPoints.length - 1];
                distanceMeters += haversineMeters(prev.lat, prev.lon, lat, lon);
            }

            segPoints.push({
                lat: lat === 0 ? 0 : lat,
                lon: lon === 0 ? 0 : lon,
                ele: Number.isFinite(ele) ? ele : null,
                tsMs: Number.isFinite(tsMs) ? tsMs : null,
            });
            pointCount++;
        }
        if (segPoints.length > 0) {
            segments.push(segPoints);
        }
    }

    if (pointCount === 0) {
        return { ok: false, error: 'GPX file contains no valid trackpoints' };
    }

    const durationMs =
        firstTsMs !== null && lastTsMs !== null && lastTsMs >= firstTsMs ? lastTsMs - firstTsMs : 0;
    const avgPaceSecPerKm =
        distanceMeters > 0 && durationMs > 0 ? durationMs / 1000 / (distanceMeters / METERS_PER_KM) : null;
    const elevationGainMeters = computeElevationGain(allAltitudes);

    const parsedMetaTime = metadataTimeRaw !== '' ? Date.parse(metadataTimeRaw) : NaN;
    const startedAtMs = Number.isFinite(firstTsMs)
        ? firstTsMs
        : Number.isFinite(parsedMetaTime)
          ? parsedMetaTime
          : null;

    return {
        ok: true,
        kind: 'gpx',
        title,
        notes,
        runType,
        startedAtIso: startedAtMs !== null ? new Date(startedAtMs).toISOString() : null,
        distanceMeters,
        durationMs,
        avgPaceSecPerKm,
        elevationGainMeters,
        pointCount,
        segmentCount: segments.length,
        svgSegments: normalizePolylineSegments(segments),
    };
}

export function parseBackupJson(jsonText) {
    if (typeof jsonText !== 'string' || jsonText.length === 0 || jsonText.length > MAX_INPUT_CHARS) {
        return { ok: false, error: 'Backup JSON is empty or exceeds size limit' };
    }
    let parsed;
    try {
        parsed = JSON.parse(jsonText);
    } catch {
        return { ok: false, error: 'Malformed JSON in backup file' };
    }

    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        return { ok: false, error: 'Backup JSON root must be an object' };
    }
    if (!Number.isInteger(parsed.schemaVersion) || parsed.schemaVersion < 1 || parsed.schemaVersion > 1) {
        return { ok: false, error: `Unsupported backup schemaVersion: ${String(parsed.schemaVersion)}` };
    }
    if (
        !Array.isArray(parsed.runs) ||
        !Array.isArray(parsed.shoes) ||
        !Array.isArray(parsed.trackPoints) ||
        !Array.isArray(parsed.splits) ||
        !Array.isArray(parsed.personalRecords)
    ) {
        return { ok: false, error: 'Backup JSON is missing required data arrays' };
    }

    const pointsByRun = new Map();
    for (const pt of parsed.trackPoints) {
        if (!pt || typeof pt !== 'object') continue;
        if (!Number.isFinite(pt.runId) || !isValidCoord(pt.latitude, pt.longitude)) continue;
        const list = pointsByRun.get(pt.runId);
        if (list) {
            list.push(pt);
        } else {
            pointsByRun.set(pt.runId, [pt]);
        }
    }

    let totalDistanceMeters = 0;
    let totalMovingTimeMs = 0;
    let totalElevationGainMeters = 0;
    let completedRunCount = 0;
    const validRuns = [];

    for (const run of parsed.runs) {
        if (!run || typeof run !== 'object') continue;
        const dist = typeof run.distanceMeters === 'number' && Number.isFinite(run.distanceMeters) && run.distanceMeters >= 0
            ? run.distanceMeters
            : 0;
        const movingMs = typeof run.movingTimeMs === 'number' && Number.isFinite(run.movingTimeMs) && run.movingTimeMs >= 0
            ? run.movingTimeMs
            : 0;
        const elevGain =
            typeof run.elevationGainMeters === 'number' && Number.isFinite(run.elevationGainMeters) && run.elevationGainMeters >= 0
                ? run.elevationGainMeters
                : 0;
        const status = typeof run.status === 'string' ? run.status.toUpperCase() : 'COMPLETED';
        if (status === 'COMPLETED') {
            completedRunCount++;
            totalDistanceMeters += dist;
            totalMovingTimeMs += movingMs;
            totalElevationGainMeters += elevGain;
        }

        const runPoints = (pointsByRun.get(run.id) || []).slice().sort((a, b) => {
            const sa = Number.isFinite(a.sequenceIndex) ? a.sequenceIndex : 0;
            const sb = Number.isFinite(b.sequenceIndex) ? b.sequenceIndex : 0;
            return sa - sb;
        });

        const segments = [];
        let activeSegIndex = null;
        let currentSeg = [];
        for (const pt of runPoints) {
            const segIdx = Number.isInteger(pt.segmentIndex) ? pt.segmentIndex : 0;
            if (activeSegIndex === null || segIdx !== activeSegIndex) {
                if (currentSeg.length > 0) segments.push(currentSeg);
                currentSeg = [];
                activeSegIndex = segIdx;
            }
            currentSeg.push({ lat: pt.latitude, lon: pt.longitude });
        }
        if (currentSeg.length > 0) segments.push(currentSeg);

        const startedAtMs = typeof run.startedAtMs === 'number' && Number.isFinite(run.startedAtMs) && run.startedAtMs >= 0
            ? run.startedAtMs
            : 0;
        const avgPaceSecPerKm =
            dist > 0 && movingMs > 0 ? movingMs / 1000 / (dist / METERS_PER_KM) : null;

        validRuns.push({
            id: run.id,
            title: typeof run.title === 'string' && run.title.trim() ? run.title.trim() : 'Run',
            notes: typeof run.notes === 'string' ? run.notes : '',
            runType: typeof run.runType === 'string' ? run.runType : 'EASY',
            status,
            startedAtMs,
            startedAtIso: new Date(startedAtMs).toISOString(),
            distanceMeters: dist,
            durationMs: movingMs,
            avgPaceSecPerKm,
            elevationGainMeters: elevGain,
            pointCount: runPoints.length,
            segmentCount: segments.length,
            svgSegments: normalizePolylineSegments(segments),
        });
    }

    validRuns.sort((a, b) => b.startedAtMs - a.startedAtMs);
    const recentRuns = validRuns.slice(0, 20);
    const exportedAtMs =
        typeof parsed.exportedAtMs === 'number' && Number.isFinite(parsed.exportedAtMs) && parsed.exportedAtMs >= 0
            ? parsed.exportedAtMs
            : null;

    return {
        ok: true,
        kind: 'backup',
        schemaVersion: parsed.schemaVersion,
        exportedAtIso: exportedAtMs !== null ? new Date(exportedAtMs).toISOString() : null,
        runCount: parsed.runs.length,
        completedRunCount,
        shoeCount: parsed.shoes.length,
        personalRecordCount: parsed.personalRecords.length,
        trackPointCount: parsed.trackPoints.length,
        totalDistanceMeters,
        totalMovingTimeMs,
        totalElevationGainMeters,
        runs: recentRuns,
    };
}

export function formatDistance(meters, unit = 'KM') {
    if (typeof meters !== 'number' || !Number.isFinite(meters) || meters < 0) return '--';
    if (unit === 'MILE') {
        return `${(meters / METERS_PER_MILE).toFixed(2)} mi`;
    }
    return `${(meters / METERS_PER_KM).toFixed(2)} km`;
}

export function formatDurationClock(ms) {
    if (typeof ms !== 'number' || !Number.isFinite(ms) || ms <= 0) return '00:00';
    const totalSec = Math.round(ms / 1000);
    const hours = Math.floor(totalSec / 3600);
    const mins = Math.floor((totalSec % 3600) / 60);
    const secs = totalSec % 60;
    const mm = String(mins).padStart(2, '0');
    const ss = String(secs).padStart(2, '0');
    return hours > 0 ? `${hours}:${mm}:${ss}` : `${mm}:${ss}`;
}

export function formatPace(secPerKm, unit = 'KM') {
    if (typeof secPerKm !== 'number' || !Number.isFinite(secPerKm) || secPerKm <= 0) {
        return unit === 'MILE' ? '--:-- /mi' : '--:-- /km';
    }
    const perUnit = unit === 'MILE' ? secPerKm * (METERS_PER_MILE / METERS_PER_KM) : secPerKm;
    const rounded = Math.round(perUnit);
    const mins = Math.floor(rounded / 60);
    const secs = rounded % 60;
    const suffix = unit === 'MILE' ? '/mi' : '/km';
    return `${mins}:${String(secs).padStart(2, '0')} ${suffix}`;
}

export function formatElevation(meters, unit = 'KM') {
    if (typeof meters !== 'number' || !Number.isFinite(meters) || meters < 0) return '--';
    if (unit === 'MILE') {
        return `${Math.round(meters * FEET_PER_METER)} ft`;
    }
    return `${Math.round(meters)} m`;
}
