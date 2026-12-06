import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, api, setAuthLostHandler } from '@/services/apiClient.js';
import { tokenStore } from '@/services/tokenStore.js';

function json(status, body) {
    return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

beforeEach(() => {
    tokenStore.clear();
    vi.unstubAllGlobals();
    setAuthLostHandler(() => {});
});

describe('apiClient', () => {
    it('sends the bearer token and the tenant header', async () => {
        tokenStore.setAccess('tok');
        tokenStore.setTenant('tenant-1');
        const fetchMock = vi.fn(async () => json(200, { ok: true }));
        vi.stubGlobal('fetch', fetchMock);

        await api('/companies');

        const [url, init] = fetchMock.mock.calls[0];
        expect(url).toBe('/api/v1/companies');
        expect(init.headers.Authorization).toBe('Bearer tok');
        expect(init.headers['X-Tenant-Id']).toBe('tenant-1');
    });

    it('refreshes ONCE for concurrent 401s, then retries both requests', async () => {
        tokenStore.setAccess('old');
        tokenStore.setRefresh('r1');
        const fetchMock = vi.fn(async (url, init) => {
            if (url === '/api/v1/auth/refresh') {
                await new Promise((r) => setTimeout(r, 10));
                return json(200, { accessToken: 'new', refreshToken: 'r2' });
            }
            return init.headers.Authorization === 'Bearer new' ? json(200, { ok: true }) : json(401, { error: 'x' });
        });
        vi.stubGlobal('fetch', fetchMock);

        const [a, b] = await Promise.all([api('/companies'), api('/roles')]);

        expect(a).toEqual({ ok: true });
        expect(b).toEqual({ ok: true });
        const refreshCalls = fetchMock.mock.calls.filter(([url]) => url === '/api/v1/auth/refresh');
        expect(refreshCalls).toHaveLength(1);
        expect(tokenStore.getRefresh()).toBe('r2');
    });

    it('clears the session and signals auth loss when refresh is rejected', async () => {
        tokenStore.setRefresh('dead');
        const lost = vi.fn();
        setAuthLostHandler(lost);
        vi.stubGlobal('fetch', vi.fn(async (url) =>
            url === '/api/v1/auth/refresh' ? json(401, { error: 'invalid_token' }) : json(401, {})));

        await expect(api('/companies')).rejects.toBeInstanceOf(ApiError);
        expect(lost).toHaveBeenCalledTimes(1);
        expect(tokenStore.getRefresh()).toBeNull();
    });

    it('does not try to refresh when the call is unauthenticated (login)', async () => {
        const fetchMock = vi.fn(async () => json(401, { error: 'invalid_credentials' }));
        vi.stubGlobal('fetch', fetchMock);

        await expect(api('/auth/login', { method: 'POST', body: {}, auth: false, tenant: false }))
            .rejects.toMatchObject({ status: 401, code: 'invalid_credentials' });
        expect(fetchMock).toHaveBeenCalledTimes(1);
    });
});