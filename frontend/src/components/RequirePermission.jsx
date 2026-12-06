import Card from '@/components/Card.jsx';
import { useAuth } from '@/hooks/useAuth.js';

export default function RequirePermission({ permission, children }) {
    const { can } = useAuth();
    if (!can(permission)) {
        return (
            <Card>
                <h2 className="mb-1 text-lg font-semibold">Not authorised</h2>
                <p className="text-slate-600">You do not have access to this area. Ask a tenant administrator to grant it.</p>
            </Card>
        );
    }
    return children;
}