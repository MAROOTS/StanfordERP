import { api } from '@/services/apiClient.js';

export const listCompanies = () => api('/companies');
export const createCompany = (body) => api('/companies', { method: 'POST', body });