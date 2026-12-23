import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField, { SelectField, TextAreaField } from '@/components/TextField.jsx';
import { useDebounced } from '@/hooks/useDebounced.js';
import { blankLine, lineBody, lineFrom, lineReady } from '@/modules/documents/orderLines.js';
import OrderLines from '@/modules/documents/OrderLines.jsx';
import { listUnitsOfMeasure } from '@/modules/inventory/inventoryApi.js';
import { createSalesOrder, listCustomers, listSalesWarehouses, updateSalesOrder } from '@/modules/sales/salesApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { checkAmount } from '@/utils/money.js';

/** Creates a sales order, or edits a draft when `order` is given. */
export default function SalesOrderForm({ company, order, onCancel, onSaved }) {
    const [customers, setCustomers] = useState([]);
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    // Kept apart from the search results, so searching again never loses the choice.
    const [customer, setCustomer] = useState(order ? { id: order.customerId, code: order.customerCode, name: order.customerName } : null);
    const [warehouses, setWarehouses] = useState([]);
    const [units, setUnits] = useState([]);
    const [form, setForm] = useState({
        warehouseId: order?.warehouseId ?? '',
        currency: order?.currency ?? company.baseCurrency,
        exchangeRate: order && order.currency !== company.baseCurrency ? order.exchangeRate : '',
        orderDate: order?.orderDate ?? '',
        requestedDate: order?.requestedDate ?? '',
        customerReference: order?.customerReference ?? '',
        deliveryAddress: order?.deliveryAddress ?? '',
        note: order?.note ?? '',
    });
    const [lines, setLines] = useState(() => (order ? order.lines.map(lineFrom) : [blankLine()]));
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));

    useEffect(() => {
        let cancelled = false;
        Promise.all([listSalesWarehouses(company.id), listUnitsOfMeasure()])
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
        listCustomers(company.id, { q, size: 100 })
            .then((page) => {
                if (cancelled) return;
                setCustomers(page.items);
                // The order does not say which price list its customer has; the customer record does.
                setCustomer((c) => page.items.find((x) => x.id === c?.id) ?? c);
            })
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id, q]);

    function chooseCustomer(e) {
        const chosen = customers.find((c) => c.id === e.target.value);
        if (!chosen) return;
        setCustomer(chosen);
        setForm((f) => ({ ...f, currency: chosen.currency, exchangeRate: '', deliveryAddress: chosen.deliveryAddress ?? chosen.billingAddress ?? '' }));
    }

    const currency = form.currency.trim().toUpperCase();
    const foreign = currency !== company.baseCurrency;
    const priceList = customer?.priceListCode && customer.currency === currency ? customer.priceListCode : null;
    const rateProblem = foreign && form.exchangeRate !== '' ? checkAmount(form.exchangeRate, { max: 999999999, decimals: 10 }) : null;
    const ready = customer && form.warehouseId && /^[A-Z]{3}$/.test(currency) && (!foreign || (form.exchangeRate !== '' && !rateProblem))
        && lines.length > 0 && lines.every((l) => lineReady(l, units, { priceOptional: Boolean(priceList) }));

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        const text = (field) => form[field].trim() || null;
        const body = {
            customerId: customer.id,
            warehouseId: form.warehouseId,
            currency,
            exchangeRate: foreign ? form.exchangeRate.trim() : null,
            orderDate: form.orderDate || null,
            requestedDate: form.requestedDate || null,
            customerReference: text('customerReference'),
            deliveryAddress: text('deliveryAddress'),
            note: text('note'),
            lines: lines.map(lineBody),
        };
        try {
            onSaved(order
                ? await updateSalesOrder(company.id, order.id, { ...body, version: order.version })
                : await createSalesOrder(company.id, { ...body, idempotencyKey: key }));
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <form onSubmit={onSubmit} className="grid gap-6">
            <Card className="grid items-start gap-4 p-5 sm:grid-cols-2">
                <div className="grid content-start gap-2">
                    <SelectField label="Customer" required value={customer?.id ?? ''} onChange={chooseCustomer}>
                        <option value="" disabled>Choose a customer</option>
                        {customer && !customers.some((c) => c.id === customer.id) && <option value={customer.id}>{customer.code} · {customer.name}</option>}
                        {customers.map((c) => <option key={c.id} value={c.id}>{c.code} · {c.name}</option>)}
                    </SelectField>
                    <input type="search" aria-label="Filter customers" placeholder="Filter customers by code or name" value={search}
                           onChange={(e) => setSearch(e.target.value)}
                           className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs outline-none focus:border-indigo-500" />
                </div>
                <SelectField label="Ship from" required value={form.warehouseId} onChange={set('warehouseId')}
                             hint={warehouses.length === 0 ? 'This company has no active warehouse yet.' : 'Stock is reserved here when the order is confirmed.'}>
                    {warehouses.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>)}
                </SelectField>
                <TextField label="Currency" required maxLength={3} value={form.currency} onChange={set('currency')} />
                {foreign && (
                    <TextField label={`Exchange rate (${company.baseCurrency} per 1 ${currency || '…'})`} required inputMode="decimal"
                               value={form.exchangeRate} onChange={set('exchangeRate')} hint={rateProblem} />
                )}
                <TextField label="Order date" type="date" value={form.orderDate} onChange={set('orderDate')} hint="Leave empty for today." />
                <TextField label="Wanted by (optional)" type="date" min={form.orderDate || undefined} value={form.requestedDate} onChange={set('requestedDate')} />
                <TextField label="Customer's order number (optional)" maxLength={100} value={form.customerReference} onChange={set('customerReference')} />
                <TextAreaField label="Delivery address" className="sm:col-span-2" maxLength={500} value={form.deliveryAddress} onChange={set('deliveryAddress')}
                               hint="Leave empty to use the customer's address." />
                <TextAreaField label="Note (optional)" className="sm:col-span-2" maxLength={1000} value={form.note} onChange={set('note')} />
            </Card>

            <OrderLines companyId={company.id} units={units} currency={currency} lines={lines} setLines={setLines} priceList={priceList} />

            <ErrorText>{error}</ErrorText>
            <div className="flex justify-end gap-2">
                <Button variant="secondary" onClick={onCancel}>Cancel</Button>
                <Button type="submit" loading={saving} disabled={!ready}>{order ? 'Save changes' : 'Create draft'}</Button>
            </div>
        </form>
    );
}
