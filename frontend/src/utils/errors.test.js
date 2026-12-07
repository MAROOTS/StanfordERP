import { describe, expect, it } from 'vitest';
import { ApiError } from '@/services/apiClient.js';
import { describeError } from '@/utils/errors.js';

describe('describeError', () => {
    it('prefers a known business-rule code over the status', () => {
        expect(describeError(new ApiError(409, { error: 'last_admin' }))).toMatch(/administrator/);
        expect(describeError(new ApiError(403, { error: 'cannot_grant' }))).toMatch(/hold yourself/);
    });

    it('falls back to the status', () => {
        expect(describeError(new ApiError(403, { error: 'forbidden' }))).toMatch(/permission/);
        expect(describeError(new ApiError(409, { error: 'something_new' }))).toMatch(/conflicts/);
    });

    it('treats non-API errors as a connectivity problem', () => {
        expect(describeError(new TypeError('failed to fetch'))).toMatch(/Cannot reach the server/);
    });
});