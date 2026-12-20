import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import fs from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import url from 'node:url';
import { scanApks } from '../server.mjs';

const REPO_ROOT = path.resolve(path.dirname(url.fileURLToPath(import.meta.url)), '../..');
const DEPLOY_SCRIPT = path.join(REPO_ROOT, 'scripts/mac-auto-deploy.sh');
const INSTALL_SCRIPT = path.join(REPO_ROOT, 'scripts/install-mac-autodeploy.sh');

function getDeadPid() {
    const res = spawnSync('true');
    assert.equal(res.status, 0);
    assert.ok(Number.isInteger(res.pid) && res.pid > 0);
    return res.pid;
}

function assertCleanPlistXml(xmlText) {
    assert.match(xmlText, /^<\?xml version="1\.0" encoding="UTF-8"\?>/);
    assert.match(xmlText, /<!DOCTYPE plist PUBLIC "-\/\/Apple\/\/DTD PLIST 1\.0\/\/EN"/);
    assert.match(xmlText, /<plist version="1\.0">[\s\S]*<\/plist>\s*$/);

    // Ensure no unescaped '&' exists anywhere inside XML text nodes.
    const unescapedAmp = /&(?!(?:amp|lt|gt|quot|apos|#\d+|#x[0-9a-fA-F]+);)/;
    assert.equal(unescapedAmp.test(xmlText), false, `Found unescaped '&' in plist XML:\n${xmlText}`);

    // Verify tag nesting balance for the plist subset (<dict>, <array>, <key>, <string>, <integer>).
    const tagRe = /<\/?([a-zA-Z]+)(?:\s[^>]*)?(\/?)>/g;
    const stack = [];
    let match;
    while ((match = tagRe.exec(xmlText)) !== null) {
        const full = match[0];
        const tag = match[1];
        const selfClosing = match[2] === '/';
        if (selfClosing) continue;
        if (full.startsWith('</')) {
            const top = stack.pop();
            assert.equal(top, tag, `Mismatched closing tag </${tag}> (expected </${top}>)`);
        } else {
            stack.push(tag);
        }
    }
    assert.deepEqual(stack, [], `Unclosed XML tags remaining: ${stack.join(', ')}`);
}

test('auto-deploy scripts are executable and pass bash -n syntax check', async () => {
    for (const scriptPath of [DEPLOY_SCRIPT, INSTALL_SCRIPT]) {
        const stat = await fs.stat(scriptPath);
        assert.ok(stat.isFile(), `Expected file at ${scriptPath}`);
        assert.ok((stat.mode & 0o111) !== 0, `Expected executable bit (+x) on ${scriptPath}`);

        const syntax = spawnSync('bash', ['-n', scriptPath], { encoding: 'utf8' });
        assert.equal(
            syntax.status,
            0,
            `bash -n failed for ${scriptPath}: ${syntax.stderr || syntax.stdout}`,
        );
    }
});

test('mac-auto-deploy.sh exits 0 silently when repo dir is missing, non-git, or docker is unavailable', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-autodeploy-guard-'));
    const lockDir = path.join(tmpDir, 'test.lock');
    t.after(async () => {
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    // 1. Missing repository directory
    const missingRepo = path.join(tmpDir, 'does-not-exist');
    const missingRes = spawnSync(DEPLOY_SCRIPT, [], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: missingRepo,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
        },
        encoding: 'utf8',
    });
    assert.equal(missingRes.status, 0, missingRes.stderr);
    assert.equal(missingRes.stdout, '');
    assert.equal(missingRes.stderr, '');

    // 2. Existing directory that is not a git repo
    const nonGitDir = path.join(tmpDir, 'not-a-repo');
    await fs.mkdir(nonGitDir, { recursive: true });
    const nonGitRes = spawnSync(DEPLOY_SCRIPT, [], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: nonGitDir,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
        },
        encoding: 'utf8',
    });
    assert.equal(nonGitRes.status, 0, nonGitRes.stderr);
    assert.equal(nonGitRes.stdout, '');
    assert.equal(nonGitRes.stderr, '');

    // 3. Valid git repo when docker info fails (e.g., Colima not booted yet)
    const gitDir = path.join(tmpDir, 'repo');
    await fs.mkdir(gitDir, { recursive: true });
    assert.equal(spawnSync('git', ['init', '-b', 'main', gitDir], { encoding: 'utf8' }).status, 0);
    const noDockerRes = spawnSync(DEPLOY_SCRIPT, [], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: gitDir,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_HOST: 'unix:///nonexistent-runtracker-test/docker.sock',
        },
        encoding: 'utf8',
    });
    assert.equal(noDockerRes.status, 0, noDockerRes.stderr);
    assert.equal(noDockerRes.stdout, '');
    assert.equal(noDockerRes.stderr, '');
});

test('mac-auto-deploy.sh rejects invalid branch names and respects active lock dir', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-autodeploy-lock-'));
    const gitDir = path.join(tmpDir, 'repo');
    const lockDir = path.join(tmpDir, 'active.lock');
    const dockerLog = path.join(tmpDir, 'docker.log');
    t.after(async () => {
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    await fs.mkdir(gitDir, { recursive: true });
    assert.equal(spawnSync('git', ['init', '-b', 'main', gitDir], { encoding: 'utf8' }).status, 0);

    // Invalid, empty, and option-like branch names fail closed even when docker daemon is unavailable
    const noDockerEnv = {
        ...process.env,
        RUNTRACKER_REPO_DIR: gitDir,
        RUNTRACKER_LOCK_DIR: lockDir,
        RUNTRACKER_APK_RELEASE_BASE_URL: '',
        DOCKER_HOST: 'unix:///nonexistent-runtracker-test/docker.sock',
    };
    for (const badBranch of [
        '',
        '--prune',
        '--all',
        '-foo',
        '.hidden',
        'foo.',
        'foo.lock',
        'foo/',
        'a..b',
        'a//b',
        'a@{0}',
        'a/.b',
        'a.lock/b',
        'main;rm -rf /',
    ]) {
        const res = spawnSync(DEPLOY_SCRIPT, [], {
            env: {
                ...noDockerEnv,
                RUNTRACKER_BRANCH: badBranch,
            },
            encoding: 'utf8',
        });
        assert.notEqual(res.status, 0, `Expected non-zero exit for branch ${JSON.stringify(badBranch)}`);
    }

    // Active lock directory prevents overlapping execution
    await fs.mkdir(lockDir, { recursive: true });
    await fs.writeFile(path.join(lockDir, 'pid'), `${process.pid}\n`, 'utf8');

    const wrapper = `
        docker() {
            if [ "\${1:-}" = "info" ]; then return 0; fi
            printf '%s\\n' "$*" >> "$DOCKER_STUB_LOG"
            return 0
        }
        export -f docker
        exec "$1"
    `;
    const lockedRes = spawnSync('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: gitDir,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: dockerLog,
        },
        encoding: 'utf8',
    });
    assert.equal(lockedRes.status, 0, lockedRes.stderr);
    assert.equal(lockedRes.stdout, '');
    assert.equal(
        await fs.access(lockDir).then(() => true).catch(() => false),
        true,
        'Active lock directory must remain untouched when skipped',
    );
    assert.equal(
        await fs.access(dockerLog).then(() => true).catch(() => false),
        false,
        'docker compose must not run while locked',
    );

    // PID 1 lock (owned by root / EPERM on non-root) must NOT be stolen
    await fs.writeFile(path.join(lockDir, 'pid'), '1\n', 'utf8');
    const pid1Res = spawnSync('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: gitDir,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: dockerLog,
        },
        encoding: 'utf8',
    });
    assert.equal(pid1Res.status, 0, pid1Res.stderr);
    assert.equal(await fs.readFile(path.join(lockDir, 'pid'), 'utf8'), '1\n');
    assert.equal(
        await fs.access(dockerLog).then(() => true).catch(() => false),
        false,
        'docker compose must not run when lock is held by PID 1',
    );

    // Fresh empty lock dir (missing pid file) must NOT be stolen before stale threshold
    await fs.rm(path.join(lockDir, 'pid'), { force: true });
    const freshEmptyRes = spawnSync('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: gitDir,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: dockerLog,
        },
        encoding: 'utf8',
    });
    assert.equal(freshEmptyRes.status, 0, freshEmptyRes.stderr);
    assert.equal(
        await fs.access(lockDir).then(() => true).catch(() => false),
        true,
        'Fresh empty lock directory must not be stolen prematurely',
    );
});

