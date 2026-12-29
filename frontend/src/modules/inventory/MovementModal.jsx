import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField } from '@/components/TextField.jsx';
import { listLotChoices, postAdjustment, postIssue, postReceipt, postTransfer } from '@/modules/inventory/inventoryApi.js';
import LotsField from '@/modules/inventory/LotsField.jsx';
import ProductPicker from '@/modules/inventory/ProductPicker.jsx';
import { describeError } from '@/utils/errors.js';
import { newKey } from '@/utils/idempotency.js';
import { resolveLots } from '@/utils/lots.js';
import { checkAmount } from '@/utils/money.js';
import { checkQuantity } from '@/utils/quantity.js';

const MODES = {
    receipt: { title: 'Receive stock', description: 'Add stock that has arrived in a warehouse.', action: 'Receive', post: postReceipt },
    issue: { title: 'Issue stock', description: 'Take stock out of a warehouse.', action: 'Issue', post: postIssue },
    adjustment: { title: 'Adjust stock', description: 'Correct a quantity after a count. A reason is required and is kept on record.', action: 'Adjust', post: postAdjustment },
    transfer: { title: 'Transfer stock', description: 'Move stock between two warehouses of the same company.', action: 'Transfer', post: postTransfer },
};

export default function MovementModal({ mode, company, warehouses, units, onClose, onSaved }) {
    const config = MODES[mode];
    const [product, setProduct] = useState(null);
    const [warehouseId, setWarehouseId] = useState(warehouses[0]?.id ?? '');
    const [toWarehouseId, setToWarehouseId] = useState(warehouses[1]?.id ?? '');
    const [quantity, setQuantity] = useState('');
    const [unitCost, setUnitCost] = useState('');
    const [note, setNote] = useState('');
    const [lotsEntered, setLotsEntered] = useState(undefined);
    const [choices, setChoices] = useState(null);
    const [key] = useState(newKey);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    const tracked = product && product.tracking !== 'NONE';
    const decimals = product?.tracking === 'SERIAL' ? 0 : units.find((u) => u.id === product?.baseUomId)?.decimalPlaces ?? 0;
    const quantityProblem = product && quantity !== '' ? checkQuantity(quantity, decimals, { signed: mode === 'adjustment' }) : null;
    // Only stock coming in has a cost of its own. What goes out is valued at the average.
    const incoming = mode === 'receipt' || (mode === 'adjustment' && !quantity.trim().startsWith('-'));
    const costProblem = incoming && unitCost !== '' ? checkAmount(unitCost, { max: 999999999999, decimals: 6 }) : null;
    // An adjustment downwards is about what is missing or broken, so nothing is suggested there.
    const lotLine = {
        tracking: product?.tracking, quantity: quantityProblem ? '' : quantity.trim().replace('-', ''), decimals,
        choices: incoming ? undefined : choices, suggest: mode !== 'adjustment', value: lotsEntered,
    };
    const { lots, problem: lotsProblem } = resolveLots(lotLine);
    const noteMissing = mode === 'adjustment' && note.trim() === '';
    const ready = product && quantity !== '' && !quantityProblem && !costProblem && !lotsProblem && !noteMissing && warehouseId
        && (mode !== 'transfer' || (toWarehouseId && toWarehouseId !== warehouseId));

    useEffect(() => {
        setLotsEntered(undefined);
        setChoices(null);
        if (!tracked || incoming || !warehouseId) return undefined;
        let cancelled = false;
        listLotChoices(company.id, warehouseId, product.id)
            .then((rows) => !cancelled && setChoices(rows))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id, warehouseId, product?.id, tracked, incoming]);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        const common = { productId: product.id, quantity: quantity.trim(), note: note.trim() || null, lots, idempotencyKey: key };
        try {
            await config.post(company.id, mode === 'transfer'
                ? { ...common, fromWarehouseId: warehouseId, toWarehouseId }
                : { ...common, warehouseId, unitCost: incoming ? unitCost.trim() || null : null });
            onSaved(`${config.action} recorded`);
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    const warehouseOptions = warehouses.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>);

    return (
        <Modal
            onClose={onClose}
            title={config.title}
            description={`${config.description} (${company.name})`}
            footer={(
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button type="submit" form="movement-form" loading={saving} disabled={!ready}>{config.action}</Button>
                </>
            )}
        >
            <form id="movement-form" onSubmit={onSubmit} className="grid gap-4">
                <ProductPicker companyId={company.id} value={product} onChange={setProduct} />
                <SelectField label={mode === 'transfer' ? 'From warehouse' : 'Warehouse'} value={warehouseId}
                             onChange={(e) => setWarehouseId(e.target.value)}>{warehouseOptions}</SelectField>
                {mode === 'transfer' && (
                    <SelectField label="To warehouse" value={toWarehouseId} onChange={(e) => setToWarehouseId(e.target.value)}
                                 hint={toWarehouseId === warehouseId ? 'Choose a different warehouse.' : undefined}>{warehouseOptions}</SelectField>
                )}
                <TextField label={`Quantity${product ? ` (${product.uomCode})` : ''}`} inputMode="decimal" autoComplete="off" value={quantity}
                           onChange={(e) => setQuantity(e.target.value)} placeholder={mode === 'adjustment' ? 'e.g. 5 or -3' : 'e.g. 12'}
                           hint={quantityProblem ?? (product ? (mode === 'adjustment' ? 'Use a minus sign to remove stock. ' : '') + (decimals === 0 ? 'Whole numbers only.' : `Up to ${decimals} decimal places.`) : 'Pick a product first.')} />
                {tracked && <LotsField line={lotLine} name={product.sku} onChange={setLotsEntered} />}
                {incoming && (
                    <TextField label={`Cost per unit${company.baseCurrency ? ` in ${company.baseCurrency}` : ''} (optional)`} inputMode="decimal" autoComplete="off"
                               value={unitCost} onChange={(e) => setUnitCost(e.target.value)} hint={costProblem ?? 'Before tax. Leave empty to use the average cost so far.'} />
                )}
                <TextField label={mode === 'adjustment' ? 'Reason' : 'Note (optional)'} maxLength={300} value={note}
                           onChange={(e) => setNote(e.target.value)} required={mode === 'adjustment'}
                           placeholder={mode === 'adjustment' ? 'e.g. Stocktake 2026-12: 3 damaged' : 'e.g. Delivery note 4471'} />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}