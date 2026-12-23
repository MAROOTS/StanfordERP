import { api } from '@/services/apiClient.js';

export function listSuppliers(companyId, { q, status = 'ACTIVE', page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ status, page: String(page), size: String(size) });
    if (q) params.set('q', q);
    return api(`/companies/${companyId}/suppliers?${params}`);
}

export const createSupplier = (companyId, body) => api(`/companies/${companyId}/suppliers`, { method: 'POST', body });
export const updateSupplier = (companyId, id, body) => api(`/companies/${companyId}/suppliers/${id}`, { method: 'PUT', body });

// ---- purchase orders ----
const orders = (companyId) => `/companies/${companyId}/purchase-orders`;

export function listOrders(companyId, { q, status, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (q) params.set('q', q);
    if (status) params.set('status', status);
    return api(`${orders(companyId)}?${params}`);
}

export const getOrder = (companyId, id) => api(`${orders(companyId)}/${id}`);
export const createOrder = (companyId, body) => api(orders(companyId), { method: 'POST', body });
export const updateOrder = (companyId, id, body) => api(`${orders(companyId)}/${id}`, { method: 'PUT', body });
// action: approve | cancel | close
export const orderAction = (companyId, id, action, body) => api(`${orders(companyId)}/${id}/${action}`, { method: 'POST', body });
export const receiveOrder = (companyId, id, body) => api(`${orders(companyId)}/${id}/receipts`, { method: 'POST', body });
// Corrects a receipt or returns its goods, depending on body.kind.
export const returnGoods = (companyId, id, receiptId, body) => api(`${orders(companyId)}/${id}/receipts/${receiptId}/returns`, { method: 'POST', body });

export const listPurchasingWarehouses = (companyId) => api(`/companies/${companyId}/purchasing/warehouses`);
export const getPurchasingSettings = (companyId) => api(`/companies/${companyId}/purchasing/settings`);
export const updatePurchasingSettings = (companyId, body) => api(`/companies/${companyId}/purchasing/settings`, { method: 'PUT', body });
