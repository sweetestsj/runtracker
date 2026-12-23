import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import path from 'node:path';
import url from 'node:url';
import { DEFAULT_PORT } from '../server.mjs';

const REPO_ROOT = path.resolve(path.dirname(url.fileURLToPath(import.meta.url)), '../..');

function extractComposeServices(composeContent) {
    const lines = composeContent.split(/\r?\n/);
    const services = new Map();
    let inServices = false;
    let currentService = null;
    let currentLines = [];

    for (const line of lines) {
        if (/^services:\s*(#.*)?$/.test(line)) {
            inServices = true;
            continue;
        }
        if (inServices && /^[a-zA-Z0-9_-]+:\s*(#.*)?$/.test(line)) {
            if (currentService !== null) {
                services.set(currentService, currentLines.join('\n'));
            }
            currentService = null;
            inServices = false;
            continue;
        }
        if (!inServices) {
            continue;
        }

        const serviceMatch = /^  ([a-zA-Z0-9_-]+):\s*(#.*)?$/.exec(line);
        if (serviceMatch) {
            if (currentService !== null) {
                services.set(currentService, currentLines.join('\n'));
            }
            currentService = serviceMatch[1];
            currentLines = [];
            continue;
        }

        if (currentService !== null) {
            currentLines.push(line);
        }
    }

    if (currentService !== null) {
        services.set(currentService, currentLines.join('\n'));
    }
    return services;
}

test('Dockerfile pins linux/amd64 base image for x86_64 aapt2 and preinstalls build-tools 34.0.0 and 35.0.0', async () => {
    const dockerfile = await fs.readFile(path.join(REPO_ROOT, 'Dockerfile'), 'utf8');
    const firstLine = dockerfile.split(/\r?\n/)[0];
    assert.ok(
        firstLine.startsWith('FROM --platform=linux/amd64 '),
        `Expected Dockerfile line 1 to start with "FROM --platform=linux/amd64 ", got: ${firstLine}`,
    );
    assert.ok(
        dockerfile.includes('build-tools;34.0.0'),
        'Dockerfile must install build-tools;34.0.0 for AGP 8.7.3',
    );
    assert.ok(
        dockerfile.includes('build-tools;35.0.0'),
        'Dockerfile must install build-tools;35.0.0',
    );
});

test('docker-compose.yml pins Android SDK tool services to linux/amd64 while keeping web native multi-arch', async () => {
    const compose = await fs.readFile(path.join(REPO_ROOT, 'docker-compose.yml'), 'utf8');
    const services = extractComposeServices(compose);

    for (const serviceName of ['test', 'build-debug', 'build-release', 'check']) {
        const block = services.get(serviceName);
        assert.ok(block, `Expected service "${serviceName}" in docker-compose.yml`);
        assert.match(
            block,
            /^\s+platform:\s*linux\/amd64\s*(#.*)?$/m,
            `Service "${serviceName}" must set platform: linux/amd64`,
        );
        assert.match(
            block,
            /^\s+image:\s*runtracker-android-sdk:latest\s*(#.*)?$/m,
            `Service "${serviceName}" must share image: runtracker-android-sdk:latest`,
        );
    }

    const webBlock = services.get('web');
    assert.ok(webBlock, 'Expected service "web" in docker-compose.yml');
    assert.equal(
        /^\s+platform:/m.test(webBlock),
        false,
        'Service "web" must remain multi-arch without a platform pin',
    );
    assert.equal(
        webBlock.includes('linux/amd64'),
        false,
        'Service "web" must not force linux/amd64',
    );

    const webDockerfile = await fs.readFile(path.join(REPO_ROOT, 'web/Dockerfile'), 'utf8');
    assert.equal(
        webDockerfile.includes('linux/amd64'),
        false,
        'web/Dockerfile must remain multi-arch without forcing linux/amd64',
    );
});

test('Companion Web default port matches deterministic sha256("runtracker") hash 4475 across server, compose, and Dockerfile', async () => {
    const digest = crypto.createHash('sha256').update('runtracker').digest();
    const expectedPort = 4000 + (digest.readUInt16BE(0) % 3000);
    assert.equal(expectedPort, 4475);
    assert.equal(DEFAULT_PORT, expectedPort);

    const compose = await fs.readFile(path.join(REPO_ROOT, 'docker-compose.yml'), 'utf8');
    assert.match(
        compose,
        /^\s*-\s*"127\.0\.0\.1:\$\{RUNTRACKER_PORT:-4475\}:4475"\s*$/m,
        'docker-compose.yml must bind 127.0.0.1:${RUNTRACKER_PORT:-4475}:4475',
    );
    assert.match(
        compose,
        /^\s*PORT:\s*4475\s*$/m,
        'docker-compose.yml web environment must default PORT to 4475',
    );

    const webDockerfile = await fs.readFile(path.join(REPO_ROOT, 'web/Dockerfile'), 'utf8');
    assert.match(webDockerfile, /ENV\s+PORT=4475\b/);
    assert.match(webDockerfile, /^EXPOSE\s+4475\s*$/m);
    assert.match(webDockerfile, /process\.env\.PORT\s*\|\|\s*4475/);
});

test('app/debug.keystore is committed, .gitignore allowlists only app/debug.keystore, and Gradle/CI wire fixed signing and monotonic versionCode', async () => {
    const keystoreStat = await fs.stat(path.join(REPO_ROOT, 'app/debug.keystore'));
    assert.ok(keystoreStat.isFile(), 'app/debug.keystore must be a regular file');
    assert.ok(keystoreStat.size > 0, 'app/debug.keystore must be non-empty');

    const gitignore = await fs.readFile(path.join(REPO_ROOT, '.gitignore'), 'utf8');
    const gitignoreLines = gitignore.split(/\r?\n/).map((line) => line.trim());
    const jksIdx = gitignoreLines.indexOf('*.jks');
    const keystoreIdx = gitignoreLines.indexOf('*.keystore');
    const allowlistIdx = gitignoreLines.indexOf('!app/debug.keystore');
    assert.ok(jksIdx >= 0, '.gitignore must continue ignoring *.jks');
    assert.ok(keystoreIdx >= 0, '.gitignore must continue ignoring *.keystore');
    assert.ok(
        allowlistIdx > keystoreIdx,
        '.gitignore must place !app/debug.keystore after *.keystore so only app/debug.keystore is tracked',
    );

    const gradle = await fs.readFile(path.join(REPO_ROOT, 'app/build.gradle.kts'), 'utf8');
    assert.match(gradle, /storeFile\s*=\s*file\("debug\.keystore"\)/);
    assert.match(gradle, /storePassword\s*=\s*"android"/);
    assert.match(gradle, /keyAlias\s*=\s*"androiddebugkey"/);
    assert.match(gradle, /keyPassword\s*=\s*"android"/);
    assert.match(gradle, /signingConfig\s*=\s*signingConfigs\.getByName\("debug"\)/);
    assert.match(gradle, /"git",\s*"rev-list",\s*"--count",\s*"HEAD"/);
    assert.match(gradle, /GITHUB_RUN_NUMBER/);
    assert.match(gradle, /\.coerceAtLeast\(2\)/);
    assert.match(gradle, /versionCode\s*=\s*appVersionCode\b/);
    assert.equal(
        /^\s*versionCode\s*=\s*1\s*$/m.test(gradle),
        false,
        'app/build.gradle.kts must not hardcode versionCode = 1',
    );

    const ci = await fs.readFile(path.join(REPO_ROOT, '.github/workflows/ci.yml'), 'utf8');
    assert.match(
        ci,
        /uses:\s*actions\/checkout@v4\r?\n\s+with:\r?\n\s+fetch-depth:\s*0\b/,
        '.github/workflows/ci.yml must checkout full history (fetch-depth: 0) for deterministic versionCode',
    );
});

