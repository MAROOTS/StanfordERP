import { api } from '@/services/apiClient.js';

export function listAuditEvents({ entityType, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (entityType) params.set('entityType', entityType);
    return api(`/audit-events?${params}`);
}