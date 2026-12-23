import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import { describeError } from '@/utils/errors.js';

/** Asks why an order is being cancelled or closed. `submit` gets the reason; a failure stays in the dialog. */
export default function EndOrderModal({ title, description, action, submit, onClose }) {
    const [reason, setReason] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await submit(reason.trim());
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={title} description={description}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Go back</Button>
                       <Button variant="danger" type="submit" form="end-order" loading={saving} disabled={!reason.trim()}>{action}</Button>
                   </>
               )}>
            <form id="end-order" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Reason" required maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} hint="Kept on record." />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
