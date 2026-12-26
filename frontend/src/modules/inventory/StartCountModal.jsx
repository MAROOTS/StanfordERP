import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField } from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { listCategories } from '@/modules/inventory/inventoryApi.js';
import { listCountWarehouses, startCount } from '@/modules/inventory/stockCountApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';

export default function StartCountModal({ company, onClose, onStarted }) {
    const { can } = useAuth();
    const seesCategories = can('inventory.product.read');
    const [warehouses, setWarehouses] = useState([]);
    const [categories, setCategories] = useState([]);
    const [form, setForm] = useState({ warehouseId: '', categoryId: '', reason: '' });
    const [key, setKey] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    // A different request needs a different key; the same one sent again keeps it.
    const set = (field) => (e) => {
        setForm((f) => ({ ...f, [field]: e.target.value }));
        setKey(newKey());
    };

    useEffect(() => {
        let cancelled = false;
        Promise.all([listCountWarehouses(company.id), seesCategories ? listCategories(company.id) : []])
            .then(([w, c]) => {
                if (cancelled) return;
                setWarehouses(w);
                setCategories(c);
                setForm((f) => ({ ...f, warehouseId: f.warehouseId || (w[0]?.id ?? '') }));
            })
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id, seesCategories]);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            onStarted(await startCount(company.id, {
                warehouseId: form.warehouseId, categoryId: form.categoryId || null, reason: form.reason.trim(), idempotencyKey: key,
            }));
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title="Start a stock count" description={company.name}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="start-count" loading={saving} disabled={!form.warehouseId || !form.reason.trim()}>Start counting</Button>
                   </>
               )}>
            <form id="start-count" onSubmit={onSubmit} className="grid gap-4">
                <SelectField label="Warehouse" required value={form.warehouseId} onChange={set('warehouseId')}
                             hint="Record deliveries and shipments that have already happened first, or they will look like differences.">
                    {warehouses.length === 0 && <option value="">No active warehouses</option>}
                    {warehouses.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>)}
                </SelectField>
                {categories.length > 0 && (
                    <SelectField label="What to count" value={form.categoryId} onChange={set('categoryId')}>
                        <option value="">Everything in the warehouse</option>
                        {categories.map((c) => <option key={c.id} value={c.id}>Only {c.name}</option>)}
                    </SelectField>
                )}
                <TextField label="Reason" required maxLength={200} value={form.reason} onChange={set('reason')} placeholder="e.g. Year-end count" hint="Shown on every correction this count makes." />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
