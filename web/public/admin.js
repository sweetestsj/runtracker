const SESSION_TOKEN_KEY = 'runtracker_admin_token';

let loadGen = 0;
let pendingAction = null;
let isMutating = false;

const authFormEl = document.getElementById('admin-auth-form');
const tokenInputEl = document.getElementById('admin-token-input');
const unlockBtnEl = document.getElementById('admin-unlock-btn');
const lockBtnEl = document.getElementById('admin-lock-btn');
const statusEl = document.getElementById('admin-status');
const errorEl = document.getElementById('admin-error');
const successEl = document.getElementById('admin-success');
const confirmCardEl = document.getElementById('confirm-card');
const confirmMessageEl = document.getElementById('confirm-message');
const confirmDeleteBtnEl = document.getElementById('confirm-delete-btn');
const confirmCancelBtnEl = document.getElementById('confirm-cancel-btn');
const personnelSectionEl = document.getElementById('personnel-section');
const personnelListEl = document.getElementById('personnel-list');
const personnelEmptyEl = document.getElementById('personnel-empty');
const refreshBtnEl = document.getElementById('refresh-personnel-btn');

function getToken() {
    try {
        return (sessionStorage.getItem(SESSION_TOKEN_KEY) || '').trim();
    } catch {
        return '';
    }
}

function saveToken(token) {
    try {
        sessionStorage.setItem(SESSION_TOKEN_KEY, token);
    } catch {
        // Ignore storage restrictions
    }
}

function clearToken() {
    try {
        sessionStorage.removeItem(SESSION_TOKEN_KEY);
    } catch {
        // Ignore storage restrictions
    }
}

