import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField } from '@/components/TextField.jsx';
import LotsField from '@/modules/inventory/LotsField.jsx';
import { listPurchasingWarehouses, receiveOrder } from '@/modules/procurement/procurementApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { resolveLots } from '@/utils/lots.js';
import { checkQuantity } from '@/utils/quantity.js';

export default function ReceiveModal({ order, onClose, onSaved }) {
    const open = order.lines.filter((l) => Number(l.receivableQuantity) > 0);
    const [warehouses, setWarehouses] = useState([]);
    const [warehouseId, setWarehouseId] = useState(order.warehouseId);
    // Starts with everything still outstanding: the usual case is a complete delivery.
    const [quantities, setQuantities] = useState(() => Object.fromEntries(
        open.map((l) => [l.id, Number(l.outstandingQuantity) > 0 ? l.outstandingQuantity : ''])));
    const [lots, setLots] = useState({});
    const [deliveryNote, setDeliveryNote] = useState('');
    const [note, setNote] = useState('');
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        listPurchasingWarehouses(order.companyId)
            .then((rows) => {
                if (cancelled) return;
                setWarehouses(rows);
                setWarehouseId((id) => (rows.some((w) => w.id === id) ? id : rows[0]?.id ?? ''));
            })
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [order.companyId]);

    const entered = open.filter((l) => !/^0*\.?0*$/.test(quantities[l.id].trim()));
    const problem = (l) => (entered.includes(l) ? checkQuantity(quantities[l.id], l.decimalPlaces) : null);
    const lotLine = (l) => ({ tracking: l.tracking, quantity: quantities[l.id].trim(), decimals: l.decimalPlaces, value: lots[l.id] });
    const ready = warehouseId && entered.length > 0 && entered.every((l) => !problem(l) && !resolveLots(lotLine(l)).problem);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            const receipt = await receiveOrder(order.companyId, order.id, {
                warehouseId,
                deliveryNote: deliveryNote.trim() || null,
                note: note.trim() || null,
                idempotencyKey: key,
                lines: entered.map((l) => ({ orderLineId: l.id, quantity: quantities[l.id].trim(), lots: resolveLots(lotLine(l)).lots })),
            });
            onSaved(`${receipt.number} recorded. Stock is updated.`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal size="lg" onClose={onClose} title={`Receive ${order.number}`} description="Enter what actually arrived. Leave a line empty if it did not."
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="receive-form" loading={saving} disabled={!ready}>Receive</Button>
                   </>
               )}>
            <form id="receive-form" onSubmit={onSubmit} className="grid gap-4">
                <SelectField label="Warehouse" value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}>
                    {warehouses.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>)}
                </SelectField>
                {open.map((l) => (
                    <div key={l.id} className="grid gap-2">
                        <TextField label={`${l.sku} · ${l.productName} (${l.uomCode})`} inputMode="decimal" autoComplete="off"
                                   value={quantities[l.id]} onChange={(e) => setQuantities((all) => ({ ...all, [l.id]: e.target.value }))}
                                   hint={problem(l) ?? `Outstanding ${l.outstandingQuantity} of ${l.quantity}. At most ${l.receivableQuantity} can be received.`} />
                        {entered.includes(l) && !problem(l) && <LotsField line={lotLine(l)} name={l.sku} onChange={(value) => setLots((all) => ({ ...all, [l.id]: value }))} />}
                    </div>
                ))}
                <TextField label="Supplier's delivery note (optional)" maxLength={100} value={deliveryNote} onChange={(e) => setDeliveryNote(e.target.value)} />
                <TextField label="Note (optional)" maxLength={300} value={note} onChange={(e) => setNote(e.target.value)} />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
