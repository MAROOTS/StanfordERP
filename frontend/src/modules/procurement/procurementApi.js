import { api } from '@/services/apiClient.js';

export function listSuppliers(companyId, { q, status = 'ACTIVE', page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ status, page: String(page), size: String(size) });
    if (q) params.set('q', q);
    return api(`/companies/${companyId}/suppliers?${params}`);
}

export const createSupplier = (companyId, body) => api(`/companies/${companyId}/suppliers`, { method: 'POST', body });
export const updateSupplier = (companyId, id, body) => api(`/companies/${companyId}/suppliers/${id}`, { method: 'PUT', body });