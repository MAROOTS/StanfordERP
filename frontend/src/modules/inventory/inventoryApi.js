import { api } from '@/services/apiClient.js';

// Units of measure belong to the whole organization.
export const listUnitsOfMeasure = () => api('/units-of-measure');
export const createUnitOfMeasure = (body) => api('/units-of-measure', { method: 'POST', body });
export const updateUnitOfMeasure = (id, body) => api(`/units-of-measure/${id}`, { method: 'PUT', body });
export const addDefaultUnits = () => api('/units-of-measure/defaults', { method: 'POST' });

// Categories and products belong to one company.
export const listCategories = (companyId) => api(`/companies/${companyId}/product-categories`);
export const createCategory = (companyId, body) => api(`/companies/${companyId}/product-categories`, { method: 'POST', body });

export function listProducts(companyId, { q, status = 'ACTIVE', categoryId, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ status, page: String(page), size: String(size) });
    if (q) params.set('q', q);
    if (categoryId) params.set('categoryId', categoryId);
    return api(`/companies/${companyId}/products?${params}`);
}
export const createProduct = (companyId, body) => api(`/companies/${companyId}/products`, { method: 'POST', body });
export const updateProduct = (companyId, id, body) => api(`/companies/${companyId}/products/${id}`, { method: 'PUT', body });


// ---- stock ledger (all per company) ----
export const listStockWarehouses = (companyId) => api(`/companies/${companyId}/stock/warehouses`);

export function listBalances(companyId, { warehouseId, q, includeZero = false, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size), includeZero: String(includeZero) });
    if (warehouseId) params.set('warehouseId', warehouseId);
    if (q) params.set('q', q);
    return api(`/companies/${companyId}/stock/balances?${params}`);
}

export function listMovements(companyId, { warehouseId, type, productId, lotId, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (warehouseId) params.set('warehouseId', warehouseId);
    if (type) params.set('type', type);
    if (productId) params.set('productId', productId);
    if (lotId) params.set('lotId', lotId);
    return api(`/companies/${companyId}/stock/movements?${params}`);
}

export const postReceipt = (companyId, body) => api(`/companies/${companyId}/stock/receipts`, { method: 'POST', body });
export const postIssue = (companyId, body) => api(`/companies/${companyId}/stock/issues`, { method: 'POST', body });
export const postAdjustment = (companyId, body) => api(`/companies/${companyId}/stock/adjustments`, { method: 'POST', body });
export const postTransfer = (companyId, body) => api(`/companies/${companyId}/stock/transfers`, { method: 'POST', body });
export const reconcileStock = (companyId) => api(`/companies/${companyId}/stock/reconciliation`);

// ---- batches and serial numbers ----
// expiringWithin: days from today; -1 for what has expired already
export function listLots(companyId, { warehouseId, q, expiringWithin, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (warehouseId) params.set('warehouseId', warehouseId);
    if (q) params.set('q', q);
    if (expiringWithin) params.set('expiringWithin', expiringWithin);
    return api(`/companies/${companyId}/stock/lots?${params}`);
}
export const listLotChoices = (companyId, warehouseId, productId) => api(`/companies/${companyId}/stock/lots/choices?warehouseId=${warehouseId}&productId=${productId}`);
export const changeLotExpiry = (companyId, id, body) => api(`/companies/${companyId}/stock/lots/${id}/expiry`, { method: 'PUT', body });

// ---- what stock is worth ----
export function listStockValues(companyId, { q, page = 0, size = 25 } = {}) {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (q) params.set('q', q);
    return api(`/companies/${companyId}/stock/valuation?${params}`);
}
export const listValueEntries = (companyId, productId, { page = 0, size = 25 } = {}) => api(`/companies/${companyId}/stock/valuation/${productId}/entries?page=${page}&size=${size}`);
export const revalueStock = (companyId, productId, body) => api(`/companies/${companyId}/stock/valuation/${productId}/revaluation`, { method: 'POST', body });
export const reconcileStockValues = (companyId) => api(`/companies/${companyId}/stock/valuation/reconciliation`);