test('mac-auto-deploy.sh stays silent when unchanged, reclaims stale locks, pulls updates, and exports BUILD_SHA', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-autodeploy-e2e-'));
    const bareOrigin = path.join(tmpDir, 'origin.git');
    const seedWork = path.join(tmpDir, 'seed');
    const deployedWork = path.join(tmpDir, 'deployed');
    const lockDir = path.join(tmpDir, 'deploy.lock');
    const dockerLog = path.join(tmpDir, 'docker.log');
    t.after(async () => {
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    const gitEnv = {
        ...process.env,
        GIT_AUTHOR_NAME: 'Test User',
        GIT_AUTHOR_EMAIL: 'test@example.com',
        GIT_COMMITTER_NAME: 'Test User',
        GIT_COMMITTER_EMAIL: 'test@example.com',
    };

    const runGit = (args, cwd) => {
        const res = spawnSync('git', args, { cwd, env: gitEnv, encoding: 'utf8' });
        assert.equal(res.status, 0, `git ${args.join(' ')} failed: ${res.stderr}`);
        return res.stdout.trim();
    };

    runGit(['init', '--bare', '-b', 'main', bareOrigin], tmpDir);
    runGit(['clone', bareOrigin, seedWork], tmpDir);
    await fs.writeFile(path.join(seedWork, 'VERSION'), '1\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'initial commit'], seedWork);
    runGit(['push', '-u', 'origin', 'main'], seedWork);
    const oldShortSha = runGit(['rev-parse', '--short', 'HEAD'], seedWork);

    runGit(['clone', bareOrigin, deployedWork], tmpDir);

    const wrapper = `
        docker() {
            if [ "\${1:-}" = "info" ]; then return 0; fi
            printf 'BUILD_SHA=%s ARGS=%s\\n' "\${BUILD_SHA:-}" "$*" >> "$DOCKER_STUB_LOG"
            return 0
        }
        export -f docker
        exec "$1"
    `;

    // 1. Unchanged origin/main exits 0 silently without invoking docker compose
    const unchangedRes = spawnSync('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: deployedWork,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: dockerLog,
        },
        encoding: 'utf8',
    });
    assert.equal(unchangedRes.status, 0, unchangedRes.stderr);
    assert.equal(unchangedRes.stdout, '');
    assert.equal(
        await fs.access(dockerLog).then(() => true).catch(() => false),
        false,
        'docker compose must not run when HEAD == origin/main',
    );
    assert.equal(
        await fs.access(lockDir).then(() => true).catch(() => false),
        false,
        'lock dir must be cleaned up after unchanged run',
    );

    // 2. Advance origin/main and plant a stale dead-PID lock directory
    await fs.writeFile(path.join(seedWork, 'VERSION'), '2\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'second commit'], seedWork);
    runGit(['push', 'origin', 'main'], seedWork);
    const newShortSha = runGit(['rev-parse', '--short', 'HEAD'], seedWork);

    await fs.mkdir(lockDir, { recursive: true });
    await fs.writeFile(path.join(lockDir, 'pid'), `${getDeadPid()}\n`, 'utf8');

    const updateRes = spawnSync('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], {
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: deployedWork,
            RUNTRACKER_LOCK_DIR: lockDir,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: dockerLog,
        },
        encoding: 'utf8',
    });
    assert.equal(updateRes.status, 0, updateRes.stderr);
    assert.match(
        updateRes.stdout,
        new RegExp(`\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z.*${oldShortSha} -> ${newShortSha}`),
    );
    assert.match(updateRes.stdout, new RegExp(`Deployed BUILD_SHA=${newShortSha}`));
    assert.equal(runGit(['rev-parse', '--short', 'HEAD'], deployedWork), newShortSha);

    const recorded = (await fs.readFile(dockerLog, 'utf8')).trim();
    assert.equal(recorded, `BUILD_SHA=${newShortSha} ARGS=compose up -d --build --force-recreate`);
    assert.equal(
        await fs.access(lockDir).then(() => true).catch(() => false),
        false,
        'lock dir must be cleaned up after successful deploy',
    );

    // 3. Relative RUNTRACKER_LOCK_DIR & aged empty lock dir (deadlock recovery) + failed compose retry
    const callerCwd = path.join(tmpDir, 'caller-cwd');
    await fs.mkdir(callerCwd, { recursive: true });
    const relLockName = 'relative.lock';
    const relLockAbs = path.join(callerCwd, relLockName);
    await fs.mkdir(relLockAbs, { recursive: true });
    const tenMinAgo = new Date(Date.now() - 600_000);
    await fs.utimes(relLockAbs, tenMinAgo, tenMinAgo);

    await fs.writeFile(path.join(seedWork, 'VERSION'), '3\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'third commit'], seedWork);
    runGit(['push', 'origin', 'main'], seedWork);
    const thirdShortSha = runGit(['rev-parse', '--short', 'HEAD'], seedWork);

    const failFlag = path.join(tmpDir, 'fail-once');
    await fs.writeFile(failFlag, '1\n', 'utf8');
    const retryDockerLog = path.join(tmpDir, 'docker-retry.log');
    const retryWrapper = `
        docker() {
            if [ "\${1:-}" = "info" ]; then return 0; fi
            printf 'BUILD_SHA=%s ARGS=%s\\n' "\${BUILD_SHA:-}" "$*" >> "$DOCKER_STUB_LOG"
            if [ -f "$FAIL_ONCE_FLAG" ]; then
                rm -f "$FAIL_ONCE_FLAG"
                return 1
            fi
            return 0
        }
        export -f docker
        exec "$1"
    `;

    // First attempt: reclaims aged empty lock, pulls commit 3, fails in docker compose up, cleans relative lock
    const failDeployRes = spawnSync('bash', ['-c', retryWrapper, '_', DEPLOY_SCRIPT], {
        cwd: callerCwd,
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: deployedWork,
            RUNTRACKER_LOCK_DIR: relLockName,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: retryDockerLog,
            FAIL_ONCE_FLAG: failFlag,
        },
        encoding: 'utf8',
    });
    assert.notEqual(failDeployRes.status, 0, 'Expected non-zero exit when docker compose up fails');
    assert.equal(runGit(['rev-parse', '--short', 'HEAD'], deployedWork), thirdShortSha);
    assert.equal(
        await fs.access(relLockAbs).then(() => true).catch(() => false),
        false,
        'Relative lock dir must be cleaned up after cd into repo dir',
    );
    assert.equal(
        await fs.access(path.join(deployedWork, relLockName)).then(() => true).catch(() => false),
        false,
        'Relative lock dir must not be created or leaked inside repo dir',
    );
    const callerEntries = await fs.readdir(callerCwd);
    assert.deepEqual(callerEntries, [], `Expected no leftover lock/stale dirs in caller cwd, got: ${callerEntries}`);

    // Second attempt: HEAD == origin/main already, MUST retry docker compose up because previous deploy failed
    const retryDeployRes = spawnSync('bash', ['-c', retryWrapper, '_', DEPLOY_SCRIPT], {
        cwd: callerCwd,
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: deployedWork,
            RUNTRACKER_LOCK_DIR: relLockName,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: retryDockerLog,
            FAIL_ONCE_FLAG: failFlag,
        },
        encoding: 'utf8',
    });
    assert.equal(retryDeployRes.status, 0, retryDeployRes.stderr);
    assert.match(retryDeployRes.stdout, new RegExp(`Retrying main deploy: ${thirdShortSha}`));
    assert.match(retryDeployRes.stdout, new RegExp(`Deployed BUILD_SHA=${thirdShortSha}`));
    const retryLines = (await fs.readFile(retryDockerLog, 'utf8')).trim().split('\n');
    assert.equal(retryLines.length, 2);
    assert.equal(retryLines[0], `BUILD_SHA=${thirdShortSha} ARGS=compose up -d --build --force-recreate`);
    assert.equal(retryLines[1], `BUILD_SHA=${thirdShortSha} ARGS=compose up -d --build --force-recreate`);

    // Third attempt: state file now matches HEAD == origin/main -> silent exit 0 without re-running compose
    const steadyRes = spawnSync('bash', ['-c', retryWrapper, '_', DEPLOY_SCRIPT], {
        cwd: callerCwd,
        env: {
            ...process.env,
            RUNTRACKER_REPO_DIR: deployedWork,
            RUNTRACKER_LOCK_DIR: relLockName,
            RUNTRACKER_APK_RELEASE_BASE_URL: '',
            DOCKER_STUB_LOG: retryDockerLog,
            FAIL_ONCE_FLAG: failFlag,
        },
        encoding: 'utf8',
    });
    assert.equal(steadyRes.status, 0, steadyRes.stderr);
    assert.equal(steadyRes.stdout, '');
    assert.equal((await fs.readFile(retryDockerLog, 'utf8')).trim().split('\n').length, 2);
});

