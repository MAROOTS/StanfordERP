import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField } from '@/components/TextField.jsx';
import { createPriceList, updatePriceList } from '@/modules/sales/salesApi.js';
import { describeError } from '@/utils/errors.js';

export default function PriceListModal({ company, list, onClose, onSaved }) {
    const [form, setForm] = useState({
        code: list?.code ?? '', name: list?.name ?? '', currency: list?.currency ?? company.baseCurrency ?? '', status: list?.status ?? 'ACTIVE',
    });
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            onSaved(list
                ? await updatePriceList(company.id, list.id, { name: form.name.trim(), status: form.status, version: list.version })
                : await createPriceList(company.id, { code: form.code.trim(), name: form.name.trim(), currency: form.currency.trim() }));
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={list ? `Edit ${list.code}` : 'New price list'} description={company.name}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="price-list-form" loading={saving}>{list ? 'Save changes' : 'Create list'}</Button>
                   </>
               )}>
            <form id="price-list-form" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Code" required maxLength={32} pattern="[A-Za-z0-9][A-Za-z0-9._\/\-]*" disabled={Boolean(list)} value={form.code}
                           onChange={(e) => setForm((f) => ({ ...f, code: e.target.value.toUpperCase() }))} />
                <TextField label="Name" required maxLength={200} value={form.name} onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))} />
                <TextField label="Currency" required maxLength={3} disabled={Boolean(list)} value={form.currency} hint="Cannot be changed later."
                           onChange={(e) => setForm((f) => ({ ...f, currency: e.target.value.toUpperCase() }))} />
                {list && (
                    <SelectField label="Status" value={form.status} onChange={(e) => setForm((f) => ({ ...f, status: e.target.value }))}
                                 hint="Customers keep an archived list, but it cannot be given to others.">
                        <option value="ACTIVE">Active</option>
                        <option value="ARCHIVED">Archived</option>
                    </SelectField>
                )}
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