function formatFileSize(bytes) {
    if (typeof bytes !== 'number' || !Number.isFinite(bytes) || bytes < 0) return '--';
    if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
    return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function formatDateIso(iso) {
    if (!iso) return 'Unknown date';
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return 'Unknown date';
    return d.toLocaleString();
}

function showError(msg) {
    successEl.classList.add('hidden');
    errorEl.textContent = msg;
    errorEl.classList.remove('hidden');
}

function showSuccess(msg) {
    errorEl.classList.add('hidden');
    successEl.textContent = msg;
    successEl.classList.remove('hidden');
}

function clearBanners() {
    errorEl.classList.add('hidden');
    successEl.classList.add('hidden');
}

function hideConfirm() {
    pendingAction = null;
    confirmCardEl.classList.add('hidden');
}

function openConfirm(message, action) {
    pendingAction = action;
    confirmMessageEl.textContent = message;
    confirmCardEl.classList.remove('hidden');
}

function renderLockedState(message) {
    hideConfirm();
    personnelSectionEl.classList.add('hidden');
    personnelListEl.replaceChildren();
    lockBtnEl.classList.add('hidden');
    unlockBtnEl.classList.remove('hidden');
    tokenInputEl.disabled = false;
    statusEl.textContent = message || 'Locked — enter your admin token to view and manage personnel.';
}

function renderPersonnel(personnel) {
    personnelSectionEl.classList.remove('hidden');
    lockBtnEl.classList.remove('hidden');
    unlockBtnEl.classList.add('hidden');
    tokenInputEl.disabled = true;
    personnelListEl.replaceChildren();

    if (!Array.isArray(personnel) || personnel.length === 0) {
        statusEl.textContent = 'Unlocked — 0 personnel currently stored.';
        personnelEmptyEl.classList.remove('hidden');
        return;
    }

    personnelEmptyEl.classList.add('hidden');
    const totalPacks = personnel.reduce((sum, person) => sum + (person.packCount || 0), 0);
    statusEl.textContent = `Unlocked — ${personnel.length} ${personnel.length === 1 ? 'person' : 'people'}, ${totalPacks} voice pack${totalPacks === 1 ? '' : 's'}.`;

    for (const person of personnel) {
        const card = document.createElement('article');
        card.className = 'person-card';

        const header = document.createElement('div');
        header.className = 'section-header';

        const headingGroup = document.createElement('div');
        const nameEl = document.createElement('h3');
        nameEl.className = 'person-name';
        nameEl.textContent = person.personName || person.personId;

        const metaEl = document.createElement('p');
        metaEl.className = 'apk-meta';
        metaEl.textContent = `ID: ${person.personId} • ${person.packCount} voice${person.packCount === 1 ? '' : 's'}`;

        headingGroup.append(nameEl, metaEl);

        const removePersonBtn = document.createElement('button');
        removePersonBtn.type = 'button';
        removePersonBtn.className = 'btn-danger';
        removePersonBtn.textContent = 'Remove Person & All Voices';
        removePersonBtn.addEventListener('click', () => {
            openConfirm(
                `Permanently remove "${person.personName}" (${person.personId}) and delete ALL ${person.packCount} voice pack(s), metadata, and any tracked samples?`,
                async () => {
                    await executeDelete(
                        `./api/admin/personnel/${encodeURIComponent(person.personId)}`,
                        `Removed "${person.personName}" and all associated voice packs.`,
                    );
                },
            );
        });

        header.append(headingGroup, removePersonBtn);
        card.appendChild(header);

        const packsWrap = document.createElement('div');
        packsWrap.className = 'apk-list';

        for (const pack of person.packs || []) {
            const row = document.createElement('div');
            row.className = 'apk-item';

            const info = document.createElement('div');
            const titleEl = document.createElement('div');
            titleEl.className = 'apk-name';
            titleEl.textContent = pack.displayName || pack.packId;

            const detailsEl = document.createElement('p');
            detailsEl.className = 'apk-meta';
            detailsEl.textContent = `${pack.packId} • ${pack.clipCount || 0} clips • ${formatFileSize(pack.sizeBytes)} • ${formatDateIso(pack.createdAtIso)}`;

            info.append(titleEl, detailsEl);

            const delBtn = document.createElement('button');
            delBtn.type = 'button';
            delBtn.className = 'btn-danger-outline';
            delBtn.textContent = 'Delete Voice';
            delBtn.addEventListener('click', () => {
                openConfirm(
                    `Permanently delete voice pack "${pack.displayName}" (${pack.packId}) belonging to ${person.personName}?`,
                    async () => {
                        await executeDelete(
                            `./api/admin/voice-packs/${encodeURIComponent(pack.packId)}`,
                            `Deleted voice pack "${pack.displayName}".`,
                        );
                    },
                );
            });

            row.append(info, delBtn);
            packsWrap.appendChild(row);
        }

        card.appendChild(packsWrap);
        personnelListEl.appendChild(card);
    }
}

async function loadPersonnel() {
    const token = getToken();
    if (!token) {
        renderLockedState();
        return;
    }

    const gen = ++loadGen;
    statusEl.textContent = 'Loading personnel and voice packs...';
    try {
        const resp = await fetch('./api/admin/personnel', {
            cache: 'no-store',
            headers: { 'X-Admin-Token': token },
        });
        if (gen !== loadGen) return;
        const body = await resp.json().catch(() => ({}));
        if (gen !== loadGen) return;

        if (!resp.ok) {
            if (resp.status === 401 || resp.status === 403) {
                if (resp.status === 401) clearToken();
                renderLockedState(resp.status === 403 ? 'Server admin mode disabled.' : 'Invalid admin token.');
            }
            showError(body.error || `Request failed (HTTP ${resp.status})`);
            return;
        }

        renderPersonnel(body.personnel || []);
    } catch {
        if (gen !== loadGen) return;
        showError('Unable to reach server.');
    }
}

async function executeDelete(url, successMessage) {
    const token = getToken();
    if (!token || isMutating) return;
    isMutating = true;
    confirmDeleteBtnEl.disabled = true;
    clearBanners();
    try {
        const resp = await fetch(url, {
            method: 'DELETE',
            headers: { 'X-Admin-Token': token },
        });
        const body = await resp.json().catch(() => ({}));
        if (!resp.ok) {
            showError(body.error || `Delete failed (HTTP ${resp.status})`);
            return;
        }
        hideConfirm();
        showSuccess(successMessage);
        await loadPersonnel();
    } catch {
        showError('Network error while deleting.');
    } finally {
        isMutating = false;
        confirmDeleteBtnEl.disabled = false;
    }
}

authFormEl.addEventListener('submit', (ev) => {
    ev.preventDefault();
    clearBanners();
    const entered = tokenInputEl.value.trim();
    if (!entered) {
        showError('Enter your admin token first.');
        return;
    }
    saveToken(entered);
    tokenInputEl.value = '';
    loadPersonnel();
});

lockBtnEl.addEventListener('click', () => {
    loadGen++;
    clearToken();
    tokenInputEl.value = '';
    clearBanners();
    renderLockedState();
});

refreshBtnEl.addEventListener('click', () => {
    clearBanners();
    loadPersonnel();
});

confirmCancelBtnEl.addEventListener('click', () => hideConfirm());
confirmDeleteBtnEl.addEventListener('click', () => {
    const action = pendingAction;
    if (action) action();
});

if (getToken()) {
    loadPersonnel();
} else {
    renderLockedState();
}
