import { BrowserRouter, Route, Routes } from 'react-router-dom';
import { AuthProvider } from '@/contexts/AuthContext.jsx';
import ProtectedRoute from '@/components/ProtectedRoute.jsx';
import Card from '@/components/Card.jsx';
import RequirePermission from '@/components/RequirePermission.jsx';
import AppLayout from '@/layouts/AppLayout.jsx';
import LoginPage from '@/modules/auth/LoginPage.jsx';
import TenantPickerPage from '@/modules/auth/TenantPickerPage.jsx';
import DashboardPage from '@/modules/dashboard/DashboardPage.jsx';
import AuditPage from '@/modules/audit/AuditPage.jsx';
import CompaniesPage from '@/modules/organization/CompaniesPage.jsx';

function NotFound() {
    return (
        <Card>
            <h2 className="text-lg font-semibold">Page not found</h2>
        </Card>
    );
}

export default function App() {
    return (
        <BrowserRouter>
            <AuthProvider>
                <Routes>
                    <Route path="/login" element={<LoginPage />} />

                    <Route element={<ProtectedRoute requireTenant={false} />}>
                        <Route path="/select-tenant" element={<TenantPickerPage />} />
                    </Route>

                    <Route element={<ProtectedRoute />}>
                        <Route element={<AppLayout />}>
                            <Route index element={<DashboardPage />} />
                            <Route
                                path="companies"
                                element={
                                    <RequirePermission permission="organization.company.read">
                                        <CompaniesPage />
                                    </RequirePermission>
                                }
                            />
                            <Route
                                path="audit"
                                element={
                                    <RequirePermission permission="platform.audit.read">
                                        <AuditPage />
                                    </RequirePermission>
                                }
                            />
                            <Route path="*" element={<NotFound />} />
                        </Route>
                    </Route>
                </Routes>
            </AuthProvider>
        </BrowserRouter>
    );
}