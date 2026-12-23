import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField, { SelectField, TextAreaField } from '@/components/TextField.jsx';
import { blankLine, lineBody, lineFrom, lineReady } from '@/modules/documents/orderLines.js';
import OrderLines from '@/modules/documents/OrderLines.jsx';
import { listUnitsOfMeasure } from '@/modules/inventory/inventoryApi.js';
import { createOrder, listPurchasingWarehouses, listSuppliers, updateOrder } from '@/modules/procurement/procurementApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { checkAmount } from '@/utils/money.js';

/** Creates an order, or edits a draft when `order` is given. */
export default function OrderForm({ company, order, onCancel, onSaved }) {
    const [suppliers, setSuppliers] = useState([]);
    const [supplierSearch, setSupplierSearch] = useState('');
    const [warehouses, setWarehouses] = useState([]);
    const [units, setUnits] = useState([]);
    const [form, setForm] = useState({
        supplierId: order?.supplierId ?? '',
        warehouseId: order?.warehouseId ?? '',
        currency: order?.currency ?? company.baseCurrency,
        exchangeRate: order && order.currency !== company.baseCurrency ? order.exchangeRate : '',
        orderDate: order?.orderDate ?? '',
        expectedDate: order?.expectedDate ?? '',
        note: order?.note ?? '',
    });
    const [lines, setLines] = useState(() => (order ? order.lines.map(lineFrom) : [blankLine()]));
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));

    useEffect(() => {
        let cancelled = false;
        Promise.all([listPurchasingWarehouses(company.id), listUnitsOfMeasure()])
            .then(([w, u]) => {
                if (cancelled) return;
                setWarehouses(w);
                setUnits(u);
                setForm((f) => ({ ...f, warehouseId: f.warehouseId || (w[0]?.id ?? '') }));
            })
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id]);

    useEffect(() => {
        let cancelled = false;
        const timer = setTimeout(() => {
            listSuppliers(company.id, { q: supplierSearch.trim(), size: 100 })
                .then((page) => !cancelled && setSuppliers(page.items))
                .catch((err) => !cancelled && setError(describeError(err)));
        }, 250);
        return () => {
            cancelled = true;
            clearTimeout(timer);
        };
    }, [company.id, supplierSearch]);

    function chooseSupplier(e) {
        const supplier = suppliers.find((s) => s.id === e.target.value);
        setForm((f) => ({ ...f, supplierId: e.target.value, currency: supplier?.currency ?? company.baseCurrency, exchangeRate: '' }));
    }

    const currency = form.currency.trim().toUpperCase();
    const foreign = currency !== company.baseCurrency;
    const rateProblem = foreign && form.exchangeRate !== '' ? checkAmount(form.exchangeRate, { max: 999999999, decimals: 10 }) : null;
    const ready = form.supplierId && form.warehouseId && /^[A-Z]{3}$/.test(currency) && (!foreign || (form.exchangeRate !== '' && !rateProblem))
        && lines.length > 0 && lines.every((l) => lineReady(l, units));

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        const body = {
            supplierId: form.supplierId,
            warehouseId: form.warehouseId,
            currency,
            exchangeRate: foreign ? form.exchangeRate.trim() : null,
            orderDate: form.orderDate || null,
            expectedDate: form.expectedDate || null,
            note: form.note.trim() || null,
            lines: lines.map(lineBody),
        };
        try {
            onSaved(order
                ? await updateOrder(company.id, order.id, { ...body, version: order.version })
                : await createOrder(company.id, { ...body, idempotencyKey: key }));
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    // The chosen supplier stays selectable even when the search no longer lists it.
    const chosenElsewhere = order && form.supplierId === order.supplierId && !suppliers.some((s) => s.id === order.supplierId);

    return (
        <form onSubmit={onSubmit} className="grid gap-6">
            <Card className="grid items-start gap-4 p-5 sm:grid-cols-2">
                <div className="grid content-start gap-2">
                    <SelectField label="Supplier" required value={form.supplierId} onChange={chooseSupplier}>
                        <option value="" disabled>Choose a supplier</option>
                        {chosenElsewhere && <option value={order.supplierId}>{order.supplierCode} · {order.supplierName}</option>}
                        {suppliers.map((s) => <option key={s.id} value={s.id}>{s.code} · {s.name}</option>)}
                    </SelectField>
                    <input type="search" aria-label="Filter suppliers" placeholder="Filter suppliers by code or name" value={supplierSearch}
                           onChange={(e) => setSupplierSearch(e.target.value)}
                           className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs outline-none focus:border-indigo-500" />
                </div>
                <SelectField label="Deliver to" required value={form.warehouseId} onChange={set('warehouseId')}
                             hint={warehouses.length === 0 ? 'This company has no active warehouse yet.' : undefined}>
                    {warehouses.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>)}
                </SelectField>
                <TextField label="Currency" required maxLength={3} value={form.currency} onChange={set('currency')} />
                {foreign && (
                    <TextField label={`Exchange rate (${company.baseCurrency} per 1 ${currency || '…'})`} required inputMode="decimal"
                               value={form.exchangeRate} onChange={set('exchangeRate')} hint={rateProblem ?? 'Used to value the stock when it arrives.'} />
                )}
                <TextField label="Order date" type="date" value={form.orderDate} onChange={set('orderDate')} hint="Leave empty for today." />
                <TextField label="Expected delivery (optional)" type="date" min={form.orderDate || undefined} value={form.expectedDate} onChange={set('expectedDate')} />
                <TextAreaField label="Note (optional)" className="sm:col-span-2" maxLength={1000} value={form.note} onChange={set('note')} />
            </Card>

            <OrderLines companyId={company.id} units={units} currency={currency} lines={lines} setLines={setLines} />

            <ErrorText>{error}</ErrorText>
            <div className="flex justify-end gap-2">
                <Button variant="secondary" onClick={onCancel}>Cancel</Button>
                <Button type="submit" loading={saving} disabled={!ready}>{order ? 'Save changes' : 'Create draft'}</Button>
            </div>
        </form>
    );
}
