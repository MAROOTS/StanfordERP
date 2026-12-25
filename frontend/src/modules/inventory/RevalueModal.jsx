import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import { revalueStock } from '@/modules/inventory/inventoryApi.js';
import { describeError } from '@/utils/errors.js';
import { checkAmount, currencyDecimals, groupDigits, orderTotals } from '@/utils/money.js';

export default function RevalueModal({ companyId, currency, item, onClose, onSaved }) {
    const [unitCost, setUnitCost] = useState('');
    const [note, setNote] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const problem = unitCost !== '' ? checkAmount(unitCost, { max: 999999999999, decimals: 6 }) : null;
    const ready = unitCost !== '' && !problem && note.trim() !== '';
    const next = unitCost !== '' && !problem
        ? orderTotals([{ quantity: item.quantity, unitPrice: unitCost, taxPercent: '0' }], currencyDecimals(currency)).total : null;

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await revalueStock(companyId, item.productId, { unitCost: unitCost.trim(), note: note.trim() });
            onSaved(`${item.sku} revalued`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={`Change the cost of ${item.sku}`}
               description={`${item.quantity} ${item.uomCode} on hand, worth ${groupDigits(item.value)} ${currency}. Past movements keep their cost.`}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="revalue-form" loading={saving} disabled={!ready}>Change cost</Button>
                   </>
               )}>
            <form id="revalue-form" onSubmit={onSubmit} className="grid gap-4">
                <TextField label={`New cost in ${currency} per ${item.uomCode}`} required inputMode="decimal" autoComplete="off" value={unitCost}
                           onChange={(e) => setUnitCost(e.target.value)}
                           hint={problem ?? (next ? `The stock will be worth ${groupDigits(next)} ${currency}.` : 'Before tax')} />
                <TextField label="Reason" required maxLength={300} value={note} onChange={(e) => setNote(e.target.value)}
                           placeholder="e.g. Opening cost from the old system" hint="Kept on record." />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
