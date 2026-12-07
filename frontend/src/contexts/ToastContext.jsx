import { createContext, useCallback, useMemo, useRef, useState } from 'react';
import { CheckCircle2, XCircle } from 'lucide-react';

export const ToastContext = createContext(null);

export function ToastProvider({ children }) {
    const [toasts, setToasts] = useState([]);
    const nextId = useRef(0);

    const push = useCallback((kind, message) => {
        const id = nextId.current++;
        setToasts((list) => [...list, { id, kind, message }]);
        setTimeout(() => setToasts((list) => list.filter((t) => t.id !== id)), 4500);
    }, []);

    const value = useMemo(
        () => ({ success: (message) => push('success', message), error: (message) => push('error', message) }),
        [push],
    );

    return (
        <ToastContext.Provider value={value}>
            {children}
            <div className="pointer-events-none fixed bottom-4 right-4 z-[60] grid gap-2" aria-live="polite">
                {toasts.map((t) => (
                    <div key={t.id} className="pointer-events-auto flex items-center gap-2 rounded-xl bg-slate-900 px-4 py-3 text-sm text-white shadow-xl">
                        {t.kind === 'success'
                            ? <CheckCircle2 size={18} className="text-emerald-400" aria-hidden="true" />
                            : <XCircle size={18} className="text-rose-400" aria-hidden="true" />}
                        {t.message}
                    </div>
                ))}
            </div>
        </ToastContext.Provider>
    );
}