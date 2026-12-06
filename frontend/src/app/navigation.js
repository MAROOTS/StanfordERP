import { Building2, LayoutDashboard, ScrollText } from 'lucide-react';

// A nav item with a `permission` is only shown to users who hold it. Hiding is a courtesy:
// the API enforces every permission regardless.
export const NAV_ITEMS = [
    { to: '/', label: 'Dashboard', icon: LayoutDashboard, end: true },
    { to: '/companies', label: 'Companies', icon: Building2, permission: 'organization.company.read' },
    { to: '/audit', label: 'Audit trail', icon: ScrollText, permission: 'platform.audit.read' },
];