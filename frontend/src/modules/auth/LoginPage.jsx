import { useState } from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { Layers, ScrollText, ShieldCheck } from 'lucide-react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Logo from '@/components/Logo.jsx';
import TextField from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { ApiError } from '@/services/apiClient.js';
import { describeError } from '@/utils/errors.js';

const FEATURES = [
    { icon: ShieldCheck, title: 'Isolated by design', text: 'Every organization lives behind database-enforced boundaries.' },
    { icon: ScrollText, title: 'Every change on record', text: 'A tamper-resistant audit trail across finance, stock and access.' },
    { icon: Layers, title: 'Grows with you', text: 'Start with the essentials and switch on modules as you need them.' },
];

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
        <div className="grid min-h-screen lg:grid-cols-[1.1fr_1fr]">
            <section className="relative hidden overflow-hidden bg-gradient-to-br from-indigo-600 via-violet-700 to-slate-950 p-12 text-white lg:flex lg:flex-col lg:justify-between">
                <div className="pointer-events-none absolute -left-24 -top-24 size-96 rounded-full bg-indigo-400/30 blur-3xl" />
                <div className="pointer-events-none absolute -bottom-32 -right-20 size-[28rem] rounded-full bg-violet-500/30 blur-3xl" />
                <div className="relative flex items-center gap-3">
                    <Logo size={40} />
                    <span className="text-xl font-semibold tracking-tight">StanfordERP</span>
                </div>
                <div className="relative max-w-md">
                    <h2 className="text-4xl font-semibold leading-tight tracking-tight">One platform for every part of your business.</h2>
                    <ul className="mt-10 space-y-6">
                        {FEATURES.map(({ icon: Icon, title, text }) => (
                            <li key={title} className="flex gap-4">
                <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-white/10 ring-1 ring-white/20">
                  <Icon size={20} aria-hidden="true" />
                </span>
                                <div>
                                    <p className="font-medium">{title}</p>
                                    <p className="text-sm text-indigo-100/80">{text}</p>
                                </div>
                            </li>
                        ))}
                    </ul>
                </div>
                <p className="relative text-xs text-indigo-100/60">Enterprise resource planning, built for trust.</p>
            </section>

            <section className="grid place-items-center p-6">
                <form onSubmit={onSubmit} className="grid w-full max-w-sm gap-5">
                    <div className="lg:hidden"><Logo size={40} /></div>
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
                </form>
            </section>
        </div>
    );
}