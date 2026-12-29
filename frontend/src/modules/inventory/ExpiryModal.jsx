import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import { changeLotExpiry } from '@/modules/inventory/inventoryApi.js';
import { describeError } from '@/utils/errors.js';

export default function ExpiryModal({ companyId, lot, onClose, onSaved }) {
    const [expiresOn, setExpiresOn] = useState(lot.expiresOn ?? '');
    const [reason, setReason] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await changeLotExpiry(companyId, lot.id, { expiresOn: expiresOn || null, reason: reason.trim(), version: lot.version });
            onSaved(`Expiry of ${lot.code} changed`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={`Expiry of batch ${lot.code}`} description={`${lot.sku} · ${lot.productName}. This applies to the batch in every warehouse.`}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="expiry-form" loading={saving} disabled={!reason.trim() || expiresOn === (lot.expiresOn ?? '')}>Save</Button>
                   </>
               )}>
            <form id="expiry-form" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Expires" type="date" value={expiresOn} onChange={(e) => setExpiresOn(e.target.value)} hint="The last day it may be sold. Leave empty if it does not expire." />
                <TextField label="Reason" required maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} placeholder="e.g. Label was misread" hint="Kept on record." />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
