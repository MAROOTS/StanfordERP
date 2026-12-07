import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { LinkIcon } from 'lucide-react';
import AuthLayout from '@/components/AuthLayout.jsx';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PasswordRules from '@/components/PasswordRules.jsx';
import TextField from '@/components/TextField.jsx';
import { useHashToken } from '@/hooks/useHashToken.js';
import { useToast } from '@/hooks/useToast.js';
import { confirmPasswordReset } from '@/modules/account/accountApi.js';
import { describeError } from '@/utils/errors.js';
import { passwordIsAcceptable } from '@/utils/password.js';

export default function ResetPasswordPage() {
    const token = useHashToken();
    const navigate = useNavigate();
    const toast = useToast();
    const [password, setPassword] = useState('');
    const [confirm, setConfirm] = useState('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState(null);

    if (!token) {
        return (
            <AuthLayout>
                <div className="grid gap-4">
          <span className="grid size-12 place-items-center rounded-full bg-amber-50 text-amber-600">
            <LinkIcon size={22} aria-hidden="true" />
          </span>
                    <h1 className="text-2xl font-semibold tracking-tight">This link is not valid</h1>
                    <p className="text-sm text-slate-600">Reset links work once and expire after an hour. Request a new one to continue.</p>
                    <Link to="/forgot-password" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Request a new link</Link>
                </div>
            </AuthLayout>
        );
    }

    const mismatch = confirm !== '' && confirm !== password;
    const canSubmit = passwordIsAcceptable(password) && password === confirm;

    async function onSubmit(event) {
        event.preventDefault();
        setError(null);
        setBusy(true);
        try {
            await confirmPasswordReset({ token, password });
            toast.success('Password updated. Sign in with your new password.');
            navigate('/login', { replace: true });
        } catch (err) {
            setError(describeError(err));
        } finally {
            setBusy(false);
        }
    }

    return (
        <AuthLayout>
            <form onSubmit={onSubmit} className="grid gap-5">
                <div>
                    <h1 className="text-2xl font-semibold tracking-tight">Choose a new password</h1>
                    <p className="mt-1 text-sm text-slate-500">You will be signed out everywhere else once it is changed.</p>
                </div>
                <TextField label="New password" type="password" autoComplete="new-password" required value={password}
                           onChange={(e) => setPassword(e.target.value)} />
                <PasswordRules password={password} />
                <TextField label="Confirm password" type="password" autoComplete="new-password" required value={confirm}
                           onChange={(e) => setConfirm(e.target.value)} />
                {mismatch && <p className="text-xs text-rose-600">The two passwords do not match.</p>}
                <ErrorText>{error}</ErrorText>
                <Button type="submit" loading={busy} disabled={!canSubmit} block>Update password</Button>
            </form>
        </AuthLayout>
    );
}