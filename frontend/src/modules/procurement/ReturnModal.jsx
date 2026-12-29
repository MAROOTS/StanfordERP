import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField } from '@/components/TextField.jsx';
import LotsField from '@/modules/inventory/LotsField.jsx';
import { listPurchasingWarehouses, returnGoods } from '@/modules/procurement/procurementApi.js';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { resolveLots } from '@/utils/lots.js';
import { checkQuantity } from '@/utils/quantity.js';

const KINDS = {
    CORRECTION: {
        title: 'Correct', action: 'Correct receipt', reason: 'e.g. Counted 10, only 8 arrived',
        description: 'For a receipt entered by mistake. Enter how much to take off; the stock is removed and the order waits for it again.',
    },
    RETURN: {
        title: 'Return goods from', action: 'Return goods', reason: 'e.g. Damaged in transit',
        description: 'For goods that arrived and are going back to the supplier. Enter how much is being sent back.',
    },
};

export default function ReturnModal({ kind, order, receipt, onClose, onSaved }) {
    const config = KINDS[kind];
    const returning = kind === 'RETURN';
    const lines = receipt.lines.filter((l) => Number(l.returnableQuantity) > 0);
    const [warehouses, setWarehouses] = useState([]);
    const [warehouseId, setWarehouseId] = useState(receipt.warehouseId);
    const [quantities, setQuantities] = useState({});
    const [lots, setLots] = useState({});
    const [replacement, setReplacement] = useState(false);
    const [reason, setReason] = useState('');
    const [reference, setReference] = useState('');
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        if (!returning) return undefined;
        let cancelled = false;
        listPurchasingWarehouses(order.companyId)
            .then((rows) => !cancelled && setWarehouses(rows))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [returning, order.companyId]);

    const quantity = (l) => (quantities[l.id] ?? '').trim();
    const entered = lines.filter((l) => quantity(l) !== '');
    const problem = (l) => (quantity(l) === '' ? null : checkQuantity(quantity(l), l.decimalPlaces));
    // Only what came with this receipt can go back.
    const lotLine = (l) => ({
        tracking: l.tracking, quantity: quantity(l), decimals: l.decimalPlaces, value: lots[l.id],
        choices: l.lots.filter((x) => Number(x.returnableQuantity) > 0).map((x) => ({ code: x.code, expiresOn: x.expiresOn, onHand: x.returnableQuantity })),
    });
    const ready = entered.length > 0 && entered.every((l) => !problem(l) && !resolveLots(lotLine(l)).problem) && reason.trim() !== '';
    // The receiving warehouse may have been archived since; goods can still leave it.
    const options = warehouses.some((w) => w.id === receipt.warehouseId) ? warehouses
        : [{ id: receipt.warehouseId, code: receipt.warehouseCode, name: receipt.warehouseName }, ...warehouses];

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            const result = await returnGoods(order.companyId, order.id, receipt.id, {
                kind,
                warehouseId,
                replacementExpected: returning && replacement,
                reason: reason.trim(),
                supplierReference: reference.trim() || null,
                idempotencyKey: key,
                lines: entered.map((l) => ({ receiptLineId: l.id, quantity: quantity(l), lots: resolveLots(lotLine(l)).lots })),
            });
            onSaved(`${result.number} recorded. Stock is updated.`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal size="lg" onClose={onClose} title={`${config.title} ${receipt.number}`} description={config.description}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Go back</Button>
                       <Button variant="danger" type="submit" form="return-form" loading={saving} disabled={!ready}>{config.action}</Button>
                   </>
               )}>
            <form id="return-form" onSubmit={onSubmit} className="grid gap-4">
                {returning && (
                    <SelectField label="Send from" value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}
                                 hint="Where the goods are now.">
                        {options.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>)}
                    </SelectField>
                )}
                {lines.map((l) => (
                    <div key={l.id} className="grid gap-2">
                        <TextField label={`${l.sku} · ${l.productName} (${l.uomCode})`} inputMode="decimal" autoComplete="off"
                                   value={quantities[l.id] ?? ''} onChange={(e) => setQuantities((all) => ({ ...all, [l.id]: e.target.value }))}
                                   hint={problem(l) ?? `At most ${l.returnableQuantity}. Leave empty to skip.`} />
                        {entered.includes(l) && !problem(l) && <LotsField line={lotLine(l)} name={l.sku} onChange={(value) => setLots((all) => ({ ...all, [l.id]: value }))} />}
                    </div>
                ))}
                {returning && order.status !== 'CLOSED' && (
                    <label className="flex items-start gap-3 text-sm text-slate-700">
                        <input type="checkbox" className="mt-0.5 size-4 rounded border-slate-300 accent-indigo-600" checked={replacement}
                               onChange={(e) => setReplacement(e.target.checked)} />
                        <span>
                            <span className="font-medium">The supplier will send a replacement</span>
                            <span className="mt-0.5 block text-xs text-slate-500">The order waits for these goods again.</span>
                        </span>
                    </label>
                )}
                <TextField label="Reason" required maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} placeholder={config.reason} hint="Kept on record." />
                {returning && <TextField label="Supplier's return reference (optional)" maxLength={100} value={reference} onChange={(e) => setReference(e.target.value)} />}
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
