import test from 'node:test';
import assert from 'node:assert/strict';
import {
    computeElevationGain,
    formatDistance,
    formatDurationClock,
    formatElevation,
    formatPace,
    haversineMeters,
    normalizePolylineSegments,
    parseBackupJson,
    parseGpx,
} from '../lib/gpxSummary.mjs';

test('parseGpx parses multi-segment GPX 1.1 XML, computes distance/duration/pace/3m elevation gain, and filters invalid coords', () => {
    const gpx = `<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="RunTracker" xmlns="http://www.topografix.com/GPX/1/1">
  <metadata>
    <name>Metadata Fallback</name>
    <time>2025-04-10T06:00:00Z</time>
  </metadata>
  <trk>
    <name>Morning &lt;script&gt;alert(1)&lt;/script&gt; Tempo &amp; Hills</name>
    <desc>Strong finish &quot;A&quot;</desc>
    <type>TEMPO</type>
    <trkseg>
      <trkpt lat="37.770000" lon="-122.420000">
        <ele>10.0</ele>
        <time>2025-04-10T06:00:00Z</time>
      </trkpt>
      <trkpt lat="NaN" lon="-122.420000">
        <ele>999.0</ele>
        <time>2025-04-10T06:01:00Z</time>
      </trkpt>
      <trkpt lat="37.774500" lon="-122.420000">
        <ele>15.0</ele>
        <time>2025-04-10T06:02:00Z</time>
      </trkpt>
    </trkseg>
    <trkseg>
      <trkpt lon="-122.420000" lat="37.776000">
        <ele>16.5</ele>
        <time>2025-04-10T06:03:00Z</time>
      </trkpt>
      <trkpt lat="37.780500" lon="-122.420000">
        <ele>21.0</ele>
        <time>2025-04-10T06:05:00Z</time>
      </trkpt>
    </trkseg>
  </trk>
</gpx>`;

    const summary = parseGpx(gpx);
    assert.equal(summary.ok, true);
    assert.equal(summary.kind, 'gpx');
    assert.equal(summary.title, 'Morning <script>alert(1)</script> Tempo & Hills');
    assert.equal(summary.notes, 'Strong finish "A"');
    assert.equal(summary.runType, 'TEMPO');
    assert.equal(summary.pointCount, 4);
    assert.equal(summary.segmentCount, 2);
    assert.equal(summary.svgSegments.length, 2);
    assert.equal(summary.durationMs, 300_000);

    // Distance across 2 segments (~500m + ~500m = ~1000m) without pause gap distance!
    const expectedSeg1 = haversineMeters(37.77, -122.42, 37.7745, -122.42);
    const expectedSeg2 = haversineMeters(37.776, -122.42, 37.7805, -122.42);
    assert.ok(Math.abs(summary.distanceMeters - (expectedSeg1 + expectedSeg2)) < 0.1);
    assert.ok(summary.avgPaceSecPerKm > 250 && summary.avgPaceSecPerKm < 350);

    // Elevation hysteresis 3.0m: 10 -> 15 (+5), 16.5 (< 3m diff from 15), 21.0 (21 - 15 = +6) => 11.0m
    assert.equal(summary.elevationGainMeters, 11.0);
});

test('parseGpx fails closed on empty, malformed, oversized, or zero-valid-point inputs', () => {
    assert.equal(parseGpx('').ok, false);
    assert.equal(parseGpx(null).ok, false);
    assert.equal(parseGpx('<notgpx/>').ok, false);
    assert.equal(
        parseGpx('<gpx version="1.1"><trk><trkseg><trkpt lat="95" lon="0"/></trkseg></trk></gpx>').ok,
        false,
    );
});

test('parseBackupJson summarizes RunTracker v1 backup JSON and fails closed on corrupt or unsupported payloads', () => {
    const backup = {
        schemaVersion: 1,
        exportedAtMs: 1_700_000_500_000,
        shoes: [{ id: 1, name: 'Pegasus 41' }],
        runs: [
            {
                id: 10,
                status: 'COMPLETED',
                title: 'Track 5K',
                notes: 'PB',
                runType: 'RACE',
                startedAtMs: 1_700_000_000_000,
                movingTimeMs: 1_200_000,
                distanceMeters: 5_000,
                elevationGainMeters: 30,
            },
            {
                id: 11,
                status: 'IN_PROGRESS',
                title: 'Incomplete',
                startedAtMs: 1_700_000_400_000,
                movingTimeMs: 100_000,
                distanceMeters: 400,
                elevationGainMeters: 0,
            },
        ],
        trackPoints: [
            { id: 1, runId: 10, sequenceIndex: 0, segmentIndex: 0, latitude: 37.77, longitude: -122.42 },
            { id: 2, runId: 10, sequenceIndex: 1, segmentIndex: 0, latitude: 37.78, longitude: -122.41 },
            { id: 3, runId: 10, sequenceIndex: 2, segmentIndex: 1, latitude: 37.785, longitude: -122.405 },
        ],
        splits: [],
        personalRecords: [{ id: 1, distanceKey: '5K', runId: 10, durationMs: 1_200_000 }],
    };

    const parsed = parseBackupJson(JSON.stringify(backup));
    assert.equal(parsed.ok, true);
    assert.equal(parsed.kind, 'backup');
    assert.equal(parsed.runCount, 2);
    assert.equal(parsed.completedRunCount, 1);
    assert.equal(parsed.shoeCount, 1);
    assert.equal(parsed.personalRecordCount, 1);
    assert.equal(parsed.totalDistanceMeters, 5_000);
    assert.equal(parsed.totalMovingTimeMs, 1_200_000);
    assert.equal(parsed.runs.length, 2);
    assert.equal(parsed.runs[1].segmentCount, 2);
    assert.equal(parsed.runs[1].svgSegments.length, 2);

    assert.equal(parseBackupJson('{bad').ok, false);
    assert.equal(parseBackupJson('[]').ok, false);
    assert.equal(parseBackupJson(JSON.stringify({ ...backup, schemaVersion: 99 })).ok, false);
    assert.equal(parseBackupJson(JSON.stringify({ schemaVersion: 1 })).ok, false);
});

