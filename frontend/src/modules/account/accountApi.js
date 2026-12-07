import { api } from '@/services/apiClient.js';

const PUBLIC = { auth: false, tenant: false };

// Public: the caller holds a secret link, not a session.
export const previewInvitation = (token) => api('/auth/invitations/preview', { method: 'POST', body: { token }, ...PUBLIC });
export const acceptInvitation = (body) => api('/auth/invitations/accept', { method: 'POST', body, ...PUBLIC });
export const requestPasswordReset = (email) => api('/auth/password-reset/request', { method: 'POST', body: { email }, ...PUBLIC });
export const confirmPasswordReset = (body) => api('/auth/password-reset/confirm', { method: 'POST', body, ...PUBLIC });

// Authenticated, tenant-scoped.
export const listInvitations = () => api('/invitations');
export const inviteMember = (body) => api('/invitations', { method: 'POST', body });
export const resendInvitation = (id) => api(`/invitations/${id}/resend`, { method: 'POST' });
export const revokeInvitation = (id) => api(`/invitations/${id}`, { method: 'DELETE' });