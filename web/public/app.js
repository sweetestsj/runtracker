import {
    formatDistance,
    formatDurationClock,
    formatElevation,
    formatPace,
    parseBackupJson,
    parseGpx,
} from './lib/gpxSummary.mjs';

const SVG_NS = 'http://www.w3.org/2000/svg';

let currentUnit = 'KM';
let currentSummary = null;
let selectedBackupRunIndex = 0;
let apkLoadGen = 0;
let voicePackLoadGen = 0;
let fileParseGen = 0;
let lastApkSignature = null;
let lastVoicePackSignature = null;

const unitKmBtn = document.getElementById('unit-km-btn');
const unitMileBtn = document.getElementById('unit-mile-btn');
const refreshApksBtn = document.getElementById('refresh-apks-btn');
const apkStatusEl = document.getElementById('apk-status');
const apkListEl = document.getElementById('apk-list');
const apkEmptyEl = document.getElementById('apk-empty');
const refreshVoicePacksBtn = document.getElementById('refresh-voice-packs-btn');
const voicePackStatusEl = document.getElementById('voice-pack-status');
const voicePackListEl = document.getElementById('voice-pack-list');
const voicePackEmptyEl = document.getElementById('voice-pack-empty');
const serverPathBadgeEl = document.getElementById('server-path-badge');

const dropzoneEl = document.getElementById('dropzone');
const fileInputEl = document.getElementById('file-input');
const clearFileBtn = document.getElementById('clear-file-btn');
const viewerErrorEl = document.getElementById('viewer-error');
const viewerOutputEl = document.getElementById('viewer-output');
const summaryTitleEl = document.getElementById('summary-title');
const summaryMetaEl = document.getElementById('summary-meta');
const summaryBadgeEl = document.getElementById('summary-badge');
const summaryNotesEl = document.getElementById('summary-notes');
const metricsGridEl = document.getElementById('metrics-grid');
const routeCardEl = document.getElementById('route-card');
const routeLabelEl = document.getElementById('route-label');
const routeSvgEl = document.getElementById('route-svg');
const backupRunsSectionEl = document.getElementById('backup-runs-section');
const backupRunsListEl = document.getElementById('backup-runs-list');

function formatFileSize(bytes) {
    if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes < 0) return '--';
    if (bytes >= 1024 * 1024) {
        return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
    }
    return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function formatDateIso(iso) {
    if (!iso) return 'Unknown date';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return 'Unknown date';
    return d.toLocaleString();
}

function createMetricCell(label, value) {
    const cell = document.createElement('div');
    cell.className = 'metric-cell';

    const labelEl = document.createElement('div');
    labelEl.className = 'metric-label';
    labelEl.textContent = label;

    const valueEl = document.createElement('div');
    valueEl.className = 'metric-value';
    valueEl.textContent = value;

    cell.append(labelEl, valueEl);
    return cell;
}

function renderSvgSegments(svgSegments, labelText) {
    routeSvgEl.replaceChildren();
    if (!Array.isArray(svgSegments) || svgSegments.length === 0) {
        routeCardEl.classList.add('hidden');
        return;
    }

    routeLabelEl.textContent = labelText;

    for (const seg of svgSegments) {
        if (!Array.isArray(seg) || seg.length === 0) continue;
        if (seg.length >= 2) {
            const poly = document.createElementNS(SVG_NS, 'polyline');
            poly.setAttribute('class', 'route-polyline');
            poly.setAttribute('points', seg.map((pt) => `${pt.x},${pt.y}`).join(' '));
            routeSvgEl.appendChild(poly);
        }
    }

    const firstSeg = svgSegments[0];
    const lastSeg = svgSegments[svgSegments.length - 1];
    const startPt = firstSeg && firstSeg[0];
    const endPt = lastSeg && lastSeg[lastSeg.length - 1];

    if (startPt) {
        const startCircle = document.createElementNS(SVG_NS, 'circle');
        startCircle.setAttribute('class', 'route-start');
        startCircle.setAttribute('cx', String(startPt.x));
        startCircle.setAttribute('cy', String(startPt.y));
        startCircle.setAttribute('r', '4.5');
        routeSvgEl.appendChild(startCircle);
    }

    if (endPt) {
        const endCircle = document.createElementNS(SVG_NS, 'circle');
        endCircle.setAttribute('class', 'route-end');
        endCircle.setAttribute('cx', String(endPt.x));
        endCircle.setAttribute('cy', String(endPt.y));
        endCircle.setAttribute('r', '4.5');
        routeSvgEl.appendChild(endCircle);
    }

    routeCardEl.classList.remove('hidden');
}