test('install-mac-autodeploy.sh generates valid escaped plist idempotently, supports --dry-run and --uninstall', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-launchd-test-'));
    const agentsDir = path.join(tmpDir, 'LaunchAgents');
    const logsDir = path.join(tmpDir, 'Logs & Notes');
    const repoDir = path.join(tmpDir, 'repo&copy');
    t.after(async () => {
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    await fs.mkdir(path.join(repoDir, 'scripts'), { recursive: true });
    await fs.copyFile(DEPLOY_SCRIPT, path.join(repoDir, 'scripts/mac-auto-deploy.sh'));
    await fs.chmod(path.join(repoDir, 'scripts/mac-auto-deploy.sh'), 0o644);

    // 1. Install with RUNTRACKER_SKIP_LAUNCHCTL=1
    const installRes = spawnSync(INSTALL_SCRIPT, [], {
        env: {
            ...process.env,
            RUNTRACKER_SKIP_LAUNCHCTL: '1',
            RUNTRACKER_LAUNCH_AGENTS_DIR: agentsDir,
            RUNTRACKER_LOGS_DIR: logsDir,
            RUNTRACKER_REPO_DIR: repoDir,
        },
        encoding: 'utf8',
    });
    assert.equal(installRes.status, 0, installRes.stderr);

    const deployStat = await fs.stat(path.join(repoDir, 'scripts/mac-auto-deploy.sh'));
    assert.ok((deployStat.mode & 0o111) !== 0, 'installer must ensure mac-auto-deploy.sh is executable');

    const plistPath = path.join(agentsDir, 'com.runtracker.autodeploy.plist');
    const plistXml = await fs.readFile(plistPath, 'utf8');
    assertCleanPlistXml(plistXml);
    assert.match(plistXml, /<key>Label<\/key>\s*<string>com\.runtracker\.autodeploy<\/string>/);
    assert.match(plistXml, /<key>RunAtLoad<\/key>\s*<true\/>/);
    assert.match(plistXml, /<key>StartInterval<\/key>\s*<integer>60<\/integer>/);
    assert.match(plistXml, /<key>StandardOutPath<\/key>\s*<string>.*Logs &amp; Notes\/runtracker-autodeploy\.log<\/string>/);
    assert.match(plistXml, /<key>StandardErrorPath<\/key>\s*<string>.*Logs &amp; Notes\/runtracker-autodeploy\.log<\/string>/);
    assert.match(plistXml, /<key>WorkingDirectory<\/key>\s*<string>.*repo&amp;copy<\/string>/);
    assert.match(plistXml, /<string>.*repo&amp;copy\/scripts\/mac-auto-deploy\.sh<\/string>/);
    assert.match(plistXml, /<key>PATH<\/key>\s*<string>\/opt\/homebrew\/bin:\/usr\/local\/bin:\/usr\/bin:\/bin:\/usr\/sbin:\/sbin<\/string>/);
    assert.match(plistXml, /<key>RUNTRACKER_REPO_DIR<\/key>\s*<string>.*repo&amp;copy<\/string>/);

    // 2. Re-running with --dry-run is idempotent
    const dryRunRes = spawnSync(INSTALL_SCRIPT, ['--dry-run'], {
        env: {
            ...process.env,
            RUNTRACKER_LAUNCH_AGENTS_DIR: agentsDir,
            RUNTRACKER_LOGS_DIR: logsDir,
            RUNTRACKER_REPO_DIR: repoDir,
        },
        encoding: 'utf8',
    });
    assert.equal(dryRunRes.status, 0, dryRunRes.stderr);
    assert.equal(await fs.readFile(plistPath, 'utf8'), plistXml);

    // 3. --uninstall removes plist cleanly and is idempotent on repeat run
    const uninstallRes = spawnSync(INSTALL_SCRIPT, ['--uninstall'], {
        env: {
            ...process.env,
            RUNTRACKER_SKIP_LAUNCHCTL: '1',
            RUNTRACKER_LAUNCH_AGENTS_DIR: agentsDir,
            RUNTRACKER_LOGS_DIR: logsDir,
        },
        encoding: 'utf8',
    });
    assert.equal(uninstallRes.status, 0, uninstallRes.stderr);
    assert.match(uninstallRes.stdout, /Uninstalled com\.runtracker\.autodeploy/);
    assert.equal(
        await fs.access(plistPath).then(() => true).catch(() => false),
        false,
        'plist must be deleted on --uninstall',
    );

    const repeatUninstallRes = spawnSync(INSTALL_SCRIPT, ['--uninstall', '--dry-run'], {
        env: {
            ...process.env,
            RUNTRACKER_LAUNCH_AGENTS_DIR: agentsDir,
            RUNTRACKER_LOGS_DIR: logsDir,
        },
        encoding: 'utf8',
    });
    assert.equal(repeatUninstallRes.status, 0, repeatUninstallRes.stderr);

    // 4. Unknown flag fails closed, --help documents --dry-run, and missing launchctl fails BEFORE writing plist
    const badArgRes = spawnSync(INSTALL_SCRIPT, ['--bogus'], { encoding: 'utf8' });
    assert.notEqual(badArgRes.status, 0);

    const helpRes = spawnSync(INSTALL_SCRIPT, ['--help'], { encoding: 'utf8' });
    assert.equal(helpRes.status, 0);
    assert.match(helpRes.stdout, /--dry-run/);
    assert.match(helpRes.stdout, /--uninstall/);

    const cleanAgentsDir = path.join(tmpDir, 'NoLaunchctlAgents');
    const noLaunchctlRes = spawnSync(INSTALL_SCRIPT, [], {
        env: {
            ...process.env,
            PATH: '/usr/bin:/bin',
            CDPATH: tmpDir,
            RUNTRACKER_SKIP_LAUNCHCTL: '0',
            RUNTRACKER_LAUNCH_AGENTS_DIR: cleanAgentsDir,
            RUNTRACKER_LOGS_DIR: logsDir,
            RUNTRACKER_REPO_DIR: repoDir,
        },
        encoding: 'utf8',
    });
    assert.notEqual(noLaunchctlRes.status, 0, 'Expected failure when launchctl is absent without --dry-run');
    assert.equal(
        await fs.access(path.join(cleanAgentsDir, 'com.runtracker.autodeploy.plist')).then(() => true).catch(() => false),
        false,
        'Must not write a stray plist when launchctl is unavailable',
    );
});

test('mac-auto-deploy.sh serializes concurrent stale-lock reclamation via .reclaim mutex with zero overlap', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-autodeploy-race-'));
    const bareOrigin = path.join(tmpDir, 'origin.git');
    const seedWork = path.join(tmpDir, 'seed');
    const deployedWork = path.join(tmpDir, 'deployed');
    const lockRoot = path.join(tmpDir, 'locks');
    const lockDir = path.join(lockRoot, 'deploy.lock');
    const reclaimDir = `${lockDir}.reclaim`;
    const inFlightDir = path.join(tmpDir, 'in-flight');
    const raceLog = path.join(tmpDir, 'race.log');
    t.after(async () => {
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    await fs.mkdir(lockRoot, { recursive: true });

    const gitEnv = {
        ...process.env,
        GIT_AUTHOR_NAME: 'Test User',
        GIT_AUTHOR_EMAIL: 'test@example.com',
        GIT_COMMITTER_NAME: 'Test User',
        GIT_COMMITTER_EMAIL: 'test@example.com',
    };
    const runGit = (args, cwd) => {
        const res = spawnSync('git', args, { cwd, env: gitEnv, encoding: 'utf8' });
        assert.equal(res.status, 0, `git ${args.join(' ')} failed: ${res.stderr}`);
        return res.stdout.trim();
    };

    runGit(['init', '--bare', '-b', 'main', bareOrigin], tmpDir);
    runGit(['clone', bareOrigin, seedWork], tmpDir);
    await fs.writeFile(path.join(seedWork, 'VERSION'), '1\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'initial commit'], seedWork);
    runGit(['push', '-u', 'origin', 'main'], seedWork);

    runGit(['clone', bareOrigin, deployedWork], tmpDir);

    await fs.writeFile(path.join(seedWork, 'VERSION'), '2\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'second commit'], seedWork);
    runGit(['push', 'origin', 'main'], seedWork);
    const newShortSha = runGit(['rev-parse', '--short', 'HEAD'], seedWork);

    const runAsync = (script, env) =>
        new Promise((resolve) => {
            const child = spawn('bash', ['-c', script, '_', DEPLOY_SCRIPT], { env });
            let stdout = '';
            let stderr = '';
            child.stdout.on('data', (chunk) => { stdout += chunk; });
            child.stderr.on('data', (chunk) => { stderr += chunk; });
            child.on('close', (code) => resolve({ code, stdout, stderr }));
        });

    const raceWrapper = `
        docker() {
            if [ "\${1:-}" = "info" ]; then return 0; fi
            printf 'ENTER %s\\n' "$$" >> "$RACE_LOG"
            if ! mkdir "$IN_FLIGHT_DIR" 2>/dev/null; then
                printf 'OVERLAP %s\\n' "$$" >> "$RACE_LOG"
            fi
            sleep 0.25
            rmdir "$IN_FLIGHT_DIR" 2>/dev/null || true
            return 0
        }
        export -f docker
        exec "$1"
    `;
    const baseEnv = {
        ...process.env,
        RUNTRACKER_REPO_DIR: deployedWork,
        RUNTRACKER_LOCK_DIR: lockDir,
        RUNTRACKER_APK_RELEASE_BASE_URL: '',
        RACE_LOG: raceLog,
        IN_FLIGHT_DIR: inFlightDir,
    };

    // 1. Fresh active .reclaim mutex blocks stealing even a stale main lock
    await fs.mkdir(lockDir, { recursive: true });
    await fs.writeFile(path.join(lockDir, 'pid'), `${getDeadPid()}\n`, 'utf8');
    await fs.mkdir(reclaimDir, { recursive: true });
    await fs.writeFile(path.join(reclaimDir, 'pid'), `${process.pid}\n`, 'utf8');

    const blockedRes = await runAsync(raceWrapper, baseEnv);
    assert.equal(blockedRes.code, 0, blockedRes.stderr);
    assert.equal(
        await fs.access(raceLog).then(() => true).catch(() => false),
        false,
        'Active .reclaim mutex must prevent reclaiming main lock',
    );

    // 2. Replace .reclaim with an aged empty mutex and spawn two concurrent deployers against the stale lock
    await fs.rm(path.join(reclaimDir, 'pid'), { force: true });
    const tenMinAgo = new Date(Date.now() - 600_000);
    await fs.utimes(reclaimDir, tenMinAgo, tenMinAgo);

    const [resA, resB] = await Promise.all([
        runAsync(raceWrapper, baseEnv),
        runAsync(raceWrapper, baseEnv),
    ]);
    assert.equal(resA.code, 0, resA.stderr);
    assert.equal(resB.code, 0, resB.stderr);

    const logLines = (await fs.readFile(raceLog, 'utf8')).trim().split('\n').filter(Boolean);
    const enters = logLines.filter((line) => line.startsWith('ENTER '));
    const overlaps = logLines.filter((line) => line.startsWith('OVERLAP '));
    assert.equal(enters.length, 1, `Expected exactly 1 docker compose entry, got: ${logLines.join(', ')}`);
    assert.equal(overlaps.length, 0, `Expected zero overlap, got: ${logLines.join(', ')}`);
    assert.equal(runGit(['rev-parse', '--short', 'HEAD'], deployedWork), newShortSha);

    const remainingLocks = await fs.readdir(lockRoot);
    assert.deepEqual(remainingLocks, [], `Expected clean lock dir with no leftover locks, got: ${remainingLocks}`);
});

test('docker-compose.yml binds web to 127.0.0.1 and passes BUILD_SHA', async () => {
    const compose = await fs.readFile(path.join(REPO_ROOT, 'docker-compose.yml'), 'utf8');
    assert.match(
        compose,
        /^\s*-\s*"127\.0\.0\.1:\$\{RUNTRACKER_PORT:-4475\}:4475"\s*$/m,
        'web service must bind strictly to 127.0.0.1 for Colima reliability',
    );
    assert.match(
        compose,
        /^\s*BUILD_SHA:\s*\$\{BUILD_SHA:-dev\}\s*$/m,
        'web service must forward BUILD_SHA environment variable defaulting to dev',
    );
});

function runDeployAsync(env, cwd = undefined) {
    const wrapper = `
        docker() {
            if [ "\${1:-}" = "info" ]; then return 0; fi
            printf 'BUILD_SHA=%s ARGS=%s\\n' "\${BUILD_SHA:-}" "$*" >> "$DOCKER_STUB_LOG"
            return 0
        }
        export -f docker
        exec "$1"
    `;
    return new Promise((resolve) => {
        const child = spawn('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], { env, cwd });
        let stdout = '';
        let stderr = '';
        child.stdout.on('data', (chunk) => { stdout += chunk; });
        child.stderr.on('data', (chunk) => { stderr += chunk; });
        child.on('close', (code) => resolve({ code, stdout, stderr }));
    });
}

test('mac-auto-deploy.sh syncs APKs atomically from release URL, skips when current, and retries cleanly on 404/transient errors', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-apk-sync-'));
    const bareOrigin = path.join(tmpDir, 'origin.git');
    const seedWork = path.join(tmpDir, 'seed');
    const deployedWork = path.join(tmpDir, 'deployed');
    const lockDir = path.join(tmpDir, 'deploy.lock');
    const dockerLog = path.join(tmpDir, 'docker.log');
    const apkStateFile = path.join(tmpDir, 'custom-apk-sha');

    const requests = [];
    let releaseState = {
        shaStatus: 200,
        shaBody: '',
        debugStatus: 200,
        debugBody: Buffer.from('PK-debug-v1'),
        releaseStatus: 200,
        releaseBody: Buffer.from('PK-release-v1'),
    };

    const server = http.createServer((req, res) => {
        requests.push(req.url);
        if (req.url === '/apk-sha.txt') {
            res.writeHead(releaseState.shaStatus, { 'Content-Type': 'text/plain; charset=utf-8' });
            res.end(releaseState.shaBody);
            return;
        }
        if (req.url === '/app-debug.apk') {
            res.writeHead(releaseState.debugStatus, { 'Content-Type': 'application/vnd.android.package-archive' });
            res.end(releaseState.debugBody);
            return;
        }
        if (req.url === '/app-release-unsigned.apk') {
            res.writeHead(releaseState.releaseStatus, { 'Content-Type': 'application/vnd.android.package-archive' });
            res.end(releaseState.releaseBody);
            return;
        }
        res.writeHead(404);
        res.end('Not found');
    });

    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const address = server.address();
    const releaseBaseUrl = `http://127.0.0.1:${address.port}`;

    t.after(async () => {
        await new Promise((resolve) => server.close(resolve));
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    const gitEnv = {
        ...process.env,
        GIT_AUTHOR_NAME: 'Test User',
        GIT_AUTHOR_EMAIL: 'test@example.com',
        GIT_COMMITTER_NAME: 'Test User',
        GIT_COMMITTER_EMAIL: 'test@example.com',
    };
    const runGit = (args, cwd) => {
        const res = spawnSync('git', args, { cwd, env: gitEnv, encoding: 'utf8' });
        assert.equal(res.status, 0, `git ${args.join(' ')} failed: ${res.stderr}`);
        return res.stdout.trim();
    };

    runGit(['init', '--bare', '-b', 'main', bareOrigin], tmpDir);
    runGit(['clone', bareOrigin, seedWork], tmpDir);
    await fs.writeFile(path.join(seedWork, 'VERSION'), '1\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'commit one'], seedWork);
    runGit(['push', '-u', 'origin', 'main'], seedWork);
    const sha1Full = runGit(['rev-parse', 'HEAD'], seedWork);
    const sha1Short = sha1Full.slice(0, 7);

    runGit(['clone', bareOrigin, deployedWork], tmpDir);

    const debugApkPath = path.join(deployedWork, 'app/build/outputs/apk/debug/app-debug.apk');
    const releaseApkPath = path.join(deployedWork, 'app/build/outputs/apk/release/app-release-unsigned.apk');
    const apkRootDir = path.join(deployedWork, 'app/build/outputs/apk');

    const baseEnv = {
        ...process.env,
        NO_PROXY: '127.0.0.1,localhost',
        RUNTRACKER_REPO_DIR: deployedWork,
        RUNTRACKER_LOCK_DIR: lockDir,
        RUNTRACKER_APK_RELEASE_BASE_URL: `${releaseBaseUrl}/`,
        RUNTRACKER_APK_STATE_FILE: apkStateFile,
        DOCKER_STUB_LOG: dockerLog,
    };

    // 0. Invalid RUNTRACKER_APK_RELEASE_BASE_URL fails closed
    for (const badUrl of ['file:///etc/passwd', '--output=/tmp/x', 'https://', 'https://example.com/a b']) {
        const badRes = await runDeployAsync({ ...baseEnv, RUNTRACKER_APK_RELEASE_BASE_URL: badUrl });
        assert.notEqual(badRes.code, 0, `Expected failure for URL ${JSON.stringify(badUrl)}`);
    }
    assert.equal(requests.length, 0);

    // 1. Missing app-debug.apk + 404 apk-sha.txt (CI not published yet) -> exits 0 silently, no files created
    releaseState.shaStatus = 404;
    releaseState.shaBody = 'Not found';
    const res404 = await runDeployAsync(baseEnv);
    assert.equal(res404.code, 0, res404.stderr);
    assert.equal(res404.stdout, '');
    assert.equal(res404.stderr, '');
    assert.deepEqual(requests, ['/apk-sha.txt']);
    assert.equal(await fs.access(debugApkPath).then(() => true).catch(() => false), false);

    // 2. Invalid apk-sha.txt payloads (HTML / space-separated / multiline) fail closed silently
    for (const badSha of ['<html>err</html>', 'abc 1234\n', `${sha1Short}\n${sha1Short}\n`, '']) {
        requests.length = 0;
        releaseState.shaStatus = 200;
        releaseState.shaBody = badSha;
        const badShaRes = await runDeployAsync(baseEnv);
        assert.equal(badShaRes.code, 0, badShaRes.stderr);
        assert.equal(badShaRes.stdout, '');
        assert.deepEqual(requests, ['/apk-sha.txt']);
        assert.equal(await fs.access(debugApkPath).then(() => true).catch(() => false), false);
    }

    // 3. Missing app-debug.apk + matching apk-sha.txt -> downloads both APKs atomically with 0644 mode
    requests.length = 0;
    releaseState.shaStatus = 200;
    releaseState.shaBody = `${sha1Short}\n`;
    const syncV1 = await runDeployAsync(baseEnv);
    assert.equal(syncV1.code, 0, syncV1.stderr);
    assert.match(syncV1.stdout, new RegExp(`Synced APKs from release \\(sha=${sha1Short}\\)`));
    assert.deepEqual(requests, ['/apk-sha.txt', '/app-debug.apk', '/app-release-unsigned.apk']);
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v1'));
    assert.deepEqual(await fs.readFile(releaseApkPath), Buffer.from('PK-release-v1'));
    assert.equal((await fs.stat(debugApkPath)).mode & 0o777, 0o644);
    assert.equal((await fs.stat(releaseApkPath)).mode & 0o777, 0o644);
    assert.equal((await fs.readFile(apkStateFile, 'utf8')).trim(), sha1Short);
    assert.deepEqual(await fs.readdir(path.dirname(debugApkPath)), ['app-debug.apk']);
    assert.deepEqual(await fs.readdir(path.dirname(releaseApkPath)), ['app-release-unsigned.apk']);

    const scanned = await scanApks(apkRootDir);
    assert.deepEqual(
        scanned.map((a) => a.id),
        ['app-debug.apk', 'app-release-unsigned.apk'],
    );

    // 4. Subsequent tick with LAST_APK_SHA == HEAD and app-debug.apk present -> 0 HTTP requests, completely silent
    requests.length = 0;
    const steadyRes = await runDeployAsync(baseEnv);
    assert.equal(steadyRes.code, 0, steadyRes.stderr);
    assert.equal(steadyRes.stdout, '');
    assert.equal(steadyRes.stderr, '');
    assert.equal(requests.length, 0, `Expected 0 HTTP requests when APK is already synced, got: ${requests.join(', ')}`);

    // 5. Advance origin/main to commit 2 while CI is still building (404, then old SHA1)
    await fs.writeFile(path.join(seedWork, 'VERSION'), '2\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'commit two'], seedWork);
    runGit(['push', 'origin', 'main'], seedWork);
    const sha2Full = runGit(['rev-parse', 'HEAD'], seedWork);
    const sha2Short = sha2Full.slice(0, 7);

    requests.length = 0;
    releaseState.shaStatus = 404;
    releaseState.shaBody = 'Still building';
    const deployV2Pending = await runDeployAsync(baseEnv);
    assert.equal(deployV2Pending.code, 0, deployV2Pending.stderr);
    assert.match(deployV2Pending.stdout, new RegExp(`Deployed BUILD_SHA=${sha2Short}`));
    assert.deepEqual(requests, ['/apk-sha.txt']);
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v1'));
    assert.equal((await fs.readFile(apkStateFile, 'utf8')).trim(), sha1Short);

    // Remote still advertises older sha1 while local v1 APK exists -> do not re-download
    requests.length = 0;
    releaseState.shaStatus = 200;
    releaseState.shaBody = `${sha1Short}\n`;
    const staleRemoteRes = await runDeployAsync(baseEnv);
    assert.equal(staleRemoteRes.code, 0, staleRemoteRes.stderr);
    assert.equal(staleRemoteRes.stdout, '');
    assert.deepEqual(requests, ['/apk-sha.txt']);
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v1'));

    // 6. Remote updates to sha2, but app-debug.apk transiently fails (empty 200 then 500) -> keeps v1 & retries
    releaseState.shaBody = `  ${sha2Short.toUpperCase()}  \r\n`;
    releaseState.debugStatus = 200;
    releaseState.debugBody = Buffer.alloc(0);
    requests.length = 0;
    const emptyApkRes = await runDeployAsync(baseEnv);
    assert.equal(emptyApkRes.code, 0, emptyApkRes.stderr);
    assert.match(emptyApkRes.stdout, /Failed to download app-debug\.apk/);
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v1'));
    assert.deepEqual(await fs.readdir(path.dirname(debugApkPath)), ['app-debug.apk']);
    assert.equal((await fs.readFile(apkStateFile, 'utf8')).trim(), sha1Short);

    releaseState.debugStatus = 500;
    releaseState.debugBody = Buffer.from('error');
    const err500Res = await runDeployAsync(baseEnv);
    assert.equal(err500Res.code, 0, err500Res.stderr);
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v1'));
    assert.equal((await fs.readFile(apkStateFile, 'utf8')).trim(), sha1Short);

    // 7. Remote serves v2 debug APK (release APK 404 best-effort) -> upgrades cleanly & records sha2
    requests.length = 0;
    releaseState.debugStatus = 200;
    releaseState.debugBody = Buffer.from('PK-debug-v2');
    releaseState.releaseStatus = 404;
    releaseState.releaseBody = Buffer.from('missing');
    const syncV2 = await runDeployAsync(baseEnv);
    assert.equal(syncV2.code, 0, syncV2.stderr);
    assert.match(syncV2.stdout, new RegExp(`Synced APKs from release \\(sha=${sha2Short}\\)`));
    assert.deepEqual(requests, ['/apk-sha.txt', '/app-debug.apk', '/app-release-unsigned.apk']);
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v2'));
    assert.deepEqual(await fs.readFile(releaseApkPath), Buffer.from('PK-release-v1'));
    assert.deepEqual(await fs.readdir(path.dirname(releaseApkPath)), ['app-release-unsigned.apk']);
    assert.equal((await fs.readFile(apkStateFile, 'utf8')).trim(), sha2Short);

    // 8. Missing local APK bootstraps from older latest SHA, then upgrades once HEAD matches
    await fs.rm(debugApkPath, { force: true });
    await fs.rm(releaseApkPath, { force: true });
    await fs.rm(apkStateFile, { force: true });
    requests.length = 0;
    releaseState.shaStatus = 200;
    releaseState.shaBody = `${sha1Short}\n`;
    releaseState.debugStatus = 200;
    releaseState.debugBody = Buffer.from('PK-debug-bootstrap');
    releaseState.releaseStatus = 200;
    releaseState.releaseBody = Buffer.from('PK-release-bootstrap');
    const bootstrapRes = await runDeployAsync(baseEnv);
    assert.equal(bootstrapRes.code, 0, bootstrapRes.stderr);
    assert.match(bootstrapRes.stdout, new RegExp(`Synced APKs from release \\(sha=${sha1Short}\\)`));
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-bootstrap'));
    assert.deepEqual(await fs.readFile(releaseApkPath), Buffer.from('PK-release-bootstrap'));

    // Next tick upgrades bootstrap APK once sha2 is available
    requests.length = 0;
    releaseState.shaBody = `${sha2Short}\n`;
    releaseState.debugBody = Buffer.from('PK-debug-v2-final');
    releaseState.releaseBody = Buffer.from('PK-release-v2-final');
    const upgradeRes = await runDeployAsync(baseEnv);
    assert.equal(upgradeRes.code, 0, upgradeRes.stderr);
    assert.match(upgradeRes.stdout, new RegExp(`Synced APKs from release \\(sha=${sha2Short}\\)`));
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-v2-final'));
    assert.deepEqual(await fs.readFile(releaseApkPath), Buffer.from('PK-release-v2-final'));

    // Final steady tick makes 0 HTTP requests
    requests.length = 0;
    const finalSteadyRes = await runDeployAsync(baseEnv);
    assert.equal(finalSteadyRes.code, 0, finalSteadyRes.stderr);
    assert.equal(finalSteadyRes.stdout, '');
    assert.equal(requests.length, 0);
});

test('ci.yml restricts GitHub Release APK publishing strictly to push on refs/heads/main', async () => {
    const ci = await fs.readFile(path.join(REPO_ROOT, '.github/workflows/ci.yml'), 'utf8');

    // Workflow-level permissions remain read-only so pull_request jobs never hold contents: write
    const jobsIdx = ci.indexOf('\njobs:');
    assert.ok(jobsIdx > 0, 'Expected jobs: section in ci.yml');
    const header = ci.slice(0, jobsIdx);
    assert.match(header, /^permissions:\s*\n\s+contents:\s*read\s*$/m);
    assert.equal(/contents:\s*write/.test(header), false, 'Top-level workflow permissions must not grant contents: write');

    const publishIdx = ci.indexOf('\n  publish-apks:');
    assert.ok(publishIdx > jobsIdx, 'Expected publish-apks job in ci.yml');
    const buildJob = ci.slice(jobsIdx, publishIdx);
    const publishJob = ci.slice(publishIdx);

    // build-and-test must never run gh release commands or hold contents: write
    assert.equal(/gh\s+release\b/.test(buildJob), false, 'build-and-test must not invoke gh release');
    assert.equal(/contents:\s*write/.test(buildJob), false, 'build-and-test must not grant contents: write');
    assert.match(buildJob, /printf '%s\\n' "\$\{GITHUB_SHA::7\}" > release-assets\/apk-sha\.txt/);
    assert.match(
        buildJob,
        /Stage APK release assets[\s\S]*if:\s*github\.event_name == 'push' && github\.ref == 'refs\/heads\/main'/,
    );
    assert.match(
        buildJob,
        /Upload APK release artifact[\s\S]*if:\s*github\.event_name == 'push' && github\.ref == 'refs\/heads\/main'/,
    );

    // publish-apks must gate strictly on push to refs/heads/main and upload APKs before apk-sha.txt
    assert.match(publishJob, /^\s+needs:\s*build-and-test\s*$/m);
    assert.match(
        publishJob,
        /^\s+if:\s*github\.event_name == 'push' && github\.ref == 'refs\/heads\/main'\s*$/m,
    );
    assert.match(publishJob, /^\s+permissions:\s*\n\s+contents:\s*write\s*$/m);
    assert.match(publishJob, /GH_TOKEN:\s*\$\{\{\s*github\.token\s*\}\}/);
    assert.match(publishJob, /gh release view latest/);
    assert.match(publishJob, /gh release create latest/);

    const apkUploadIdx = publishJob.indexOf('release-assets/app-debug.apk');
    const releaseApkUploadIdx = publishJob.indexOf('release-assets/app-release-unsigned.apk');
    const shaUploadIdx = publishJob.indexOf('release-assets/apk-sha.txt');
    assert.ok(apkUploadIdx > 0 && releaseApkUploadIdx > 0 && shaUploadIdx > 0);
    assert.ok(
        apkUploadIdx < shaUploadIdx && releaseApkUploadIdx < shaUploadIdx,
        'APKs must be uploaded before apk-sha.txt so pollers never observe a new SHA with stale APKs',
    );
});

test('mac-auto-deploy.sh fails closed on chmod/mv/directory errors without poisoning APK state or leaking temp files', async (t) => {
    const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'runtracker-apk-mv-fail-'));
    const bareOrigin = path.join(tmpDir, 'origin.git');
    const seedWork = path.join(tmpDir, 'seed');
    const deployedWork = path.join(tmpDir, 'deployed');
    const lockDir = path.join(tmpDir, 'deploy.lock');
    const dockerLog = path.join(tmpDir, 'docker.log');
    const apkStateFile = path.join(tmpDir, 'apk-sha');

    const server = http.createServer((req, res) => {
        if (req.url === '/apk-sha.txt') {
            res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' });
            res.end(`${sha1Short}\n`);
            return;
        }
        if (req.url === '/app-debug.apk') {
            res.writeHead(200, { 'Content-Type': 'application/vnd.android.package-archive' });
            res.end(Buffer.from('PK-debug-retry-ok'));
            return;
        }
        if (req.url === '/app-release-unsigned.apk') {
            res.writeHead(200, { 'Content-Type': 'application/vnd.android.package-archive' });
            res.end(Buffer.from('PK-release-retry-ok'));
            return;
        }
        res.writeHead(404);
        res.end();
    });

    const gitEnv = {
        ...process.env,
        GIT_AUTHOR_NAME: 'Test User',
        GIT_AUTHOR_EMAIL: 'test@example.com',
        GIT_COMMITTER_NAME: 'Test User',
        GIT_COMMITTER_EMAIL: 'test@example.com',
    };
    const runGit = (args, cwd) => {
        const res = spawnSync('git', args, { cwd, env: gitEnv, encoding: 'utf8' });
        assert.equal(res.status, 0, `git ${args.join(' ')} failed: ${res.stderr}`);
        return res.stdout.trim();
    };

    runGit(['init', '--bare', '-b', 'main', bareOrigin], tmpDir);
    runGit(['clone', bareOrigin, seedWork], tmpDir);
    await fs.writeFile(path.join(seedWork, 'VERSION'), '1\n', 'utf8');
    runGit(['add', 'VERSION'], seedWork);
    runGit(['commit', '-m', 'initial commit'], seedWork);
    runGit(['push', '-u', 'origin', 'main'], seedWork);
    const sha1Short = runGit(['rev-parse', 'HEAD'], seedWork).slice(0, 7);
    runGit(['clone', bareOrigin, deployedWork], tmpDir);

    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const releaseBaseUrl = `http://127.0.0.1:${server.address().port}`;
    t.after(async () => {
        await new Promise((resolve) => server.close(resolve));
        await fs.rm(tmpDir, { recursive: true, force: true });
    });

    // Verify curl calls restrict protocols and redirects strictly to http/https
    const scriptText = await fs.readFile(DEPLOY_SCRIPT, 'utf8');
    const curlCalls = scriptText.match(/curl\s+-fsSL[^\n]+/g) || [];
    assert.equal(curlCalls.length, 2, `Expected 2 curl calls in mac-auto-deploy.sh, found ${curlCalls.length}`);
    for (const call of curlCalls) {
        assert.ok(call.includes("--proto '=http,https'"), `Missing --proto guard in: ${call}`);
        assert.ok(call.includes("--proto-redir '=http,https'"), `Missing --proto-redir guard in: ${call}`);
    }

    const debugDir = path.join(deployedWork, 'app/build/outputs/apk/debug');
    const debugApkPath = path.join(debugDir, 'app-debug.apk');
    const releaseApkPath = path.join(deployedWork, 'app/build/outputs/apk/release/app-release-unsigned.apk');
    const baseEnv = {
        ...process.env,
        NO_PROXY: '127.0.0.1,localhost',
        RUNTRACKER_REPO_DIR: deployedWork,
        RUNTRACKER_LOCK_DIR: lockDir,
        RUNTRACKER_APK_RELEASE_BASE_URL: releaseBaseUrl,
        RUNTRACKER_APK_STATE_FILE: apkStateFile,
        DOCKER_STUB_LOG: dockerLog,
    };

    const runWithStubs = (extraWrapper, env) => {
        const wrapper = `
            docker() {
                if [ "\${1:-}" = "info" ]; then return 0; fi
                return 0
            }
            export -f docker
            ${extraWrapper}
            exec "$1"
        `;
        return new Promise((resolve) => {
            const child = spawn('bash', ['-c', wrapper, '_', DEPLOY_SCRIPT], { env });
            let stdout = '';
            let stderr = '';
            child.stdout.on('data', (chunk) => { stdout += chunk; });
            child.stderr.on('data', (chunk) => { stderr += chunk; });
            child.on('close', (code) => resolve({ code, stdout, stderr }));
        });
    };

    // 1. Failing mv on app-debug.apk must NOT write APK_STATE_FILE, must clean temp files, and must retry cleanly
    const mvFailRes = await runWithStubs(`
        mv() {
            case "$*" in
                *"/app-debug.apk"*) return 1 ;;
            esac
            command mv "$@"
        }
        export -f mv
    `, baseEnv);
    assert.equal(mvFailRes.code, 0, mvFailRes.stderr);
    assert.match(mvFailRes.stdout, /Failed to download app-debug\.apk/);
    assert.equal(await fs.access(apkStateFile).then(() => true).catch(() => false), false);
    assert.equal(await fs.access(debugApkPath).then(() => true).catch(() => false), false);
    assert.deepEqual(await fs.readdir(debugDir), []);

    // 2. Failing chmod on app-debug.apk temp file must NOT write APK_STATE_FILE or leak temp files
    const chmodFailRes = await runWithStubs(`
        chmod() {
            case "$*" in
                *".app-debug.apk."*) return 1 ;;
            esac
            command chmod "$@"
        }
        export -f chmod
    `, baseEnv);
    assert.equal(chmodFailRes.code, 0, chmodFailRes.stderr);
    assert.match(chmodFailRes.stdout, /Failed to download app-debug\.apk/);
    assert.equal(await fs.access(apkStateFile).then(() => true).catch(() => false), false);
    assert.deepEqual(await fs.readdir(debugDir), []);

    // 3. Directory at app-debug.apk destination must fail closed without moving temp file inside it
    await fs.mkdir(debugApkPath, { recursive: true });
    const dirDestRes = await runWithStubs('', baseEnv);
    assert.equal(dirDestRes.code, 0, dirDestRes.stderr);
    assert.match(dirDestRes.stdout, /Failed to download app-debug\.apk/);
    assert.equal(await fs.access(apkStateFile).then(() => true).catch(() => false), false);
    assert.deepEqual(await fs.readdir(debugApkPath), []);
    await fs.rmdir(debugApkPath);

    // 4. Failing write_apk_state_sha (directory at APK_STATE_FILE) must NOT log Synced APKs or leak temp files
    const stateDirPath = path.join(tmpDir, 'state-is-dir');
    await fs.mkdir(stateDirPath, { recursive: true });
    const stateFailRes = await runWithStubs('', { ...baseEnv, RUNTRACKER_APK_STATE_FILE: stateDirPath });
    assert.equal(stateFailRes.code, 0, stateFailRes.stderr);
    assert.match(stateFailRes.stdout, /Failed to persist APK state/);
    assert.equal(stateFailRes.stdout.includes('Synced APKs from release'), false);
    assert.deepEqual(await fs.readdir(stateDirPath), []);

    // 5. Next clean tick retries and succeeds atomically
    await fs.rm(debugApkPath, { force: true });
    await fs.rm(releaseApkPath, { force: true });
    const retryOkRes = await runWithStubs('', baseEnv);
    assert.equal(retryOkRes.code, 0, retryOkRes.stderr);
    assert.match(retryOkRes.stdout, new RegExp(`Synced APKs from release \\(sha=${sha1Short}\\)`));
    assert.deepEqual(await fs.readFile(debugApkPath), Buffer.from('PK-debug-retry-ok'));
    assert.deepEqual(await fs.readFile(releaseApkPath), Buffer.from('PK-release-retry-ok'));
    assert.equal((await fs.readFile(apkStateFile, 'utf8')).trim(), sha1Short);
    assert.deepEqual(await fs.readdir(debugDir), ['app-debug.apk']);
});
