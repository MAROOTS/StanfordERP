import { useState } from 'react';
import { Link, Navigate, useLocation } from 'react-router-dom';
import AuthLayout from '@/components/AuthLayout.jsx';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { ApiError } from '@/services/apiClient.js';
import { describeError } from '@/utils/errors.js';

export default function LoginPage() {
    const { status, login } = useAuth();
    const location = useLocation();
    const [email, setEmail] = useState(location.state?.email ?? '');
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
        <AuthLayout>
            <form onSubmit={onSubmit} className="grid gap-5">
                <div>
                    <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Welcome back</h1>
                    <p className="mt-1 text-sm text-slate-500">Sign in to your organization to continue.</p>
                </div>
                <TextField label="Email" type="email" autoComplete="username" required value={email}
                           onChange={(e) => setEmail(e.target.value)} placeholder="you@company.com" />
                <TextField label="Password" type="password" autoComplete="current-password" required value={password}
                           onChange={(e) => setPassword(e.target.value)} />
                <ErrorText>{error}</ErrorText>
                <Button type="submit" loading={busy} block>{busy ? 'Signing in…' : 'Sign in'}</Button>
                <Link to="/forgot-password" className="text-center text-sm font-medium text-indigo-600 hover:text-indigo-500">
                    Forgot your password?
                </Link>
            </form>
        </AuthLayout>
    );
}