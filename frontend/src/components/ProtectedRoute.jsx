import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '@/hooks/useAuth.js';

export default function ProtectedRoute({ requireTenant = true }) {
    const { status, tenantId } = useAuth();
    const location = useLocation();

    if (status === 'loading') {
        return <div className="grid min-h-screen place-items-center text-slate-500">Loading…</div>;
    }
    if (status === 'anonymous') return <Navigate to="/login" replace state={{ from: location }} />;
    if (requireTenant && !tenantId) return <Navigate to="/select-tenant" replace />;
    return <Outlet />;
}