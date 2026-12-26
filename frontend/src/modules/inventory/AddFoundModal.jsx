import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import ProductPicker from '@/modules/inventory/ProductPicker.jsx';
import { addCountLine } from '@/modules/inventory/stockCountApi.js';
import { describeError } from '@/utils/errors.js';

export default function AddFoundModal({ count, onClose, onAdded }) {
    const [product, setProduct] = useState(null);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function add() {
        setSaving(true);
        setError(null);
        try {
            onAdded(await addCountLine(count.companyId, count.id, product.id));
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
                       <Button loading={saving} disabled={!product} onClick={add}>Add to sheet</Button>
                   </>
               )}>
            <div className="grid gap-4">
                <ProductPicker companyId={count.companyId} value={product} onChange={setProduct} />
                <ErrorText>{error}</ErrorText>
            </div>
        </Modal>
    );
}
