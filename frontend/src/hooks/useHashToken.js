import { useEffect, useState } from 'react';

// Links from emails carry their secret in the URL fragment (#token=...). Fragments are never sent to
// servers, proxies or Referer headers. We read it once, then remove it from the address bar.
export function useHashToken() {
    const [token] = useState(() => new URLSearchParams(window.location.hash.replace(/^#/, '')).get('token'));
    useEffect(() => {
        if (window.location.hash) {
            window.history.replaceState(null, '', window.location.pathname + window.location.search);
        }
    }, []);
    return token;
}