import { api } from '@/services/apiClient.js';

// Platform operators are not members of the organizations they provision: these calls carry no tenant.
export const listTenants = () => api('/platform/tenants', { tenant: false });
export const provisionTenant = (body) => api('/platform/tenants', { method: 'POST', body, tenant: false });
export const setTenantStatus = (id, status) => api(`/platform/tenants/${id}/status`, { method: 'PUT', body: { status }, tenant: false });