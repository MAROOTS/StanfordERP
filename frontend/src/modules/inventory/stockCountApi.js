import { api } from '@/services/apiClient.js';

const base = (companyId) => `/companies/${companyId}/stock-counts`;

export const getInventorySettings = (companyId) => api(`/companies/${companyId}/inventory/settings`);
export const updateInventorySettings = (companyId, body) => api(`/companies/${companyId}/inventory/settings`, { method: 'PUT', body });

export const listCountWarehouses = (companyId) => api(`${base(companyId)}/warehouses`);
export function listCounts(companyId, { status, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (status) params.set('status', status);
    return api(`${base(companyId)}?${params}`);
}
export const startCount = (companyId, body) => api(base(companyId), { method: 'POST', body });
export const getCount = (companyId, id) => api(`${base(companyId)}/${id}`);

// show: ALL | UNCOUNTED | DIFFERENT | PROBLEM
export function listCountLines(companyId, id, { show = 'ALL', q, page = 0, size = 50 } = {}) {
    const params = new URLSearchParams({ show, page: String(page), size: String(size) });
    if (q) params.set('q', q);
    return api(`${base(companyId)}/${id}/lines?${params}`);
}
export const addCountLine = (companyId, id, productId) => api(`${base(companyId)}/${id}/lines`, { method: 'POST', body: { productId } });
export const recordCountLine = (companyId, id, lineId, body) => api(`${base(companyId)}/${id}/lines/${lineId}`, { method: 'PUT', body });
// action: submit | send-back | cancel | approve
export const countAction = (companyId, id, action, body) => api(`${base(companyId)}/${id}/${action}`, { method: 'POST', body });