function renderApks(apks, basePath) {
    serverPathBadgeEl.textContent = `Base path: ${basePath || '/runtracker'}`;
    const signature = JSON.stringify(apks.map((a) => [a.id, a.sizeBytes, a.modifiedAtIso]));
    if (signature === lastApkSignature) {
        return;
    }
    lastApkSignature = signature;
    apkListEl.replaceChildren();

    if (apks.length === 0) {
        apkStatusEl.textContent = '0 APKs available in /apks.';
        apkEmptyEl.classList.remove('hidden');
        return;
    }

    apkEmptyEl.classList.add('hidden');
    apkStatusEl.textContent = `${apks.length} APK build${apks.length === 1 ? '' : 's'} ready to install.`;

    for (const apk of apks) {
        const row = document.createElement('div');
        row.className = 'apk-item';

        const info = document.createElement('div');
        const titleRow = document.createElement('div');
        titleRow.className = 'apk-title-row';

        const nameEl = document.createElement('span');
        nameEl.className = 'apk-name';
        nameEl.textContent = apk.filename;

        const badge = document.createElement('span');
        badge.className = 'pill-badge';
        badge.textContent = apk.variant || 'apk';

        titleRow.append(nameEl, badge);

        const meta = document.createElement('p');
        meta.className = 'apk-meta';
        meta.textContent = `${formatFileSize(apk.sizeBytes)} • Updated ${formatDateIso(apk.modifiedAtIso)}`;

        info.append(titleRow, meta);

        const downloadLink = document.createElement('a');
        downloadLink.className = 'btn-primary';
        downloadLink.href = apk.downloadPath;
        downloadLink.setAttribute('download', apk.filename);
        downloadLink.textContent = 'Download APK';

        row.append(info, downloadLink);
        apkListEl.appendChild(row);
    }
}

async function loadApks() {
    const gen = ++apkLoadGen;
    apkStatusEl.textContent = 'Refreshing APK list...';
    try {
        const resp = await fetch('./api/apks', { cache: 'no-store' });
        if (gen !== apkLoadGen) return;
        if (!resp.ok) {
            throw new Error(`HTTP ${resp.status}`);
        }
        const payload = await resp.json();
        if (gen !== apkLoadGen) return;
        renderApks(Array.isArray(payload.apks) ? payload.apks : [], payload.basePath);
    } catch {
        if (gen !== apkLoadGen) return;
        apkStatusEl.textContent = 'Unable to load APK list from server.';
        apkEmptyEl.classList.remove('hidden');
    }
}

function renderVoicePacks(packs) {
    const signature = JSON.stringify(
        packs.map((p) => [p.packId, p.displayName, p.personName, p.clipCount, p.sizeBytes, p.createdAtIso]),
    );
    if (signature === lastVoicePackSignature) return;
    lastVoicePackSignature = signature;
    voicePackListEl.replaceChildren();

    if (packs.length === 0) {
        voicePackStatusEl.textContent = '0 custom voice packs available.';
        voicePackEmptyEl.classList.remove('hidden');
        return;
    }

    voicePackEmptyEl.classList.add('hidden');
    voicePackStatusEl.textContent = `${packs.length} voice pack${packs.length === 1 ? '' : 's'} ready for offline import.`;

    for (const pack of packs) {
        const row = document.createElement('div');
        row.className = 'apk-item';

        const info = document.createElement('div');
        const titleRow = document.createElement('div');
        titleRow.className = 'apk-title-row';

        const nameEl = document.createElement('span');
        nameEl.className = 'apk-name';
        nameEl.textContent = pack.displayName || pack.packId;

        const badge = document.createElement('span');
        badge.className = 'pill-badge';
        badge.textContent = pack.personName || pack.personId || 'voice';

        titleRow.append(nameEl, badge);

        const meta = document.createElement('p');
        meta.className = 'apk-meta';
        meta.textContent = `${pack.clipCount || 0} clips • ${formatFileSize(pack.sizeBytes)} • Created ${formatDateIso(pack.createdAtIso)}`;

        info.append(titleRow, meta);

        const downloadLink = document.createElement('a');
        downloadLink.className = 'btn-primary';
        downloadLink.href = pack.downloadPath;
        downloadLink.setAttribute('download', pack.filename || `${pack.packId}.zip`);
        downloadLink.textContent = 'Download Pack';

        row.append(info, downloadLink);
        voicePackListEl.appendChild(row);
    }
}

