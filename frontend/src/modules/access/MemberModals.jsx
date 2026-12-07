import { useState } from 'react';
import { Lock } from 'lucide-react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import { addMember, setMemberRoles } from '@/modules/access/accessApi.js';
import { describeError } from '@/utils/errors.js';

// A role can only be granted or revoked if you hold every permission in it.
function RoleChecklist({ roles, held, selected, onChange }) {
    function toggle(id) {
        const next = new Set(selected);
        if (next.has(id)) next.delete(id);
        else next.add(id);
        onChange(next);
    }
    if (roles.length === 0) return <p className="text-sm text-slate-500">No roles exist yet. Create one under Roles &amp; access.</p>;
    return (
        <ul className="divide-y divide-slate-100 rounded-xl border border-slate-200">
            {roles.map((role) => {
                const locked = !role.permissions.every((p) => held.includes(p));
                return (
                    <li key={role.id}>
                        <label className={`flex items-start gap-3 px-4 py-3 ${locked ? 'opacity-60' : 'cursor-pointer hover:bg-slate-50'}`}
                               title={locked ? 'This role holds permissions you do not have' : undefined}>
                            <input type="checkbox" className="mt-1 size-4 rounded border-slate-300 accent-indigo-600"
                                   checked={selected.has(role.id)} disabled={locked} onChange={() => toggle(role.id)} />
                            <span className="flex-1">
                <span className="block text-sm font-medium text-slate-800">{role.name}</span>
                <span className="block text-xs text-slate-500">{role.permissions.length} permission{role.permissions.length === 1 ? '' : 's'}</span>
              </span>
                            {locked && <Lock size={14} className="mt-1 text-slate-400" aria-hidden="true" />}
                        </label>
                    </li>
                );
            })}
        </ul>
    );
}

export function AddMemberModal({ roles, held, onClose, onSaved }) {
    const [email, setEmail] = useState('');
    const [selected, setSelected] = useState(new Set());
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await addMember({ email: email.trim(), roleIds: [...selected] });
            onSaved('Member added');
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <Modal
            onClose={onClose}
            title="Add member"
            description="Give an existing account access to this organization."
            footer={(
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button type="submit" form="add-member-form" loading={saving}>Add member</Button>
                </>
            )}
        >
            <form id="add-member-form" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)}
                           placeholder="colleague@company.com" />
                <div>
                    <p className="mb-2 text-sm font-medium text-slate-700">Roles</p>
                    <RoleChecklist roles={roles} held={held} selected={selected} onChange={setSelected} />
                </div>
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}

export function EditRolesModal({ member, roles, held, onClose, onSaved }) {
    const [selected, setSelected] = useState(new Set(member.roles.map((r) => r.id)));
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await setMemberRoles(member.membershipId, [...selected]);
            onSaved(`Roles updated for ${member.displayName}`);
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <Modal
            onClose={onClose}
            title={`Roles for ${member.displayName}`}
            description={member.email}
            footer={(
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button type="submit" form="edit-roles-form" loading={saving}>Save roles</Button>
                </>
            )}
        >
            <form id="edit-roles-form" onSubmit={onSubmit} className="grid gap-4">
                <RoleChecklist roles={roles} held={held} selected={selected} onChange={setSelected} />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}