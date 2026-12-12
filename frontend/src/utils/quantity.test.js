import { describe, expect, it } from 'vitest';
import { checkQuantity } from '@/utils/quantity.js';

describe('checkQuantity', () => {
    it('accepts valid quantities for the unit precision', () => {
        expect(checkQuantity('12', 0)).toBeNull();
        expect(checkQuantity('2.5', 3)).toBeNull();
        expect(checkQuantity('0.001', 3)).toBeNull();
        expect(checkQuantity('-4', 0, { signed: true })).toBeNull();
    });

    it('rejects empty, malformed and zero values', () => {
        expect(checkQuantity('', 0)).toMatch(/Enter/);
        expect(checkQuantity('abc', 0)).toMatch(/digits/);
        expect(checkQuantity('1e3', 0)).toMatch(/digits/);
        expect(checkQuantity('0', 0)).toMatch(/zero/);
        expect(checkQuantity('0.000', 3)).toMatch(/zero/);
    });

    it('rejects too many decimals for the unit', () => {
        expect(checkQuantity('1.5', 0)).toMatch(/whole numbers/);
        expect(checkQuantity('1.2345', 3)).toMatch(/at most 3/);
    });

    it('only allows a minus sign where the quantity is signed', () => {
        expect(checkQuantity('-1', 0)).toMatch(/positive/);
        expect(checkQuantity('-1', 0, { signed: true })).toBeNull();
    });

    it('rejects absurdly large quantities', () => {
        expect(checkQuantity('1234567890', 0)).toMatch(/too large/);
        expect(checkQuantity('999999999', 0)).toBeNull();
    });
});