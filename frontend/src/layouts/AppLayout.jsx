import { useState } from 'react';
import { NavLink, Outlet, useNavigate } from 'react-router-dom';
import { Building2, ChevronsUpDown, LogOut, Menu } from 'lucide-react';
import { NAV_GROUPS, isVisible } from '@/app/navigation.js';
import Avatar from '@/components/Avatar.jsx';
import Logo from '@/components/Logo.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import { describeError } from '@/utils/errors.js';

const linkClass = ({ isActive }) =>
    `flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium transition ${
        isActive ? 'bg-white/10 text-white ring-1 ring-white/10' : 'text-slate-400 hover:bg-white/5 hover:text-white'
    }`;

export default function AppLayout() {
    const { user, memberships, tenantId, selectTenant, logout, can } = useAuth();
    const toast = useToast();
    const navigate = useNavigate();
    const [navOpen, setNavOpen] = useState(false);

    const groups = NAV_GROUPS
        .map((group) => ({ ...group, items: group.items.filter((item) => isVisible(item, { can, user })) }))
        .filter((group) => group.items.length > 0);

    async function onTenantChange(event) {
        try {
            await selectTenant(event.target.value);
            navigate('/');
        } catch (err) {
            toast.error(describeError(err));
        }
    }

    return (
        <div className="min-h-screen md:grid md:grid-cols-[256px_1fr]">
            {navOpen && <div className="fixed inset-0 z-30 bg-slate-900/50 md:hidden" onClick={() => setNavOpen(false)} aria-hidden="true" />}

            <aside
                className={`fixed inset-y-0 left-0 z-40 flex w-64 flex-col bg-gradient-to-b from-slate-900 via-slate-900 to-indigo-950 p-4 transition-transform md:sticky md:top-0 md:h-screen md:translate-x-0 ${
                    navOpen ? 'translate-x-0' : '-translate-x-full'
                }`}
            >
                <div className="mb-6 flex items-center gap-3 px-2 pt-1">
                    <Logo />
                    <span className="text-lg font-semibold tracking-tight text-white">StanfordERP</span>
                </div>

                <nav className="flex-1 space-y-6 overflow-y-auto">
                    {groups.map((group) => (
                        <div key={group.label}>
                            <p className="mb-2 px-3 text-[11px] font-semibold uppercase tracking-wider text-slate-500">{group.label}</p>
                            <div className="space-y-1">
                                {group.items.map(({ to, label, icon: Icon, end }) => (
                                    <NavLink key={to} to={to} end={end} className={linkClass} onClick={() => setNavOpen(false)}>
                                        <Icon size={18} aria-hidden="true" />
                                        {label}
                                    </NavLink>
                                ))}
                            </div>
                        </div>
                    ))}
                </nav>

                <div className="mt-4 flex items-center gap-3 rounded-xl bg-white/5 p-3 ring-1 ring-white/10">
                    <Avatar name={user.displayName} />
                    <div className="min-w-0 flex-1">
                        <p className="truncate text-sm font-medium text-white">{user.displayName}</p>
                        <p className="truncate text-xs text-slate-400">{user.email}</p>
                    </div>
                    <button type="button" onClick={logout} aria-label="Sign out"
                            className="rounded-md p-1.5 text-slate-400 transition hover:bg-white/10 hover:text-white">
                        <LogOut size={16} />
                    </button>
                </div>
            </aside>

            <div className="flex min-w-0 flex-col">
                <header className="sticky top-0 z-20 flex items-center gap-3 border-b border-slate-200/70 bg-white/80 px-4 py-3 backdrop-blur sm:px-8">
                    <button type="button" onClick={() => setNavOpen(true)} aria-label="Open menu"
                            className="rounded-md p-1.5 text-slate-600 hover:bg-slate-100 md:hidden">
                        <Menu size={20} />
                    </button>
                    {memberships.length > 0 && (
                    <label className="relative flex items-center">
                        <Building2 size={16} className="pointer-events-none absolute left-3 text-slate-400" aria-hidden="true" />
                        <span className="sr-only">Organization</span>
                        <select
                            value={tenantId ?? ''}
                            onChange={onTenantChange}
                            className="appearance-none rounded-lg border border-slate-200 bg-white py-2 pl-9 pr-9 text-sm font-medium text-slate-800 shadow-sm outline-none transition hover:border-slate-300 focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10"
                        >
                            {memberships.map((m) => (
                                <option key={m.tenantId} value={m.tenantId}>{m.tenantName}</option>
                            ))}
                        </select>
                        <ChevronsUpDown size={14} className="pointer-events-none absolute right-3 text-slate-400" aria-hidden="true" />
                    </label>
                    )}
                </header>
                <main className="mx-auto w-full max-w-6xl flex-1 px-4 py-8 sm:px-8">
                    <Outlet />
                </main>
            </div>
        </div>
    );
}
