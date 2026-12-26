import { BrowserRouter, Route, Routes } from 'react-router-dom';
import { ToastProvider } from '@/contexts/ToastContext.jsx';
import { AuthProvider } from '@/contexts/AuthContext.jsx';
import Card from '@/components/Card.jsx';
import OperatorOnly from '@/components/OperatorOnly.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ProtectedRoute from '@/components/ProtectedRoute.jsx';
import RequirePermission from '@/components/RequirePermission.jsx';
import AppLayout from '@/layouts/AppLayout.jsx';
import MembersPage from '@/modules/access/MembersPage.jsx';
import RolesPage from '@/modules/access/RolesPage.jsx';
import AuditPage from '@/modules/audit/AuditPage.jsx';
import AcceptInvitePage from '@/modules/account/AcceptInvitePage.jsx';
import ForgotPasswordPage from '@/modules/account/ForgotPasswordPage.jsx';
import ResetPasswordPage from '@/modules/account/ResetPasswordPage.jsx';
import LoginPage from '@/modules/auth/LoginPage.jsx';
import TenantPickerPage from '@/modules/auth/TenantPickerPage.jsx';
import DashboardPage from '@/modules/dashboard/DashboardPage.jsx';
import ProductsPage from '@/modules/inventory/ProductsPage.jsx';
import StockCountPage from '@/modules/inventory/StockCountPage.jsx';
import StockCountsPage from '@/modules/inventory/StockCountsPage.jsx';
import StockPage from '@/modules/inventory/StockPage.jsx';
import StockValuePage from '@/modules/inventory/StockValuePage.jsx';
import UnitsPage from '@/modules/inventory/UnitsPage.jsx';
import NewOrderPage from '@/modules/procurement/NewOrderPage.jsx';
import OrderDetailPage from '@/modules/procurement/OrderDetailPage.jsx';
import OrdersPage from '@/modules/procurement/OrdersPage.jsx';
import SuppliersPage from '@/modules/procurement/SuppliersPage.jsx';
import CustomersPage from '@/modules/sales/CustomersPage.jsx';
import NewSalesOrderPage from '@/modules/sales/NewSalesOrderPage.jsx';
import PriceListsPage from '@/modules/sales/PriceListsPage.jsx';
import SalesOrderPage from '@/modules/sales/SalesOrderPage.jsx';
import SalesOrdersPage from '@/modules/sales/SalesOrdersPage.jsx';
import CompaniesPage from '@/modules/organization/CompaniesPage.jsx';
import CompanyDetailPage from '@/modules/organization/CompanyDetailPage.jsx';
import PlatformTenantsPage from '@/modules/platform/PlatformTenantsPage.jsx';

function NotFound() {
    return <Card><EmptyState title="Page not found" description="The page you are looking for does not exist." /></Card>;
}

function guarded(permission, element) {
    return <RequirePermission permission={permission}>{element}</RequirePermission>;
}

export default function App() {
    return (
        <BrowserRouter>
            <ToastProvider>
                <AuthProvider>
                    <Routes>
                        <Route path="/login" element={<LoginPage />} />
                        <Route path="/forgot-password" element={<ForgotPasswordPage />} />
                        <Route path="/reset-password" element={<ResetPasswordPage />} />
                        <Route path="/accept-invite" element={<AcceptInvitePage />} />

                        <Route element={<ProtectedRoute requireTenant={false} />}>
                            <Route path="/select-tenant" element={<TenantPickerPage />} />
                            <Route element={<AppLayout />}>
                                <Route path="/platform/tenants" element={<OperatorOnly><PlatformTenantsPage /></OperatorOnly>} />
                            </Route>
                        </Route>

                        <Route element={<ProtectedRoute />}>
                            <Route element={<AppLayout />}>
                                <Route index element={<DashboardPage />} />
                                <Route path="companies" element={guarded('organization.company.read', <CompaniesPage />)} />
                                <Route path="companies/:companyId" element={guarded('organization.company.read', <CompanyDetailPage />)} />
                                <Route path="inventory/products" element={guarded('inventory.product.read', <ProductsPage />)} />
                                <Route path="inventory/stock" element={guarded('inventory.stock.read', <StockPage />)} />
                                <Route path="inventory/counts" element={guarded('inventory.count.read', <StockCountsPage />)} />
                                <Route path="inventory/counts/:companyId/:countId" element={guarded('inventory.count.read', <StockCountPage />)} />
                                <Route path="inventory/value" element={guarded('inventory.cost.read', <StockValuePage />)} />
                                <Route path="inventory/units" element={guarded('inventory.product.read', <UnitsPage />)} />
                                <Route path="purchasing/orders" element={guarded('procurement.order.read', <OrdersPage />)} />
                                <Route path="purchasing/orders/:companyId/new" element={guarded('procurement.order.manage', <NewOrderPage />)} />
                                <Route path="purchasing/orders/:companyId/:orderId" element={guarded('procurement.order.read', <OrderDetailPage />)} />
                                <Route path="purchasing/suppliers" element={guarded('procurement.supplier.read', <SuppliersPage />)} />
                                <Route path="sales/orders" element={guarded('sales.order.read', <SalesOrdersPage />)} />
                                <Route path="sales/orders/:companyId/new" element={guarded('sales.order.manage', <NewSalesOrderPage />)} />
                                <Route path="sales/orders/:companyId/:orderId" element={guarded('sales.order.read', <SalesOrderPage />)} />
                                <Route path="sales/customers" element={guarded('sales.customer.read', <CustomersPage />)} />
                                <Route path="sales/price-lists" element={guarded('sales.price.read', <PriceListsPage />)} />
                                <Route path="members" element={guarded('identity.member.read', <MembersPage />)} />
                                <Route path="roles" element={guarded('identity.role.read', <RolesPage />)} />
                                <Route path="audit" element={guarded('platform.audit.read', <AuditPage />)} />
                                <Route path="*" element={<NotFound />} />
                            </Route>
                        </Route>
                    </Routes>
                </AuthProvider>
            </ToastProvider>
        </BrowserRouter>
    );
}
