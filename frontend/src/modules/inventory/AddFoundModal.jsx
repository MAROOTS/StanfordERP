import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import ProductPicker from '@/modules/inventory/ProductPicker.jsx';
import { addCountLine } from '@/modules/inventory/stockCountApi.js';
import { describeError } from '@/utils/errors.js';

export default function AddFoundModal({ count, onClose, onAdded }) {
    const [product, setProduct] = useState(null);
    const [lotCode, setLotCode] = useState('');
    const [expiresOn, setExpiresOn] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    const batch = product?.tracking === 'BATCH';
    const tracked = batch || product?.tracking === 'SERIAL';

    async function add() {
        setSaving(true);
        setError(null);
        try {
            onAdded(await addCountLine(count.companyId, count.id, {
                productId: product.id, lotCode: tracked ? lotCode.trim() : null, expiresOn: batch ? expiresOn || null : null,
            }));
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title="Add a product to the sheet" description="For goods on the shelf that the system says are not here."
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button loading={saving} disabled={!product || (tracked && !lotCode.trim())} onClick={add}>Add to sheet</Button>
                   </>
               )}>
            <div className="grid gap-4">
                <ProductPicker companyId={count.companyId} value={product} onChange={setProduct} />
                {tracked && <TextField label={batch ? 'Batch number' : 'Serial number'} required maxLength={60} autoComplete="off" value={lotCode} onChange={(e) => setLotCode(e.target.value)} />}
                {batch && <TextField label="Expires (optional)" type="date" value={expiresOn} onChange={(e) => setExpiresOn(e.target.value)} hint="Only needed for a batch the system does not know yet." />}
                <ErrorText>{error}</ErrorText>
            </div>
        </Modal>
    );
}
