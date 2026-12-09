import { useState } from 'react';
import { Tags } from 'lucide-react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import { createCategory } from '@/modules/inventory/inventoryApi.js';
import { describeError } from '@/utils/errors.js';

export default function CategoriesModal({ company, categories, canManage, onClose, onChanged }) {
    const [name, setName] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await createCategory(company.id, { name: name.trim() });
            setName('');
            await onChanged();
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title="Product categories" description={`Used to group products in ${company.name}.`}
               footer={<Button variant="secondary" onClick={onClose}>Done</Button>}>
            <div className="grid gap-4">
                {categories.length === 0 ? (
                    <p className="flex items-center gap-2 text-sm text-slate-500"><Tags size={16} aria-hidden="true" /> No categories yet.</p>
                ) : (
                    <ul className="divide-y divide-slate-100 rounded-xl border border-slate-200">
                        {categories.map((c) => <li key={c.id} className="px-4 py-2.5 text-sm font-medium text-slate-800">{c.name}</li>)}
                    </ul>
                )}
                {canManage && (
                    <form onSubmit={onSubmit} className="flex items-end gap-2">
                        <TextField label="New category" className="flex-1" required maxLength={100} value={name}
                                   onChange={(e) => setName(e.target.value)} placeholder="e.g. Hardware" />
                        <Button type="submit" loading={saving}>Add</Button>
                    </form>
                )}
                <ErrorText>{error}</ErrorText>
            </div>
        </Modal>
    );
}