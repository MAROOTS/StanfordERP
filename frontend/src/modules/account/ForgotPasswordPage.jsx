import { useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowLeft, MailCheck } from 'lucide-react';
import AuthLayout from '@/components/AuthLayout.jsx';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField from '@/components/TextField.jsx';
import { requestPasswordReset } from '@/modules/account/accountApi.js';
import { describeError } from '@/utils/errors.js';

export default function ForgotPasswordPage() {
    const [email, setEmail] = useState('');
    const [busy, setBusy] = useState(false);
    const [sent, setSent] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setError(null);
        setBusy(true);
        try {
            await requestPasswordReset(email.trim());
            setSent(true);
        } catch (err) {
            setError(describeError(err));
        } finally {
            setBusy(false);
        }
    }

    return (
        <AuthLayout>
            {sent ? (
                <div className="grid gap-4">
          <span className="grid size-12 place-items-center rounded-full bg-emerald-50 text-emerald-600">
            <MailCheck size={24} aria-hidden="true" />
          </span>
                    <h1 className="text-2xl font-semibold tracking-tight">Check your inbox</h1>
                    <p className="text-sm text-slate-600">
                        If an account exists for <strong>{email.trim()}</strong>, we have sent a link to choose a new password.
                        It works once and expires in an hour.
                    </p>
                    <Link to="/login" className="inline-flex items-center gap-1.5 text-sm font-medium text-indigo-600 hover:text-indigo-500">
                        <ArrowLeft size={14} aria-hidden="true" /> Back to sign in
                    </Link>
                </div>
            ) : (
                <form onSubmit={onSubmit} className="grid gap-5">
                    <div>
                        <h1 className="text-2xl font-semibold tracking-tight">Reset your password</h1>
                        <p className="mt-1 text-sm text-slate-500">Enter your email and we will send you a reset link.</p>
                    </div>
                    <TextField label="Email" type="email" autoComplete="username" required value={email}
                               onChange={(e) => setEmail(e.target.value)} placeholder="you@company.com" />
                    <ErrorText>{error}</ErrorText>
                    <Button type="submit" loading={busy} block>Send reset link</Button>
                    <Link to="/login" className="inline-flex items-center justify-center gap-1.5 text-sm font-medium text-slate-600 hover:text-slate-900">
                        <ArrowLeft size={14} aria-hidden="true" /> Back to sign in
                    </Link>
                </form>
            )}
        </AuthLayout>
    );
}