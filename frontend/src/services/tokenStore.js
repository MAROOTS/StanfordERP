// The access token lives in memory only (gone on reload, never readable from storage).
// The refresh token and selected tenant live in sessionStorage: per tab, cleared when the tab closes.
// Hardening option for later: move the refresh token into an httpOnly cookie set by the API.
const REFRESH_KEY = 'stanforderp.refresh';
const TENANT_KEY = 'stanforderp.tenant';

let accessToken = null;

function read(key) {
    try {
        return sessionStorage.getItem(key);
    } catch {
        return null;
    }
}

function write(key, value) {
    try {
        if (value === null || value === undefined) sessionStorage.removeItem(key);
        else sessionStorage.setItem(key, value);
    } catch {
        // storage unavailable: the session simply will not survive a reload
    }
}

export const tokenStore = {
    getAccess: () => accessToken,
    setAccess: (token) => {
        accessToken = token;
    },
    getRefresh: () => read(REFRESH_KEY),
    setRefresh: (token) => write(REFRESH_KEY, token),
    getTenant: () => read(TENANT_KEY),
    setTenant: (id) => write(TENANT_KEY, id),
    clear() {
        accessToken = null;
        write(REFRESH_KEY, null);
        write(TENANT_KEY, null);
    },
};