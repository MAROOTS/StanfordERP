import { useEffect, useState } from 'react';
import { Plus, Trash2 } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField, { SelectField, TextAreaField } from '@/components/TextField.jsx';
import { listUnitsOfMeasure } from '@/modules/inventory/inventoryApi.js';
import ProductPicker from '@/modules/inventory/ProductPicker.jsx';
import { createOrder, listPurchasingWarehouses, listSuppliers, updateOrder } from '@/modules/procurement/procurementApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { checkAmount, currencyDecimals, groupDigits, orderTotals } from '@/utils/money.js';
import { checkQuantity } from '@/utils/quantity.js';

const blankLine = () => ({ key: newKey(), product: null, quantity: '', unitPrice: '', taxPercent: '0', description: '' });

const fromOrder = (l) => ({
    key: l.id,
    product: { id: l.productId, sku: l.sku, name: l.productName, uomCode: l.uomCode, baseUomId: l.baseUomId },
    quantity: l.quantity,
    unitPrice: l.unitPrice,
    taxPercent: l.taxPercent,
    description: l.description ?? '',
});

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
    const [lines, setLines] = useState(() => (order ? order.lines.map(fromOrder) : [blankLine()]));
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));
    const setLine = (lineKey, patch) => setLines((rows) => rows.map((l) => (l.key === lineKey ? { ...l, ...patch } : l)));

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
    const decimalsOf = (product) => units.find((u) => u.id === product?.baseUomId)?.decimalPlaces ?? 0;
    const problems = (l) => ({
        quantity: l.product && l.quantity !== '' ? checkQuantity(l.quantity, decimalsOf(l.product)) : null,
        unitPrice: l.unitPrice !== '' ? checkAmount(l.unitPrice, { max: 999999999999, decimals: 6 }) : null,
        taxPercent: checkAmount(l.taxPercent, { max: 100, decimals: 4 }),
    });
    const lineReady = (l) => l.product && l.quantity !== '' && l.unitPrice !== '' && Object.values(problems(l)).every((p) => !p);
    const rateProblem = foreign && form.exchangeRate !== '' ? checkAmount(form.exchangeRate, { max: 999999999, decimals: 10 }) : null;
    const ready = form.supplierId && form.warehouseId && /^[A-Z]{3}$/.test(currency) && (!foreign || (form.exchangeRate !== '' && !rateProblem))
        && lines.length > 0 && lines.every(lineReady);
    const totals = orderTotals(lines, currencyDecimals(currency));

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
            lines: lines.map((l) => ({
                productId: l.product.id,
                description: l.description.trim() || null,
                quantity: l.quantity.trim(),
                unitPrice: l.unitPrice.trim(),
                taxPercent: l.taxPercent.trim(),
            })),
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
            <Card className="grid gap-4 p-5 sm:grid-cols-2">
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

            <Card className="p-5">
                <h2 className="mb-4 font-semibold text-slate-900">Lines</h2>
                <ol className="grid gap-4">
                    {lines.map((l, i) => {
                        const problem = problems(l);
                        return (
                            <li key={l.key} className="grid items-start gap-3 rounded-xl border border-slate-200 p-4 sm:grid-cols-[minmax(0,2fr)_1fr_1fr_6rem_auto]">
                                <ProductPicker companyId={company.id} label={`Product ${i + 1}`} value={l.product} onChange={(product) => setLine(l.key, { product })} />
                                <TextField label={`Quantity${l.product ? ` (${l.product.uomCode})` : ''}`} required inputMode="decimal" autoComplete="off" value={l.quantity}
                                           onChange={(e) => setLine(l.key, { quantity: e.target.value })} hint={problem.quantity} />
                                <TextField label="Unit price" required inputMode="decimal" autoComplete="off" value={l.unitPrice}
                                           onChange={(e) => setLine(l.key, { unitPrice: e.target.value })} hint={problem.unitPrice ?? 'Before tax'} />
                                <TextField label="Tax %" required inputMode="decimal" autoComplete="off" value={l.taxPercent}
                                           onChange={(e) => setLine(l.key, { taxPercent: e.target.value })} hint={problem.taxPercent} />
                                <Button variant="ghost" icon={Trash2} className="sm:mt-6" aria-label={`Remove line ${i + 1}`} disabled={lines.length === 1}
                                        onClick={() => setLines((rows) => rows.filter((x) => x.key !== l.key))} />
                            </li>
                        );
                    })}
                </ol>
                <div className="mt-4 flex flex-wrap items-start justify-between gap-4">
                    <Button variant="secondary" icon={Plus} disabled={lines.length >= 200} onClick={() => setLines((rows) => [...rows, blankLine()])}>Add line</Button>
                    <dl className="grid grid-cols-[auto_auto] gap-x-6 gap-y-1 text-right text-sm tabular-nums">
                        <dt className="text-slate-500">Net</dt><dd className="font-mono">{groupDigits(totals.net)}</dd>
                        <dt className="text-slate-500">Tax</dt><dd className="font-mono">{groupDigits(totals.tax)}</dd>
                        <dt className="font-semibold">Total {currency}</dt><dd className="font-mono font-semibold">{groupDigits(totals.total)}</dd>
                    </dl>
                </div>
            </Card>

            <ErrorText>{error}</ErrorText>
            <div className="flex justify-end gap-2">
                <Button variant="secondary" onClick={onCancel}>Cancel</Button>
                <Button type="submit" loading={saving} disabled={!ready}>{order ? 'Save changes' : 'Create draft'}</Button>
            </div>
        </form>
    );
}
