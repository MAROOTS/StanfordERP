import {
    Boxes, Building2, ClipboardCheck, ClipboardList, Coins, Contact, Globe, LayoutDashboard, Package, Ruler, ScrollText, ShieldCheck, ShoppingCart, Tags, Truck, Users,
} from 'lucide-react';

// An item with a `permission` is only shown to users who hold it. Hiding is a courtesy:
// the API enforces every permission regardless.
export const NAV_GROUPS = [
    {
        label: 'Workspace',
        items: [
            { to: '/', label: 'Dashboard', icon: LayoutDashboard, end: true, description: 'Your organization at a glance' },
        ],
    },
    {
        label: 'Organization',
        items: [
            { to: '/companies', label: 'Companies', icon: Building2, permission: 'organization.company.read',
                description: 'Legal entities, branches and warehouses' },
        ],
    },
    {
        label: 'Inventory',
        items: [
            { to: '/inventory/products', label: 'Products', icon: Package, permission: 'inventory.product.read',
                description: 'The catalogue of goods and services' },
            { to: '/inventory/stock', label: 'Stock', icon: Boxes, permission: 'inventory.stock.read',
                description: 'On-hand quantities and every stock movement' },
            { to: '/inventory/counts', label: 'Stock counts', icon: ClipboardCheck, permission: 'inventory.count.read',
                description: 'Checking the shelves against the system' },
            { to: '/inventory/value', label: 'Stock value', icon: Coins, permission: 'inventory.cost.read',
                description: 'What the stock on hand cost' },
            { to: '/inventory/units', label: 'Units of measure', icon: Ruler, permission: 'inventory.product.read',
                description: 'How products are counted' },
        ],
    },
    {
        label: 'Sales',
        items: [
            { to: '/sales/orders', label: 'Sales orders', icon: ShoppingCart, permission: 'sales.order.read',
                description: 'Quotations, orders and shipments' },
            { to: '/sales/customers', label: 'Customers', icon: Contact, permission: 'sales.customer.read',
                description: 'Who the company sells to' },
            { to: '/sales/price-lists', label: 'Price lists', icon: Tags, permission: 'sales.price.read',
                description: 'What the company charges' },
        ],
    },
    {
        label: 'Purchasing',
        items: [
            { to: '/purchasing/orders', label: 'Purchase orders', icon: ClipboardList, permission: 'procurement.order.read',
                description: 'What has been ordered and received' },
            { to: '/purchasing/suppliers', label: 'Suppliers', icon: Truck, permission: 'procurement.supplier.read',
                description: 'Who the company buys from' },
        ],
    },
    {
        label: 'Administration',
        items: [
            { to: '/members', label: 'Members', icon: Users, permission: 'identity.member.read',
                description: 'Who can sign in to this organization' },
            { to: '/roles', label: 'Roles & access', icon: ShieldCheck, permission: 'identity.role.read',
                description: 'What each role is allowed to do' },
            { to: '/audit', label: 'Audit trail', icon: ScrollText, permission: 'platform.audit.read',
                description: 'A record of every change' },
        ],
    },
    {
        label: 'Platform',
        items: [
            { to: '/platform/tenants', label: 'Organizations', icon: Globe, operatorOnly: true,
                description: 'Provision and manage customer organizations' },
        ],
    },
];

// One rule for the sidebar and the dashboard tiles.
export function isVisible(item, { can, user }) {
    if (item.operatorOnly) return Boolean(user?.platformOperator);
    return !item.permission || can(item.permission);
}
