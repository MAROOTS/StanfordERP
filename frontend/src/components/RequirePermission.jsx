import { Lock } from 'lucide-react';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import { useAuth } from '@/hooks/useAuth.js';

export default function RequirePermission({ permission, children }) {
    const { can } = useAuth();
    if (!can(permission)) {
        return (
            <Card>
                <EmptyState
                    icon={Lock}
                    title="You do not have access to this area"
                    description="Ask an administrator of this organization to grant you the permission."
                />
            </Card>
        );
    }
    return children;
}