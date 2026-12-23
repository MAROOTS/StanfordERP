import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField, TextAreaField } from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { createCustomer, listPriceLists, updateCustomer } from '@/modules/sales/salesApi.js';
import { describeError } from '@/utils/errors.js';

const initial = (c, company) => ({
    code: c?.code ?? '',
    name: c?.name ?? '',
    email: c?.email ?? '',
    phone: c?.phone ?? '',
    taxPin: c?.taxPin ?? '',
    billingAddress: c?.billingAddress ?? '',
    deliveryAddress: c?.deliveryAddress ?? '',
    paymentTermsDays: c ? String(c.paymentTermsDays) : '30',
    currency: c?.currency ?? company.baseCurrency ?? '',
    priceListId: c?.priceListId ?? '',
    status: c?.status ?? 'ACTIVE',
});

export default function CustomerModal({ company, customer, onClose, onSaved }) {
    const { can } = useAuth();
    const canSeeLists = can('sales.price.read');
    const editing = Boolean(customer);
    const [form, setForm] = useState(() => initial(customer, company));
    const [lists, setLists] = useState([]);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));

    useEffect(() => {
        if (!canSeeLists) return undefined;
        let cancelled = false;
        listPriceLists(company.id)
            .then((rows) => !cancelled && setLists(rows))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id, canSeeLists]);

    // An archived list stays with the customers who already have it.
    const offered = lists.filter((l) => l.status === 'ACTIVE' || l.id === customer?.priceListId);

    function chooseList(e) {
        const list = lists.find((l) => l.id === e.target.value);
        setForm((f) => ({ ...f, priceListId: e.target.value, currency: list?.currency ?? f.currency }));
    }

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        const text = (field) => form[field].trim() || null;
        const common = {
            name: form.name.trim(), email: text('email'), phone: text('phone'), taxPin: text('taxPin'),
            billingAddress: text('billingAddress'), deliveryAddress: text('deliveryAddress'),
            paymentTermsDays: Number(form.paymentTermsDays), currency: text('currency'), priceListId: form.priceListId || null,
        };
        try {
            if (editing) await updateCustomer(company.id, customer.id, { ...common, status: form.status, version: customer.version });
            else await createCustomer(company.id, { ...common, code: form.code.trim() });
            onSaved(editing ? 'Customer updated' : 'Customer added');
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal size="lg" onClose={onClose} title={editing ? `Edit ${customer.code}` : 'New customer'} description={company.name}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="customer-form" loading={saving}>{editing ? 'Save changes' : 'Add customer'}</Button>
                   </>
               )}>
            <form id="customer-form" onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
                <TextField label="Code" required maxLength={32} pattern="[A-Za-z0-9][A-Za-z0-9._\/\-]*" value={form.code} disabled={editing}
                           hint={editing ? 'The code cannot be changed.' : 'Unique within this company.'}
                           onChange={(e) => setForm((f) => ({ ...f, code: e.target.value.toUpperCase() }))} />
                <TextField label="Name" required maxLength={200} value={form.name} onChange={set('name')} />
                <TextField label="Email" type="email" maxLength={320} value={form.email} onChange={set('email')} autoComplete="off" />
                <TextField label="Phone" maxLength={40} value={form.phone} onChange={set('phone')} autoComplete="off" />
                <TextField label="Tax PIN" maxLength={20} value={form.taxPin} hint="Optional. Stored without spaces."
                           onChange={(e) => setForm((f) => ({ ...f, taxPin: e.target.value.toUpperCase() }))} />
                <TextField label="Payment terms (days)" type="number" required min={0} max={365} value={form.paymentTermsDays}
                           onChange={set('paymentTermsDays')} hint="0 means due on receipt." />
                {canSeeLists && (
                    <SelectField label="Price list" value={form.priceListId} onChange={chooseList} hint="Used when an order line has no price of its own.">
                        <option value="">No price list</option>
                        {offered.map((l) => <option key={l.id} value={l.id}>{l.code} · {l.name} ({l.currency})</option>)}
                    </SelectField>
                )}
                <TextField label="Currency" required maxLength={3} value={form.currency} disabled={Boolean(form.priceListId)}
                           hint={form.priceListId ? 'Follows the price list.' : 'What this customer usually pays in.'}
                           onChange={(e) => setForm((f) => ({ ...f, currency: e.target.value.toUpperCase() }))} />
                <TextAreaField label="Billing address" className="sm:col-span-2" maxLength={500} value={form.billingAddress} onChange={set('billingAddress')} />
                <TextAreaField label="Delivery address" className="sm:col-span-2" maxLength={500} value={form.deliveryAddress} onChange={set('deliveryAddress')}
                               hint="Leave empty to deliver to the billing address." />
                {editing && (
                    <SelectField label="Status" value={form.status} onChange={set('status')} className="sm:col-span-2"
                                 hint="Archived customers stay on old documents but cannot place new orders.">
                        <option value="ACTIVE">Active</option>
                        <option value="ARCHIVED">Archived</option>
                    </SelectField>
                )}
                <ErrorText className="sm:col-span-2">{error}</ErrorText>
            </form>
        </Modal>
    );
}