async function loadVoicePacks() {
    const gen = ++voicePackLoadGen;
    voicePackStatusEl.textContent = 'Refreshing voice packs...';
    try {
        const resp = await fetch('./api/voice-packs', { cache: 'no-store' });
        if (gen !== voicePackLoadGen) return;
        if (!resp.ok) {
            throw new Error(`HTTP ${resp.status}`);
        }
        const payload = await resp.json();
        if (gen !== voicePackLoadGen) return;
        renderVoicePacks(Array.isArray(payload.voicePacks) ? payload.voicePacks : []);
    } catch {
        if (gen !== voicePackLoadGen) return;
        voicePackStatusEl.textContent = 'Unable to load custom voice packs from server.';
        voicePackEmptyEl.classList.remove('hidden');
    }
}

function renderSummary() {
    if (!currentSummary) {
        viewerOutputEl.classList.add('hidden');
        clearFileBtn.classList.add('hidden');
        return;
    }

    viewerErrorEl.classList.add('hidden');
    viewerOutputEl.classList.remove('hidden');
    clearFileBtn.classList.remove('hidden');
    metricsGridEl.replaceChildren();

    if (currentSummary.kind === 'gpx') {
        backupRunsSectionEl.classList.add('hidden');
        summaryTitleEl.textContent = currentSummary.title;
        summaryMetaEl.textContent = `${formatDateIso(currentSummary.startedAtIso)} • ${currentSummary.segmentCount} segment${currentSummary.segmentCount === 1 ? '' : 's'}`;
        summaryBadgeEl.textContent = currentSummary.runType || 'GPX';

        if (currentSummary.notes) {
            summaryNotesEl.textContent = currentSummary.notes;
            summaryNotesEl.classList.remove('hidden');
        } else {
            summaryNotesEl.classList.add('hidden');
        }

        metricsGridEl.append(
            createMetricCell('Distance', formatDistance(currentSummary.distanceMeters, currentUnit)),
            createMetricCell('Duration', formatDurationClock(currentSummary.durationMs)),
            createMetricCell('Avg Pace', formatPace(currentSummary.avgPaceSecPerKm, currentUnit)),
            createMetricCell('Elev Gain', formatElevation(currentSummary.elevationGainMeters, currentUnit)),
            createMetricCell('Trackpoints', String(currentSummary.pointCount)),
        );

        renderSvgSegments(currentSummary.svgSegments, `Route Preview (${currentSummary.segmentCount} seg)`);
        return;
    }

    // Backup JSON view
    summaryTitleEl.textContent = 'RunTracker Full Backup';
    summaryMetaEl.textContent = `Schema v${currentSummary.schemaVersion} • Exported ${formatDateIso(currentSummary.exportedAtIso)}`;
    summaryBadgeEl.textContent = `${currentSummary.runCount} runs`;
    summaryNotesEl.classList.add('hidden');

    metricsGridEl.append(
        createMetricCell('Total Distance', formatDistance(currentSummary.totalDistanceMeters, currentUnit)),
        createMetricCell('Moving Time', formatDurationClock(currentSummary.totalMovingTimeMs)),
        createMetricCell('Elev Gain', formatElevation(currentSummary.totalElevationGainMeters, currentUnit)),
        createMetricCell('Completed Runs', String(currentSummary.completedRunCount)),
        createMetricCell('Shoes / PRs', `${currentSummary.shoeCount} / ${currentSummary.personalRecordCount}`),
        createMetricCell('Trackpoints', String(currentSummary.trackPointCount)),
    );

    const runs = currentSummary.runs || [];
    backupRunsListEl.replaceChildren();
    if (runs.length === 0) {
        backupRunsSectionEl.classList.add('hidden');
        routeCardEl.classList.add('hidden');
        return;
    }

    if (selectedBackupRunIndex >= runs.length) {
        selectedBackupRunIndex = 0;
    }
    backupRunsSectionEl.classList.remove('hidden');

    runs.forEach((run, idx) => {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = idx === selectedBackupRunIndex ? 'backup-run-row is-selected' : 'backup-run-row';

        const left = document.createElement('span');
        left.textContent = `${run.title} (${formatDateIso(run.startedAtIso)})`;

        const right = document.createElement('span');
        right.className = 'mono-muted';
        right.textContent = `${formatDistance(run.distanceMeters, currentUnit)} • ${formatPace(run.avgPaceSecPerKm, currentUnit)}`;

        btn.append(left, right);
        btn.addEventListener('click', () => {
            selectedBackupRunIndex = idx;
            renderSummary();
        });
        backupRunsListEl.appendChild(btn);
    });

    const selectedRun = runs[selectedBackupRunIndex];
    renderSvgSegments(
        selectedRun.svgSegments,
        `Route: ${selectedRun.title} (${selectedRun.pointCount} pts)`,
    );
}

