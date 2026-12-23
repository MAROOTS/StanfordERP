import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField, TextAreaField } from '@/components/TextField.jsx';
import { createSupplier, updateSupplier } from '@/modules/procurement/procurementApi.js';
import { describeError } from '@/utils/errors.js';

const empty = (supplier) => ({
    code: supplier?.code ?? '',
    name: supplier?.name ?? '',
    email: supplier?.email ?? '',
    phone: supplier?.phone ?? '',
    taxPin: supplier?.taxPin ?? '',
    address: supplier?.address ?? '',
    paymentTermsDays: supplier ? String(supplier.paymentTermsDays) : '30',
    currency: supplier?.currency ?? '',
    status: supplier?.status ?? 'ACTIVE',
});

export default function SupplierModal({ company, supplier, onClose, onSaved }) {
    const editing = Boolean(supplier);
    const [form, setForm] = useState(() => empty(supplier));
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        const common = {
            name: form.name.trim(),
            email: form.email.trim() || null,
            phone: form.phone.trim() || null,
            taxPin: form.taxPin.trim() || null,
            address: form.address.trim() || null,
            paymentTermsDays: Number(form.paymentTermsDays),
            currency: form.currency.trim() || null,
        };
        try {
            if (editing) {
                await updateSupplier(company.id, supplier.id, { ...common, status: form.status, version: supplier.version });
            } else {
                await createSupplier(company.id, { ...common, code: form.code.trim() });
            }
            onSaved(editing ? 'Supplier updated' : 'Supplier added');
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <Modal
            size="lg"
            onClose={onClose}
            title={editing ? `Edit ${supplier.code}` : 'New supplier'}
            description={company.name}
            footer={(
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button type="submit" form="supplier-form" loading={saving}>{editing ? 'Save changes' : 'Add supplier'}</Button>
                </>
            )}
        >
            <form id="supplier-form" onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
                <TextField label="Code" required maxLength={32} pattern="[A-Za-z0-9][A-Za-z0-9._\/\-]*" value={form.code}
                           disabled={editing} hint={editing ? 'The code cannot be changed.' : 'Unique within this company.'}
                           onChange={(e) => setForm((f) => ({ ...f, code: e.target.value.toUpperCase() }))} />
                <TextField label="Name" required maxLength={200} value={form.name} onChange={set('name')} />
                <TextField label="Email" type="email" maxLength={320} value={form.email} onChange={set('email')} autoComplete="off" />
                <TextField label="Phone" maxLength={40} value={form.phone} onChange={set('phone')} autoComplete="off" />
                <TextField label="Tax PIN" maxLength={20} value={form.taxPin}
                           hint="Optional. Stored without spaces."
                           onChange={(e) => setForm((f) => ({ ...f, taxPin: e.target.value.toUpperCase() }))} />
                <TextField label="Payment terms (days)" required inputMode="numeric" min={0} max={365} value={form.paymentTermsDays}
                           onChange={set('paymentTermsDays')} hint="0 means due on receipt. Used when a purchase order is raised." />
                <TextField label="Currency" maxLength={3} value={form.currency} placeholder={company.baseCurrency ?? 'KES'}
                           hint="Leave blank to use the company's currency."
                           onChange={(e) => setForm((f) => ({ ...f, currency: e.target.value.toUpperCase() }))} />
                <TextAreaField label="Address" className="sm:col-span-2" maxLength={500} value={form.address} onChange={set('address')} />
                {editing && (
                    <SelectField label="Status" value={form.status} onChange={set('status')} className="sm:col-span-2"
                                 hint="Archived suppliers stay on old documents but cannot be used on new ones.">
                        <option value="ACTIVE">Active</option>
                        <option value="ARCHIVED">Archived</option>
                    </SelectField>
                )}
                <ErrorText className="sm:col-span-2">{error}</ErrorText>
            </form>
        </Modal>
    );
}