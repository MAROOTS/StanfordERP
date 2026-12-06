import { ApiError } from '@/services/apiClient.js';

export function describeError(err) {
    if (!(err instanceof ApiError)) {
        return 'Cannot reach the server. Check your connection and try again.';
    }
    switch (err.status) {
        case 400: return 'Some fields are invalid. Please check them and try again.';
        case 401: return 'Your session has expired. Please sign in again.';
        case 403: return 'You do not have permission to do that.';
        case 404: return 'That record was not found.';
        case 409: return 'A record with that code already exists.';
        case 422: return 'A referenced record is invalid.';
        default: return 'Something went wrong. Please try again.';
    }
}