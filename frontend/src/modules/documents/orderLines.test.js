import { describe, expect, it } from 'vitest';
import { blankLine, lineBody, lineProblems, lineReady } from '@/modules/documents/orderLines.js';

const units = [{ id: 'pcs', decimalPlaces: 0 }, { id: 'kg', decimalPlaces: 3 }];
const line = (patch) => ({ ...blankLine(), product: { id: 'p', baseUomId: 'kg' }, quantity: '1.5', unitPrice: '2', ...patch });

describe('order lines', () => {
    it('are ready once product, quantity and price are valid', () => {
        expect(lineReady(blankLine(), units)).toBe(false);
        expect(lineReady(line(), units)).toBe(true);
        expect(lineReady(line({ quantity: '' }), units)).toBe(false);
        expect(lineReady(line({ taxPercent: '101' }), units)).toBe(false);
    });

    it('follow the decimals of the unit', () => {
        expect(lineProblems(line({ product: { id: 'p', baseUomId: 'pcs' } }), units).quantity).toMatch(/whole numbers/);
        expect(lineProblems(line({ quantity: '1.2345' }), units).quantity).toMatch(/3 decimal/);
    });

    it('may leave the price to a price list only where that is allowed', () => {
        const noPrice = line({ unitPrice: '' });
        expect(lineReady(noPrice, units)).toBe(false);
        expect(lineReady(noPrice, units, { priceOptional: true })).toBe(true);
        expect(lineReady(line({ unitPrice: 'x' }), units, { priceOptional: true })).toBe(false);
        expect(lineBody(noPrice).unitPrice).toBeNull();
    });
});
