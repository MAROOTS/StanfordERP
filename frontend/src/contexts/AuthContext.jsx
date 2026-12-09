import { createContext, useCallback, useEffect, useMemo, useState } from 'react';
import { api, refreshSession, setAuthLostHandler } from '@/services/apiClient.js';
import { tokenStore } from '@/services/tokenStore.js';

export const AuthContext = createContext(null);

const ANONYMOUS = { status: 'anonymous', user: null, memberships: [], tenantId: null, permissions: [] };

async function loadPermissions() {
    const data = await api('/me/permissions');
    return data.permissions;
}

// Builds the full session state from the server. Tenant choice: remembered one, else the only one, else none.
async function loadSession() {
    const me = await api('/auth/me', { tenant: false });
    const stored = tokenStore.getTenant();
    let tenantId = null;
    if (me.memberships.some((m) => m.tenantId === stored)) tenantId = stored;
    else if (me.memberships.length === 1) tenantId = me.memberships[0].tenantId;
    tokenStore.setTenant(tenantId);

    const permissions = tenantId ? await loadPermissions() : [];
    const platform = await api('/platform/status', { tenant: false });
    return {
        status: 'authenticated',
        user: { id: me.id, email: me.email, displayName: me.displayName, platformOperator: platform.operator },
        memberships: me.memberships,
        tenantId,
        permissions,
    };
}

export function AuthProvider({ children }) {
    const [state, setState] = useState({ ...ANONYMOUS, status: 'loading' });

    useEffect(() => {
        setAuthLostHandler(() => setState(ANONYMOUS));
        let cancelled = false;
        (async () => {
            try {
                if (!tokenStore.getRefresh() || !(await refreshSession())) {
                    if (!cancelled) setState(ANONYMOUS);
                    return;
                }
                const next = await loadSession();
                if (!cancelled) setState(next);
            } catch {
                if (!cancelled) setState(ANONYMOUS);
            }
        })();
        return () => {
            cancelled = true;
        };
    }, []);

    const login = useCallback(async (email, password) => {
        const data = await api('/auth/login', { method: 'POST', body: { email, password }, auth: false, tenant: false });
        tokenStore.setAccess(data.accessToken);
        tokenStore.setRefresh(data.refreshToken);
        setState(await loadSession());
    }, []);

    const logout = useCallback(async () => {
        const refreshToken = tokenStore.getRefresh();
        try {
            if (refreshToken) {
                await api('/auth/logout', { method: 'POST', body: { refreshToken }, auth: false, tenant: false });
            }
        } catch {
            // the local session is cleared regardless
        } finally {
            tokenStore.clear();
            setState(ANONYMOUS);
        }
    }, []);

    const selectTenant = useCallback(async (tenantId) => {
        tokenStore.setTenant(tenantId);
        try {
            const permissions = await loadPermissions();
            setState((s) => ({ ...s, tenantId, permissions }));
        } catch (err) {
            tokenStore.setTenant(null);
            setState((s) => ({ ...s, tenantId: null, permissions: [] }));
            throw err;
        }
    }, []);

    const value = useMemo(
        () => ({
            ...state,
            login,
            logout,
            selectTenant,
            can: (code) => state.permissions.includes(code),
        }),
        [state, login, logout, selectTenant],
    );

    return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
