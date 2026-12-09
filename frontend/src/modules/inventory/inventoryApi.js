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