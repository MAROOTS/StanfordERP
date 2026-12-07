import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { TextAreaField } from '@/components/TextField.jsx';
import { createRole, updateRole } from '@/modules/access/accessApi.js';
import PermissionPicker from '@/modules/access/PermissionPicker.jsx';
import { describeError } from '@/utils/errors.js';

export default function RoleEditorModal({ role, catalogue, held, readOnly, onClose, onSaved }) {
    const [name, setName] = useState(role?.name ?? '');
    const [description, setDescription] = useState(role?.description ?? '');
    const [selected, setSelected] = useState(new Set(role?.permissions ?? []));
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            const body = { name: name.trim(), description: description.trim() || null, permissions: [...selected] };
            if (role) await updateRole(role.id, body);
            else await createRole(body);
            onSaved(role ? 'Role updated' : 'Role created');
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    const title = readOnly ? role.name : role ? 'Edit role' : 'New role';
    const subtitle = readOnly ? 'System roles are managed by the platform and cannot be edited.' : 'Choose exactly what this role is allowed to do.';

    return (
        <Modal
            size="lg"
            onClose={onClose}
            title={title}
            description={subtitle}
            footer={readOnly ? (
                <Button variant="secondary" onClick={onClose}>Close</Button>
            ) : (
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button type="submit" form="role-form" loading={saving}>{role ? 'Save changes' : 'Create role'}</Button>
                </>
            )}
        >
            <form id="role-form" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Name" required maxLength={100} value={name} disabled={readOnly}
                           onChange={(e) => setName(e.target.value)} placeholder="e.g. Accounts clerk" />
                <TextAreaField label="Description" maxLength={500} value={description} disabled={readOnly}
                               onChange={(e) => setDescription(e.target.value)} />
                <div>
                    <p className="mb-2 text-sm font-medium text-slate-700">Permissions ({selected.size} selected)</p>
                    <PermissionPicker catalogue={catalogue} selected={selected} onChange={setSelected} held={held} disabled={readOnly} />
                </div>
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}