import { useState } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { LogOut } from 'lucide-react';
import { NAV_ITEMS } from '@/app/navigation.js';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { describeError } from '@/utils/errors.js';

const linkClass = ({ isActive }) =>
    `flex items-center gap-2 rounded-md px-3 py-2 text-sm transition-colors ${
        isActive ? 'bg-white/15 text-white' : 'text-slate-300 hover:bg-white/10 hover:text-white'
    }`;

export default function AppLayout() {
    const { user, memberships, tenantId, selectTenant, logout, can } = useAuth();
    const navigate = useNavigate();
    const [switchError, setSwitchError] = useState(null);
    const items = NAV_ITEMS.filter((item) => !item.permission || can(item.permission));

    async function onTenantChange(event) {
        setSwitchError(null);
        try {
            await selectTenant(event.target.value);
            navigate('/');
        } catch (err) {
            setSwitchError(describeError(err));
        }
    }

    return (
        <div className="grid min-h-screen md:grid-cols-[220px_1fr]">
            <aside className="bg-brand p-3 text-white">
                <div className="mb-5 mt-1 px-3 text-lg font-bold">StanfordERP</div>
                <nav className="flex gap-1 md:flex-col">
                    {items.map(({ to, label, icon: Icon, end }) => (
                        <NavLink key={to} to={to} end={end} className={linkClass}>
                            <Icon size={16} aria-hidden="true" />
                            {label}
                        </NavLink>
                    ))}
                </nav>
            </aside>

            <div className="flex min-w-0 flex-col">
                <header className="flex flex-wrap items-center gap-3 border-b border-slate-200 bg-white px-5 py-3">
                    <label className="flex items-center gap-2 text-sm text-slate-500">
                        Organization
                        <select
                            value={tenantId ?? ''}
                            onChange={onTenantChange}
                            className="rounded-md border border-slate-300 bg-white px-2 py-1.5 text-slate-900"
                        >
                            {memberships.map((m) => (
                                <option key={m.tenantId} value={m.tenantId}>{m.tenantName}</option>
                            ))}
                        </select>
                    </label>
                    <ErrorText>{switchError}</ErrorText>
                    <div className="flex-1" />
                    <span className="text-sm text-slate-700">{user.displayName}</span>
                    <Button variant="secondary" onClick={logout}>
                        <LogOut size={14} aria-hidden="true" /> Sign out
                    </Button>
                </header>
                <main className="min-w-0 flex-1 overflow-auto p-5">
                    <Outlet />
                </main>
            </div>
        </div>
    );
}