import { useState } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { ChevronRight } from 'lucide-react';
import Avatar from '@/components/Avatar.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Logo from '@/components/Logo.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { describeError } from '@/utils/errors.js';

export default function TenantPickerPage() {
    const { memberships, tenantId, selectTenant, logout, user } = useAuth();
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
        <div className="grid min-h-screen place-items-center bg-gradient-to-br from-slate-50 to-indigo-50 p-4">
            <div className="w-full max-w-md">
                <div className="mb-6 flex justify-center"><Logo size={44} /></div>
                <Card className="p-6">
                    <h1 className="text-xl font-semibold tracking-tight">Choose an organization</h1>
                    <p className="mt-1 text-sm text-slate-500">You can switch at any time from the top bar.</p>
                    <div className="mt-5 grid gap-2">
                        {memberships.length === 0 && (
                            <p className="rounded-lg bg-slate-50 p-4 text-sm text-slate-600">
                                Your account is not a member of any organization yet. Ask an administrator to add you.
                            </p>
                        )}
                        {memberships.map((m) => (
                            <button
                                key={m.tenantId}
                                type="button"
                                onClick={() => choose(m.tenantId)}
                                className="group flex items-center gap-3 rounded-xl border border-slate-200 p-3 text-left transition hover:border-indigo-300 hover:bg-indigo-50/40"
                            >
                                <Avatar name={m.tenantName} size={40} />
                                <span className="flex-1 font-medium text-slate-900">{m.tenantName}</span>
                                <ChevronRight size={18} className="text-slate-400 transition group-hover:translate-x-0.5 group-hover:text-indigo-600" aria-hidden="true" />
                            </button>
                        ))}
                    </div>
                    {user.platformOperator && (
                        <Button variant="secondary" block className="mt-4" onClick={() => navigate('/platform/tenants')}>
                            Open the platform console
                        </Button>
                    )}
                    <ErrorText className="mt-4">{error}</ErrorText>
                    <Button variant="ghost" className="mt-4" onClick={logout}>Sign out</Button>
                </Card>
            </div>
        </div>
    );
}
