import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import LotsField from '@/modules/inventory/LotsField.jsx';
import { listShippableLots, shipOrder } from '@/modules/sales/salesApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { resolveLots } from '@/utils/lots.js';
import { checkQuantity } from '@/utils/quantity.js';

export default function ShipModal({ order, onClose, onSaved }) {
    const held = order.lines.filter((l) => Number(l.reservedQuantity) > 0);
    // Starts with everything that is ready to go.
    const [quantities, setQuantities] = useState(() => Object.fromEntries(held.map((l) => [l.id, l.reservedQuantity])));
    const [lots, setLots] = useState({});
    const [choices, setChoices] = useState({});
    const [form, setForm] = useState({ carrier: '', trackingNumber: '', note: '' });
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));

    const entered = held.filter((l) => !/^0*\.?0*$/.test(quantities[l.id].trim()));
    const problem = (l) => (entered.includes(l) ? checkQuantity(quantities[l.id], l.decimalPlaces) : null);
    const lotLine = (l) => ({
        tracking: l.tracking, quantity: quantities[l.id].trim(), decimals: l.decimalPlaces, choices: choices[l.id] ?? null, suggest: true, value: lots[l.id],
    });
    const ready = entered.length > 0 && entered.every((l) => !problem(l) && !resolveLots(lotLine(l)).problem);

    useEffect(() => {
        let cancelled = false;
        order.lines.filter((l) => l.tracking !== 'NONE' && Number(l.reservedQuantity) > 0).forEach((l) => {
            listShippableLots(order.companyId, order.id, l.id)
                .then((rows) => !cancelled && setChoices((all) => ({ ...all, [l.id]: rows })))
                .catch((err) => !cancelled && setError(describeError(err)));
        });
        return () => {
            cancelled = true;
        };
    }, [order]);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            const shipment = await shipOrder(order.companyId, order.id, {
                carrier: form.carrier.trim() || null,
                trackingNumber: form.trackingNumber.trim() || null,
                note: form.note.trim() || null,
                idempotencyKey: key,
                lines: entered.map((l) => ({ orderLineId: l.id, quantity: quantities[l.id].trim(), lots: resolveLots(lotLine(l)).lots })),
            });
            onSaved(`${shipment.number} recorded. Stock is updated.`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal size="lg" onClose={onClose} title={`Ship ${order.number}`} description={`From ${order.warehouseCode}. Only reserved stock can be shipped. Leave a line empty to ship it later.`}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="ship-form" loading={saving} disabled={!ready}>Ship</Button>
                   </>
               )}>
            <form id="ship-form" onSubmit={onSubmit} className="grid gap-4">
                {held.map((l) => (
                    <div key={l.id} className="grid gap-2">
                        <TextField label={`${l.sku} · ${l.productName} (${l.uomCode})`} inputMode="decimal" autoComplete="off"
                                   value={quantities[l.id]} onChange={(e) => setQuantities((all) => ({ ...all, [l.id]: e.target.value }))}
                                   hint={problem(l) ?? `${l.reservedQuantity} reserved. ${l.shippedQuantity} of ${l.quantity} shipped so far.`} />
                        {entered.includes(l) && !problem(l) && <LotsField line={lotLine(l)} name={l.sku} onChange={(value) => setLots((all) => ({ ...all, [l.id]: value }))} />}
                    </div>
                ))}
                <TextField label="Carrier (optional)" maxLength={100} value={form.carrier} onChange={set('carrier')} />
                <TextField label="Tracking number (optional)" maxLength={100} value={form.trackingNumber} onChange={set('trackingNumber')} />
                <TextField label="Note (optional)" maxLength={300} value={form.note} onChange={set('note')} />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
