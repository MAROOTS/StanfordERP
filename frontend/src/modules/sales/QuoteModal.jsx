import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import { salesOrderAction } from '@/modules/sales/salesApi.js';
import { describeError } from '@/utils/errors.js';

export default function QuoteModal({ order, onClose, onDone }) {
    const [validUntil, setValidUntil] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            const quoted = await salesOrderAction(order.companyId, order.id, 'quote', { version: order.version, validUntil });
            onDone(quoted, `Quotation ${quoted.quoteNumber} recorded`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={`Quote ${order.number}`} description="Freezes the prices and gives them a quotation number. Stock is not reserved."
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="quote-form" loading={saving} disabled={!validUntil}>Quote</Button>
                   </>
               )}>
            <form id="quote-form" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Valid until" type="date" required value={validUntil} onChange={(e) => setValidUntil(e.target.value)}
                           hint="After this day it cannot be confirmed without quoting again." />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
