import { describe, expect, it } from 'vitest';
import { checkAmount, currencyDecimals, groupDigits, orderTotals } from '@/utils/money.js';

const line = (quantity, unitPrice, taxPercent = '0') => ({ quantity, unitPrice, taxPercent });

describe('orderTotals', () => {
    it('matches the server: half up per line, tax on the rounded net', () => {
        expect(orderTotals([line('3', '33.335', '16'), line('0.5', '10')], 2)).toEqual({ net: '105.01', tax: '16.00', total: '121.01' });
    });
    it('never picks up floating-point noise', () => {
        expect(orderTotals([line('1', '0.1'), line('1', '0.2')], 2).total).toBe('0.30');
        expect(orderTotals([line('1', '1.005')], 2).total).toBe('1.01');
        expect(orderTotals([line('999999999', '999999999999')], 2).total).toBe('999999998999000000001.00');
    });
    it('respects currencies without decimals and skips unfinished lines', () => {
        expect(orderTotals([line('1', '10.5'), line('', '5'), line('2', 'abc')], 0).total).toBe('11');
        expect(orderTotals([], 2).total).toBe('0.00');
    });
});

describe('checkAmount', () => {
    it('accepts valid amounts and explains invalid ones', () => {
        expect(checkAmount('12.50', { max: 100, decimals: 2 })).toBeNull();
        expect(checkAmount('100', { max: 100, decimals: 2 })).toBeNull();
        expect(checkAmount('100.01', { max: 100, decimals: 2 })).toMatch(/most allowed/);
        expect(checkAmount('1.234', { max: 100, decimals: 2 })).toMatch(/decimal places/);
        expect(checkAmount('-1', { max: 100, decimals: 2 })).toMatch(/digits/);
        expect(checkAmount('', { max: 100, decimals: 2 })).toMatch(/digits/);
    });
});

it('knows currency decimals and groups digits', () => {
    expect(currencyDecimals('KES')).toBe(2);
    expect(currencyDecimals('JPY')).toBe(0);
    expect(currencyDecimals('nonsense')).toBe(2);
    expect(groupDigits('1234567.5000')).toBe('1,234,567.5000');
    expect(groupDigits('999')).toBe('999');
});
