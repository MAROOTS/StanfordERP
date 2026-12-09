import { api } from '@/services/apiClient.js';

export const listCompanies = () => api('/companies');
export const createCompany = (body) => api('/companies', { method: 'POST', body });
export const getCompany = (id) => api(`/companies/${id}`);
// kind: branches | departments | cost-centers | warehouses
export const listUnits = (companyId, kind) => api(`/companies/${companyId}/${kind}`);
export const createUnit = (companyId, kind, body) => api(`/companies/${companyId}/${kind}`, { method: 'POST', body });
