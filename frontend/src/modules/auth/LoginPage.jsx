import { useState } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { ApiError } from '@/services/apiClient.js';
import { describeError } from '@/utils/errors.js';

export default function LoginPage() {
    const { status, login } = useAuth();
    const location = useLocation();
    const [email, setEmail] = useState('');
    const [password, setPassword] = useState('');
    const [error, setError] = useState(null);
    const [busy, setBusy] = useState(false);

    if (status === 'authenticated') {
        return <Navigate to={location.state?.from?.pathname ?? '/'} replace />;
    }

    async function onSubmit(event) {
        event.preventDefault();
        setError(null);
        setBusy(true);
        try {
            await login(email.trim(), password);
        } catch (err) {
            setError(err instanceof ApiError && err.status === 401 ? 'Invalid email or password.' : describeError(err));
        } finally {
            setBusy(false);
        }
    }

    return (
        <div className="grid min-h-screen place-items-center p-4">
            <Card className="w-full max-w-sm">
                <form onSubmit={onSubmit} className="grid gap-4">
                    <div>
                        <h1 className="text-2xl font-bold text-brand">StanfordERP</h1>
                        <p className="text-sm text-slate-500">Sign in to your organization</p>
                    </div>
                    <TextField label="Email" type="email" autoComplete="username" required value={email}
                               onChange={(e) => setEmail(e.target.value)} />
                    <TextField label="Password" type="password" autoComplete="current-password" required value={password}
                               onChange={(e) => setPassword(e.target.value)} />
                    <ErrorText>{error}</ErrorText>
                    <Button type="submit" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</Button>
                </form>
            </Card>
        </div>
    );
}