import { tokenStore } from '@/services/tokenStore.js';

export class ApiError extends Error {
    constructor(status, body) {
        super(body?.error || `HTTP ${status}`);
        this.name = 'ApiError';
        this.status = status;
        this.body = body;
        this.code = body?.error ?? null;
    }
}

let onAuthLost = () => {};
export function setAuthLostHandler(handler) {
    onAuthLost = handler;
}

async function readBody(res) {
    if (res.status === 204) return null;
    const text = await res.text();
    if (!text) return null;
    try {
        return JSON.parse(text);
    } catch {
        return null;
    }
}

// Refresh tokens ROTATE and a replayed one revokes the whole session on the server.
// So there must never be two refresh calls in flight: everyone shares this one promise.
let refreshInFlight = null;

export function refreshSession() {
    if (!refreshInFlight) {
        refreshInFlight = doRefresh().finally(() => {
            refreshInFlight = null;
        });
    }
    return refreshInFlight;
}

async function doRefresh() {
    const refreshToken = tokenStore.getRefresh();
    if (!refreshToken) return false;

    const res = await fetch('/api/v1/auth/refresh', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken }),
    }); // a network failure rejects: the session is kept so the user can retry

    if (res.status === 401 || res.status === 400) {
        tokenStore.clear();
        return false;
    }
    if (!res.ok) throw new ApiError(res.status, await readBody(res));

    const data = await res.json();
    tokenStore.setAccess(data.accessToken);
    tokenStore.setRefresh(data.refreshToken);
    return true;
}

export async function api(path, { method = 'GET', body, auth = true, tenant = true } = {}) {
    const send = () => {
        const headers = {};
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        const access = tokenStore.getAccess();
        if (auth && access) headers.Authorization = `Bearer ${access}`;
        const tenantId = tokenStore.getTenant();
        if (tenant && tenantId) headers['X-Tenant-Id'] = tenantId;
        return fetch(`/api/v1${path}`, {
            method,
            headers,
            body: body !== undefined ? JSON.stringify(body) : undefined,
        });
    };

    let res = await send();

    if (res.status === 401 && auth) {
        const refreshed = await refreshSession();
        if (refreshed) res = await send();
        if (!refreshed || res.status === 401) {
            tokenStore.clear();
            onAuthLost();
            throw new ApiError(401, { error: 'session_expired' });
        }
    }

    const data = await readBody(res);
    if (!res.ok) throw new ApiError(res.status, data);
    return data;
}