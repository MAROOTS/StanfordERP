import { describe, expect, it } from 'vitest';
import { passwordIsAcceptable, passwordRules } from '@/utils/password.js';

describe('password policy', () => {
    it('accepts a long, varied password', () => {
        expect(passwordIsAcceptable('Correct-Horse-9', 'ada@example.com')).toBe(true);
    });

    it('rejects short passwords', () => {
        expect(passwordIsAcceptable('Short-1', '')).toBe(false);
        expect(passwordRules('Short-1').find((r) => r.id === 'length').ok).toBe(false);
    });

    it('rejects the email address or its local part', () => {
        expect(passwordIsAcceptable('ada.lovelace@example.com', 'ada.lovelace@example.com')).toBe(false);
        expect(passwordIsAcceptable('ada.lovelace', 'ada.lovelace@example.com')).toBe(false);
    });

    it('rejects a single repeated character and passwords over 72 bytes', () => {
        expect(passwordIsAcceptable('aaaaaaaaaaaaaaaa', '')).toBe(false);
        expect(passwordIsAcceptable('Ab1-'.repeat(19), '')).toBe(false); // 76 bytes
    });
});