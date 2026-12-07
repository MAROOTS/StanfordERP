import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Loader2, LinkIcon } from 'lucide-react';
import AuthLayout from '@/components/AuthLayout.jsx';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PasswordRules from '@/components/PasswordRules.jsx';
import TextField from '@/components/TextField.jsx';
import { useHashToken } from '@/hooks/useHashToken.js';
import { useToast } from '@/hooks/useToast.js';
import { acceptInvitation, previewInvitation } from '@/modules/account/accountApi.js';
import { describeError } from '@/utils/errors.js';
import { passwordIsAcceptable } from '@/utils/password.js';

function InvalidLink() {
    return (
        <AuthLayout>
            <div className="grid gap-4">
        <span className="grid size-12 place-items-center rounded-full bg-amber-50 text-amber-600">
          <LinkIcon size={22} aria-hidden="true" />
        </span>
                <h1 className="text-2xl font-semibold tracking-tight">This invitation is not valid</h1>
                <p className="text-sm text-slate-600">
                    It may have expired, been withdrawn, or already been used. Ask the person who invited you to send a new one.
                </p>
                <Link to="/login" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Go to sign in</Link>
            </div>
        </AuthLayout>
    );
}

export default function AcceptInvitePage() {
    const token = useHashToken();
    const navigate = useNavigate();
    const toast = useToast();
    const [invite, setInvite] = useState(null);
    const [state, setState] = useState(token ? 'loading' : 'invalid');
    const [displayName, setDisplayName] = useState('');
    const [password, setPassword] = useState('');
    const [confirm, setConfirm] = useState('');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        if (!token) return undefined;
        let cancelled = false;
        previewInvitation(token)
            .then((data) => {
                if (cancelled) return;
                setInvite(data);
                setState('ready');
            })
            .catch(() => !cancelled && setState('invalid'));
        return () => {
            cancelled = true;
        };
    }, [token]);

    if (state === 'invalid') return <InvalidLink />;
    if (state === 'loading') {
        return (
            <AuthLayout>
                <div className="grid place-items-center py-16 text-indigo-600"><Loader2 className="animate-spin" size={28} aria-label="Loading" /></div>
            </AuthLayout>
        );
    }

    const mismatch = confirm !== '' && confirm !== password;
    const canSubmit = displayName.trim() !== '' && passwordIsAcceptable(password, invite.email) && password === confirm;

    async function onSubmit(event) {
        event.preventDefault();
        setError(null);
        setBusy(true);
        try {
            await acceptInvitation({ token, displayName: displayName.trim(), password });
            toast.success('Your account is ready. Sign in to continue.');
            navigate('/login', { replace: true, state: { email: invite.email } });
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
                    <p className="text-sm font-medium text-indigo-600">{invite.inviterName} invited you</p>
                    <h1 className="mt-1 text-2xl font-semibold tracking-tight">Join {invite.tenantName}</h1>
                    <p className="mt-1 text-sm text-slate-500">Create your account to get started.</p>
                </div>
                <TextField label="Email" type="email" value={invite.email} readOnly disabled />
                <TextField label="Your name" required maxLength={100} autoComplete="name" value={displayName}
                           onChange={(e) => setDisplayName(e.target.value)} />
                <TextField label="Password" type="password" autoComplete="new-password" required value={password}
                           onChange={(e) => setPassword(e.target.value)} />
                <PasswordRules password={password} email={invite.email} />
                <TextField label="Confirm password" type="password" autoComplete="new-password" required value={confirm}
                           onChange={(e) => setConfirm(e.target.value)} />
                {mismatch && <p className="text-xs text-rose-600">The two passwords do not match.</p>}
                <ErrorText>{error}</ErrorText>
                <Button type="submit" loading={busy} disabled={!canSubmit} block>Create account</Button>
            </form>
        </AuthLayout>
    );
}