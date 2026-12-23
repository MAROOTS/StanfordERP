import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField from '@/components/TextField.jsx';
import ProductPicker from '@/modules/inventory/ProductPicker.jsx';
import { setPrice } from '@/modules/sales/salesApi.js';
import { describeError } from '@/utils/errors.js';
import { checkAmount } from '@/utils/money.js';

/** Sets the price of a product. With `price` it changes that one. */
export default function PriceModal({ company, list, price, onClose, onSaved }) {
    const [product, setProduct] = useState(price ? { id: price.productId, sku: price.sku, name: price.productName, uomCode: price.uomCode } : null);
    const [amount, setAmount] = useState(price?.unitPrice ?? '');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const problem = amount !== '' ? checkAmount(amount, { max: 999999999999, decimals: 6 }) : null;

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await setPrice(company.id, list.id, product.id, amount.trim());
            onSaved(`Price of ${product.sku} saved`);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={price ? 'Change price' : 'Set a price'} description={`${list.code} · ${list.name}. Existing orders keep their price.`}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="price-form" loading={saving} disabled={!product || amount === '' || Boolean(problem)}>Save price</Button>
                   </>
               )}>
            <form id="price-form" onSubmit={onSubmit} className="grid gap-4">
                {price
                    ? <p className="text-sm text-slate-700"><span className="font-mono text-xs font-semibold">{price.sku}</span> {price.productName}</p>
                    : <ProductPicker companyId={company.id} value={product} onChange={setProduct} />}
                <TextField label={`Price in ${list.currency}${product ? ` per ${product.uomCode}` : ''}`} required inputMode="decimal" autoComplete="off"
                           value={amount} onChange={(e) => setAmount(e.target.value)} hint={problem ?? 'Before tax'} />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
