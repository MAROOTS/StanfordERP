import { useEffect, useState } from 'react';
import { Eye, Lock, Pencil, Plus, ShieldCheck, Trash2, Users } from 'lucide-react';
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
import { deleteRole, listPermissions, listRoles } from '@/modules/access/accessApi.js';
import RoleEditorModal from '@/modules/access/RoleEditorModal.jsx';
import { describeError } from '@/utils/errors.js';

export default function RolesPage() {
    const { tenantId, can, permissions: held } = useAuth();
    const toast = useToast();
    const [roles, setRoles] = useState([]);
    const [catalogue, setCatalogue] = useState([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState(null);
    const [editor, setEditor] = useState(null);     // { role, readOnly }
    const [deleting, setDeleting] = useState(null); // role
    const [busy, setBusy] = useState(false);
    const canManage = can('identity.role.manage');

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setError(null);
        Promise.all([listRoles(), listPermissions()])
            .then(([r, c]) => {
                if (cancelled) return;
                setRoles(r);
                setCatalogue(c);
            })
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [tenantId]);

    async function afterSave(message) {
        setEditor(null);
        toast.success(message);
        try {
            setRoles(await listRoles());
        } catch (err) {
            toast.error(describeError(err));
        }
    }

    async function confirmDelete() {
        setBusy(true);
        try {
            await deleteRole(deleting.id);
            setRoles((rows) => rows.filter((r) => r.id !== deleting.id));
            toast.success(`${deleting.name} was deleted`);
            setDeleting(null);
        } catch (err) {
            toast.error(describeError(err));
            setDeleting(null);
        } finally {
            setBusy(false);
        }
    }

    const newButton = canManage && <Button icon={Plus} onClick={() => setEditor({ role: null, readOnly: false })}>New role</Button>;

    return (
        <div>
            <PageHeader title="Roles & access" description="Roles bundle permissions. Assign them to members to control what they can do." actions={newButton} />

            {loading && <Card><Skeleton /></Card>}
            {error && <ErrorText>{error}</ErrorText>}
            {!loading && !error && roles.length === 0 && (
                <Card><EmptyState icon={ShieldCheck} title="No roles yet" description="Create a role to start granting access." action={newButton} /></Card>
            )}

            <div className="grid gap-4 md:grid-cols-2">
                {roles.map((role) => (
                    <Card key={role.id} className="flex flex-col gap-4 p-5">
                        <div className="flex items-start justify-between gap-3">
                            <div className="flex items-center gap-3">
                <span className="grid size-10 place-items-center rounded-xl bg-indigo-50 text-indigo-600">
                  <ShieldCheck size={20} aria-hidden="true" />
                </span>
                                <div>
                                    <h3 className="font-semibold text-slate-900">{role.name}</h3>
                                    <p className="text-xs text-slate-500">
                                        <Users size={12} className="mr-1 inline" aria-hidden="true" />
                                        {role.memberCount} member{role.memberCount === 1 ? '' : 's'} · {role.permissions.length} permission{role.permissions.length === 1 ? '' : 's'}
                                    </p>
                                </div>
                            </div>
                            {role.system && <Badge tone="slate"><Lock size={11} aria-hidden="true" /> System</Badge>}
                        </div>

                        <p className="min-h-[2.5rem] text-sm text-slate-600">{role.description || 'No description.'}</p>

                        <div className="flex flex-wrap gap-1.5">
                            {role.permissions.slice(0, 4).map((p) => <Badge key={p} tone="indigo" className="font-mono">{p}</Badge>)}
                            {role.permissions.length > 4 && <Badge>+{role.permissions.length - 4} more</Badge>}
                            {role.permissions.length === 0 && <span className="text-xs text-slate-400">No permissions</span>}
                        </div>

                        <div className="mt-auto flex justify-end gap-2 border-t border-slate-100 pt-3">
                            {role.system || !canManage ? (
                                <Button variant="ghost" size="sm" icon={Eye} onClick={() => setEditor({ role, readOnly: true })}>View</Button>
                            ) : (
                                <>
                                    <Button variant="ghost" size="sm" icon={Trash2} onClick={() => setDeleting(role)}>Delete</Button>
                                    <Button variant="secondary" size="sm" icon={Pencil} onClick={() => setEditor({ role, readOnly: false })}>Edit</Button>
                                </>
                            )}
                        </div>
                    </Card>
                ))}
            </div>

            {editor && (
                <RoleEditorModal role={editor.role} readOnly={editor.readOnly} catalogue={catalogue} held={held}
                                 onClose={() => setEditor(null)} onSaved={afterSave} />
            )}
            {deleting && (
                <ConfirmDialog title={`Delete ${deleting.name}?`} confirmLabel="Delete role" loading={busy}
                               message="This cannot be undone. Roles that are still assigned to members cannot be deleted."
                               onConfirm={confirmDelete} onClose={() => setDeleting(null)} />
            )}
        </div>
    );
}