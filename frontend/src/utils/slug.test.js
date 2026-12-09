import { describe, expect, it } from 'vitest';
import { slugify } from '@/utils/slug.js';

describe('slugify', () => {
    it('lowercases and joins words with dashes', () => {
        expect(slugify('Acme Trading Ltd.')).toBe('acme-trading-ltd');
    });

    it('strips accents and symbols', () => {
        expect(slugify('Café & Co. — Nairobi')).toBe('cafe-co-nairobi');
    });

    it('never starts or ends with a dash and stays within 63 characters', () => {
        expect(slugify('  --Hello--  ')).toBe('hello');
        expect(slugify('a'.repeat(100))).toHaveLength(63);
    });
});