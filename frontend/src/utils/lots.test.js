import { describe, expect, it } from 'vitest';
import { parseSerials, resolveLots, suggestLots } from '@/utils/lots.js';

const stock = [
    { code: 'GONE', expired: true, onHand: '9' },
    { code: 'SOON', expired: false, onHand: '0.300' },
    { code: 'LATE', expired: false, onHand: '5.000' },
];

describe('parseSerials', () => {
    it('takes lines, commas and stray blanks, in capitals', () => {
        expect(parseSerials(' sn-1\nSN 2,sn-3;\r\n\n')).toEqual(['SN-1', 'SN 2', 'SN-3']);
    });
});

describe('suggestLots', () => {
    it('takes the first that is still good, exactly', () => {
        expect(suggestLots(stock, '0.4')).toEqual({ SOON: '0.3', LATE: '0.1' });
        expect(suggestLots(stock, '0.1')).toEqual({ SOON: '0.1' });
        expect(suggestLots(stock, '10')).toEqual({ SOON: '0.3', LATE: '5' });
    });
});

describe('resolveLots', () => {
    it('has nothing to say about products that are not tracked', () => {
        expect(resolveLots({ tracking: 'NONE', quantity: '5' })).toEqual({ lots: undefined, problem: null });
    });

    it('waits for the stock and for the quantity', () => {
        expect(resolveLots({ tracking: 'BATCH', quantity: '5', choices: null }).problem).toMatch(/Loading/);
        expect(resolveLots({ tracking: 'BATCH', quantity: '', decimals: 0 }).problem).toMatch(/quantity first/);
    });

    it('wants as many serial numbers as units, each once and in stock', () => {
        const line = { tracking: 'SERIAL', quantity: '2', decimals: 0 };
        expect(resolveLots({ ...line, value: { text: 'a\nb' } })).toEqual({ lots: [{ code: 'A' }, { code: 'B' }], problem: null });
        expect(resolveLots({ ...line, value: { text: 'a' } }).problem).toBe('1 of 2 serial numbers entered.');
        expect(resolveLots({ ...line, value: { text: 'a,A' } }).problem).toMatch(/twice/);
        expect(resolveLots({ ...line, choices: [{ code: 'A', onHand: '1' }], value: { text: 'a,b' } }).problem).toMatch(/^B is not/);
        expect(resolveLots({ ...line, quantity: '501', value: { text: Array.from({ length: 501 }, (_, i) => `S${i}`).join('\n') } }).problem).toMatch(/At most 500/);
    });

    it('gives a single incoming batch the whole quantity', () => {
        const line = { tracking: 'BATCH', quantity: '2.5', decimals: 3 };
        expect(resolveLots(line).problem).toMatch(/batch number/);
        expect(resolveLots({ ...line, value: { rows: [{ code: 'b1', expiresOn: '2030-01-31', quantity: '' }] } }))
            .toEqual({ lots: [{ code: 'B1', expiresOn: '2030-01-31', quantity: '2.5' }], problem: null });
    });

    it('insists that several batches add up', () => {
        const rows = [{ code: 'b1', expiresOn: '', quantity: '0.1' }, { code: 'b2', expiresOn: '', quantity: '0.2' }];
        const line = { tracking: 'BATCH', quantity: '0.3', decimals: 3, value: { rows } };
        expect(resolveLots(line).problem).toBeNull();
        expect(resolveLots({ ...line, quantity: '0.4' }).problem).toBe('The batches add up to 0.3, not 0.4.');
        expect(resolveLots({ ...line, value: { rows: [rows[0], { ...rows[1], code: 'B1' }] } }).problem).toMatch(/twice/);
        expect(resolveLots({ ...line, value: { rows: [rows[0], { ...rows[1], quantity: 'x' }] } }).problem).toMatch(/^Batch B2: Use digits/);
    });

    it('suggests what goes out, and checks what was changed', () => {
        const line = { tracking: 'BATCH', quantity: '1', decimals: 3, choices: stock, suggest: true };
        expect(resolveLots(line)).toEqual({ lots: [{ code: 'SOON', quantity: '0.3' }, { code: 'LATE', quantity: '0.7' }], problem: null });
        expect(resolveLots({ ...line, suggest: false }).problem).toMatch(/add up to 0, not 1/);
        expect(resolveLots({ ...line, value: { amounts: { SOON: '1' } } }).problem).toBe('Batch SOON has only 0.300.');
        expect(resolveLots({ ...line, value: { amounts: { SOON: '0', LATE: '1' } } })).toEqual({ lots: [{ code: 'LATE', quantity: '1' }], problem: null });
    });
});
