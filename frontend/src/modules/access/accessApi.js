import { api } from '@/services/apiClient.js';

export const listPermissions = () => api('/permissions');

export const listRoles = () => api('/roles');
export const createRole = (body) => api('/roles', { method: 'POST', body });
export const updateRole = (id, body) => api(`/roles/${id}`, { method: 'PUT', body });
export const deleteRole = (id) => api(`/roles/${id}`, { method: 'DELETE' });

export const listMembers = () => api('/members');
export const addMember = (body) => api('/members', { method: 'POST', body });
export const setMemberRoles = (id, roleIds) => api(`/members/${id}/roles`, { method: 'PUT', body: { roleIds } });
export const setMemberStatus = (id, status) => api(`/members/${id}/status`, { method: 'PUT', body: { status } });
export const removeMember = (id) => api(`/members/${id}`, { method: 'DELETE' });