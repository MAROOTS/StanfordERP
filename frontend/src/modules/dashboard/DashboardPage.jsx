import Card from '@/components/Card.jsx';
import { useAuth } from '@/hooks/useAuth.js';

export default function DashboardPage() {
    const { user, memberships, tenantId, permissions } = useAuth();
    const tenant = memberships.find((m) => m.tenantId === tenantId);
    return (
        <Card>
            <h2 className="mb-2 text-xl font-semibold">Welcome, {user.displayName}</h2>
            <p>You are working in <strong>{tenant?.tenantName}</strong>.</p>
            <p className="mt-1 text-sm text-slate-500">
                You hold {permissions.length} permission{permissions.length === 1 ? '' : 's'} in this organization.
            </p>
        </Card>
    );
}