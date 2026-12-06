import { useState } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { describeError } from '@/utils/errors.js';

export default function TenantPickerPage() {
    const { memberships, tenantId, selectTenant, logout } = useAuth();
    const navigate = useNavigate();
    const [error, setError] = useState(null);

    if (tenantId) return <Navigate to="/" replace />;

    async function choose(id) {
        setError(null);
        try {
            await selectTenant(id);
            navigate('/', { replace: true });
        } catch (err) {
            setError(describeError(err));
        }
    }

    return (
        <div className="grid min-h-screen place-items-center p-4">
            <Card className="grid w-full max-w-sm gap-3">
                <h1 className="text-xl font-bold text-brand">Choose an organization</h1>
                {memberships.length === 0 && (
                    <p className="text-slate-600">
                        Your account is not a member of any organization yet. Ask an administrator to invite you.
                    </p>
                )}
                {memberships.map((m) => (
                    <Button key={m.tenantId} variant="secondary" block onClick={() => choose(m.tenantId)}>
                        {m.tenantName}
                    </Button>
                ))}
                <ErrorText>{error}</ErrorText>
                <Button variant="ghost" onClick={logout}>Sign out</Button>
            </Card>
        </div>
    );
}