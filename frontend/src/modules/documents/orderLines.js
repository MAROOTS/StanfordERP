import { newKey } from '@/utils/idempotency.js';
import { checkAmount } from '@/utils/money.js';
import { checkQuantity } from '@/utils/quantity.js';

// The lines of an order while it is being typed. Purchase and sales orders share them.
export const blankLine = () => ({ key: newKey(), product: null, quantity: '', unitPrice: '', taxPercent: '0', description: '' });

export const lineFrom = (l) => ({
    key: l.id,
    product: { id: l.productId, sku: l.sku, name: l.productName, uomCode: l.uomCode, baseUomId: l.baseUomId },
    quantity: l.quantity,
    unitPrice: l.unitPrice,
    taxPercent: l.taxPercent,
    description: l.description ?? '',
});

// An empty price is sent as null, which means the price on the customer's price list.
export const lineBody = (l) => ({
    productId: l.product.id,
    description: l.description.trim() || null,
    quantity: l.quantity.trim(),
    unitPrice: l.unitPrice.trim() || null,
    taxPercent: l.taxPercent.trim(),
});

export const decimalsOf = (product, units) => units.find((u) => u.id === product?.baseUomId)?.decimalPlaces ?? 0;

// Fields left empty are not reported as problems; lineReady is what insists on them.
export function lineProblems(l, units) {
    return {
        quantity: l.product && l.quantity !== '' ? checkQuantity(l.quantity, decimalsOf(l.product, units)) : null,
        unitPrice: l.unitPrice !== '' ? checkAmount(l.unitPrice, { max: 999999999999, decimals: 6 }) : null,
        taxPercent: checkAmount(l.taxPercent, { max: 100, decimals: 4 }),
    };
}

export function lineReady(l, units, { priceOptional = false } = {}) {
    return Boolean(l.product) && l.quantity !== '' && (priceOptional || l.unitPrice !== '')
        && Object.values(lineProblems(l, units)).every((p) => !p);
}