test('elevation gain, polyline normalization, and unit formatters handle edge cases safely', () => {
    assert.equal(computeElevationGain([10, 11.5, 12.9, 10.5, 13.0]), 3.0);
    const singlePt = normalizePolylineSegments([[{ lat: 37.77, lon: -122.42 }]], 320, 160);
    assert.deepEqual(singlePt, [[{ x: 160, y: 80 }]]);

    assert.equal(formatDistance(1_609.344, 'MILE'), '1.00 mi');
    assert.equal(formatDistance(5_000, 'KM'), '5.00 km');
    assert.equal(formatDurationClock(3_661_000), '1:01:01');
    assert.equal(formatPace(300, 'KM'), '5:00 /km');
    assert.equal(formatElevation(100, 'MILE'), '328 ft');
});

test('parseGpx handles ReDoS unclosed tag inputs cleanly in linear time, rejects empty lat/lon, empty trkseg, non-finite ele, and preserves XSS payloads as plain text', () => {
    // 1. Repeated unclosed tags (no catastrophic backtracking)
    const unclosedTrkpt = `<gpx version="1.1"><trk><trkseg>${'<trkpt '.repeat(30_000)}</trkseg></trk></gpx>`;
    assert.equal(parseGpx(unclosedTrkpt).ok, false);

    const unclosedCloseTag = `<gpx version="1.1"><trk><trkseg>${'<trkpt lat="1" lon="2">'.repeat(15_000)}</trkseg></trk></gpx>`;
    assert.equal(parseGpx(unclosedCloseTag).ok, false);

    const unclosedEle = `<gpx version="1.1"><trk><trkseg><trkpt lat="37.77" lon="-122.42">${'<ele '.repeat(30_000)}</trkpt></trkseg></trk></gpx>`;
    const eleRes = parseGpx(unclosedEle);
    assert.equal(eleRes.ok, true);
    assert.equal(eleRes.elevationGainMeters, 0);

    // 2. Empty lat="" / lon="" must NOT map to (0, 0)
    const emptyCoords = `<gpx version="1.1"><trk><trkseg>
        <trkpt lat="" lon="-122.42"/>
        <trkpt lat="37.77" lon="   "/>
        <trkpt lat="" lon=""/>
    </trkseg></trk></gpx>`;
    assert.equal(parseGpx(emptyCoords).ok, false);

    // 3. Empty <trkseg>, non-finite <ele>, and plain-text <img src=x onerror=alert(1)> preservation
    const mixedGpx = `<gpx version="1.1"><trk>
        <name><![CDATA[<img src=x onerror=alert(1)>]]></name>
        <desc>&lt;img src=x onerror=alert(1)&gt;</desc>
        <trkseg></trkseg>
        <trkseg>
            <trkpt lat="37.77" lon="-122.42"><ele>Infinity</ele></trkpt>
            <trkpt lat="37.78" lon="-122.42"><ele>NaN</ele></trkpt>
        </trkseg>
    </trk></gpx>`;
    const parsedMixed = parseGpx(mixedGpx);
    assert.equal(parsedMixed.ok, true);
    assert.equal(parsedMixed.title, '<img src=x onerror=alert(1)>');
    assert.equal(parsedMixed.notes, '<img src=x onerror=alert(1)>');
    assert.equal(parsedMixed.segmentCount, 1);
    assert.equal(parsedMixed.pointCount, 2);
    assert.equal(parsedMixed.elevationGainMeters, 0);
});

test('parseBackupJson fails closed without RangeError on extreme finite timestamps like 1e20', () => {
    const extremeBackup = {
        schemaVersion: 1,
        exportedAtMs: 1e20,
        shoes: [],
        runs: [
            {
                id: 1,
                status: 'COMPLETED',
                title: 'Far Future Timestamp',
                startedAtMs: 1e20,
                movingTimeMs: 120_000,
                distanceMeters: 1_000,
                elevationGainMeters: 0,
            },
        ],
        trackPoints: [],
        splits: [],
        personalRecords: [],
    };
    const parsed = parseBackupJson(JSON.stringify(extremeBackup));
    assert.equal(parsed.ok, true);
    assert.equal(parsed.exportedAtIso, null);
    assert.equal(parsed.runs[0].startedAtIso, null);
});
