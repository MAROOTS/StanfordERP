import { useEffect, useState } from 'react';
import { PauseCircle, PlayCircle, Plus, ShieldCheck, UserMinus, Users } from 'lucide-react';
import Avatar from '@/components/Avatar.jsx';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ConfirmDialog from '@/components/ConfirmDialog.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import { listMembers, listRoles, removeMember, setMemberStatus } from '@/modules/access/accessApi.js';
import { AddMemberModal, EditRolesModal } from '@/modules/access/MemberModals.jsx';
import PendingInvitations from '@/modules/access/PendingInvitations.jsx';
import { listInvitations } from '@/modules/account/accountApi.js';
import { describeError } from '@/utils/errors.js';

export default function MembersPage() {
    const { tenantId, can, permissions: held, user } = useAuth();
    const toast = useToast();
    const [members, setMembers] = useState([]);
    const [roles, setRoles] = useState([]);
    const [invitations, setInvitations] = useState([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState(null);
    const [adding, setAdding] = useState(false);
    const [editing, setEditing] = useState(null);   // member
    const [removing, setRemoving] = useState(null); // member
    const [busy, setBusy] = useState(false);
    const canManage = can('identity.member.manage');
    const canSeeRoles = can('identity.role.read');

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setError(null);
        Promise.all([listMembers(), canSeeRoles ? listRoles() : Promise.resolve([]), listInvitations()])
            .then(([m, r, i]) => {
                if (cancelled) return;
                setMembers(m);
                setRoles(r);
                setInvitations(i);
            })
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [tenantId, canSeeRoles]);

    async function refresh(message) {
        setAdding(false);
        setEditing(null);
        if (message) toast.success(message);
        try {
            const [m, i] = await Promise.all([listMembers(), listInvitations()]);
            setMembers(m);
            setInvitations(i);
        } catch (err) {
            toast.error(describeError(err));
        }
    }

    async function toggleStatus(member) {
        const next = member.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE';
        try {
            await setMemberStatus(member.membershipId, next);
            await refresh(next === 'ACTIVE' ? `${member.displayName} was reactivated` : `${member.displayName} was suspended`);
        } catch (err) {
            toast.error(describeError(err));
        }
    }

    async function confirmRemove() {
        setBusy(true);
        try {
            await removeMember(removing.membershipId);
            const name = removing.displayName;
            setRemoving(null);
            await refresh(`${name} was removed`);
        } catch (err) {
            toast.error(describeError(err));
            setRemoving(null);
        } finally {
            setBusy(false);
        }
    }

    const addButton = canManage && <Button icon={Plus} onClick={() => setAdding(true)}>Add member</Button>;

    return (
        <div>
            <PageHeader title="Members" description="People who can sign in to this organization, and the roles they hold." actions={addButton} />

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && members.length === 0 && (
                    <EmptyState icon={Users} title="No members" description="Add people to give them access." action={addButton} />
                )}
                {members.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                {['Member', 'Roles', 'Status', ''].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {members.map((m) => (
                                <tr key={m.membershipId} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5">
                                        <div className="flex items-center gap-3">
                                            <Avatar name={m.displayName} />
                                            <div>
                                                <p className="font-medium text-slate-900">
                                                    {m.displayName}{m.userId === user.id && <span className="ml-2 text-xs font-normal text-slate-400">(you)</span>}
                                                </p>
                                                <p className="text-xs text-slate-500">{m.email}</p>
                                            </div>
                                        </div>
                                    </td>
                                    <td className="px-5 py-3.5">
                                        <div className="flex flex-wrap gap-1.5">
                                            {m.roles.length === 0 && <span className="text-xs text-slate-400">No roles</span>}
                                            {m.roles.map((r) => <Badge key={r.id} tone="indigo">{r.name}</Badge>)}
                                        </div>
                                    </td>
                                    <td className="px-5 py-3.5">
                                        <Badge tone={m.status === 'ACTIVE' ? 'emerald' : 'amber'}>{m.status === 'ACTIVE' ? 'Active' : 'Suspended'}</Badge>
                                    </td>
                                    <td className="px-5 py-3.5">
                                        {canManage && (
                                            <div className="flex justify-end gap-1">
                                                <Button variant="ghost" size="sm" icon={ShieldCheck} onClick={() => setEditing(m)}>Roles</Button>
                                                <Button variant="ghost" size="sm" icon={m.status === 'ACTIVE' ? PauseCircle : PlayCircle}
                                                        onClick={() => toggleStatus(m)}>
                                                    {m.status === 'ACTIVE' ? 'Suspend' : 'Reactivate'}
                                                </Button>
                                                <Button variant="ghost" size="sm" icon={UserMinus} onClick={() => setRemoving(m)}>Remove</Button>
                                            </div>
                                        )}
                                    </td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>

            <PendingInvitations invitations={invitations} canManage={canManage} onChanged={() => refresh()} />
            {adding && <AddMemberModal roles={roles} held={held} onClose={() => setAdding(false)} onSaved={refresh} />}
            {editing && <EditRolesModal member={editing} roles={roles} held={held} onClose={() => setEditing(null)} onSaved={refresh} />}
            {removing && (
                <ConfirmDialog title={`Remove ${removing.displayName}?`} confirmLabel="Remove member" loading={busy}
                               message="They will lose access to this organization immediately. Their account and history are kept, and you can add them again later."
                               onConfirm={confirmRemove} onClose={() => setRemoving(null)} />
            )}
        </div>
    );
}