function showViewerError(message) {
    currentSummary = null;
    viewerOutputEl.classList.add('hidden');
    clearFileBtn.classList.remove('hidden');
    viewerErrorEl.textContent = message;
    viewerErrorEl.classList.remove('hidden');
}

async function handleSelectedFile(file) {
    if (!file) return;
    const gen = ++fileParseGen;
    try {
        const text = await file.text();
        if (gen !== fileParseGen) return;

        const lowerName = (file.name || '').toLowerCase();
        const trimmed = text.trimStart();
        const looksJson = lowerName.endsWith('.json') || trimmed.startsWith('{') || trimmed.startsWith('[');
        const result = looksJson ? parseBackupJson(text) : parseGpx(text);

        if (!result.ok) {
            showViewerError(result.error || 'Unable to parse selected file.');
            return;
        }
        currentSummary = result;
        selectedBackupRunIndex = 0;
        renderSummary();
    } catch {
        if (gen !== fileParseGen) return;
        showViewerError('Failed to read selected file.');
    }
}

function setUnit(nextUnit) {
    if (nextUnit === currentUnit) return;
    currentUnit = nextUnit;
    unitKmBtn.classList.toggle('is-active', nextUnit === 'KM');
    unitMileBtn.classList.toggle('is-active', nextUnit === 'MILE');
    renderSummary();
}

unitKmBtn.addEventListener('click', () => setUnit('KM'));
unitMileBtn.addEventListener('click', () => setUnit('MILE'));
refreshApksBtn.addEventListener('click', () => loadApks());
refreshVoicePacksBtn.addEventListener('click', () => loadVoicePacks());

clearFileBtn.addEventListener('click', () => {
    fileParseGen++;
    currentSummary = null;
    fileInputEl.value = '';
    viewerErrorEl.classList.add('hidden');
    renderSummary();
});

fileInputEl.addEventListener('change', (ev) => {
    const file = ev.target.files && ev.target.files[0];
    if (file) handleSelectedFile(file);
});

dropzoneEl.addEventListener('dragover', (ev) => {
    ev.preventDefault();
    dropzoneEl.classList.add('is-dragover');
});

dropzoneEl.addEventListener('dragleave', () => {
    dropzoneEl.classList.remove('is-dragover');
});

dropzoneEl.addEventListener('drop', (ev) => {
    ev.preventDefault();
    dropzoneEl.classList.remove('is-dragover');
    const file = ev.dataTransfer && ev.dataTransfer.files && ev.dataTransfer.files[0];
    if (file) handleSelectedFile(file);
});

dropzoneEl.addEventListener('keydown', (ev) => {
    if (ev.key === 'Enter' || ev.key === ' ') {
        ev.preventDefault();
        fileInputEl.click();
    }
});

loadApks();
loadVoicePacks();
