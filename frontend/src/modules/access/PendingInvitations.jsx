import { useState } from 'react';
import { Mail, RefreshCw, XCircle } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ConfirmDialog from '@/components/ConfirmDialog.jsx';
import { useToast } from '@/hooks/useToast.js';
import { resendInvitation, revokeInvitation } from '@/modules/account/accountApi.js';
import { describeError } from '@/utils/errors.js';

function expiryLabel(invitation) {
    if (invitation.expired) return 'Expired';
    const hours = Math.max(1, Math.round((new Date(invitation.expiresAt) - Date.now()) / 36e5));
    return hours >= 48 ? `Expires in ${Math.round(hours / 24)} days` : `Expires in ${hours} hour${hours === 1 ? '' : 's'}`;
}

export default function PendingInvitations({ invitations, canManage, onChanged }) {
    const toast = useToast();
    const [revoking, setRevoking] = useState(null);
    const [busy, setBusy] = useState(false);

    async function resend(invitation) {
        try {
            await resendInvitation(invitation.id);
            toast.success(`A fresh invitation was sent to ${invitation.email}`);
            onChanged();
        } catch (err) {
            toast.error(describeError(err));
        }
    }

    async function confirmRevoke() {
        setBusy(true);
        try {
            await revokeInvitation(revoking.id);
            toast.success('Invitation withdrawn');
            onChanged();
        } catch (err) {
            toast.error(describeError(err));
        } finally {
            setBusy(false);
            setRevoking(null);
        }
    }

    if (invitations.length === 0) return null;

    return (
        <div className="mt-8">
            <h2 className="mb-3 text-sm font-semibold uppercase tracking-wider text-slate-500">
                Pending invitations ({invitations.length})
            </h2>
            <Card className="divide-y divide-slate-100 overflow-hidden">
                {invitations.map((inv) => (
                    <div key={inv.id} className="flex flex-wrap items-center gap-4 px-5 py-3.5">
            <span className="grid size-9 place-items-center rounded-full bg-slate-100 text-slate-500">
              <Mail size={16} aria-hidden="true" />
            </span>
                        <div className="min-w-0 flex-1">
                            <p className="truncate font-medium text-slate-900">{inv.email}</p>
                            <p className="text-xs text-slate-500">Invited by {inv.invitedBy}</p>
                        </div>
                        <div className="flex flex-wrap gap-1.5">
                            {inv.roles.map((r) => <Badge key={r.id} tone="indigo">{r.name}</Badge>)}
                        </div>
                        <Badge tone={inv.expired ? 'amber' : 'slate'}>{expiryLabel(inv)}</Badge>
                        {canManage && (
                            <div className="flex gap-1">
                                <Button variant="ghost" size="sm" icon={RefreshCw} onClick={() => resend(inv)}>Resend</Button>
                                <Button variant="ghost" size="sm" icon={XCircle} onClick={() => setRevoking(inv)}>Revoke</Button>
                            </div>
                        )}
                    </div>
                ))}
            </Card>
            {revoking && (
                <ConfirmDialog title={`Withdraw the invitation for ${revoking.email}?`} confirmLabel="Withdraw" loading={busy}
                               message="The link in their email stops working immediately."
                               onConfirm={confirmRevoke} onClose={() => setRevoking(null)} />
            )}
        </div>
    );
}