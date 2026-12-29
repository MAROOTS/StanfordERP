import { api } from '@/services/apiClient.js';

const base = (companyId) => `/companies/${companyId}`;

function query(params) {
    const search = new URLSearchParams();
    Object.entries(params).forEach(([k, v]) => v !== undefined && v !== '' && v !== false && search.set(k, String(v)));
    return search;
}

// ---- customers and price lists ----
export const listCustomers = (companyId, { q, status = 'ACTIVE', page = 0, size = 25 } = {}) => api(`${base(companyId)}/customers?${query({ q, status, page, size })}`);
export const createCustomer = (companyId, body) => api(`${base(companyId)}/customers`, { method: 'POST', body });
export const updateCustomer = (companyId, id, body) => api(`${base(companyId)}/customers/${id}`, { method: 'PUT', body });

const lists = (companyId) => `${base(companyId)}/price-lists`;
export const listPriceLists = (companyId) => api(lists(companyId));
export const createPriceList = (companyId, body) => api(lists(companyId), { method: 'POST', body });
export const updatePriceList = (companyId, id, body) => api(`${lists(companyId)}/${id}`, { method: 'PUT', body });
export const listPrices = (companyId, id, { q, page = 0, size = 25 } = {}) => api(`${lists(companyId)}/${id}/prices?${query({ q, page, size })}`);
export const setPrice = (companyId, id, productId, unitPrice) => api(`${lists(companyId)}/${id}/prices/${productId}`, { method: 'PUT', body: { unitPrice } });
export const removePrice = (companyId, id, productId) => api(`${lists(companyId)}/${id}/prices/${productId}`, { method: 'DELETE' });

// ---- sales orders ----
const orders = (companyId) => `${base(companyId)}/sales-orders`;
export const listSalesWarehouses = (companyId) => api(`${base(companyId)}/sales/warehouses`);
export const listSalesOrders = (companyId, { q, status, backordered, page = 0, size = 25 } = {}) => api(`${orders(companyId)}?${query({ q, status, backordered, page, size })}`);
export const getSalesOrder = (companyId, id) => api(`${orders(companyId)}/${id}`);
export const createSalesOrder = (companyId, body) => api(orders(companyId), { method: 'POST', body });
export const updateSalesOrder = (companyId, id, body) => api(`${orders(companyId)}/${id}`, { method: 'PUT', body });
// action: quote | revise | confirm | reserve | cancel | close
export const salesOrderAction = (companyId, id, action, body) => api(`${orders(companyId)}/${id}/${action}`, { method: 'POST', body });
export const listShippableLots = (companyId, id, lineId) => api(`${orders(companyId)}/${id}/lines/${lineId}/lots`);
export const shipOrder = (companyId, id, body) => api(`${orders(companyId)}/${id}/shipments`, { method: 'POST', body });
