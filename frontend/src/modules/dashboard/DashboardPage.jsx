import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowUpRight, Building2, KeyRound, Users } from 'lucide-react';
import { NAV_GROUPS } from '@/app/navigation.js';
import Card from '@/components/Card.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { listMembers } from '@/modules/access/accessApi.js';
import { listCompanies } from '@/modules/organization/organizationApi.js';

function greeting() {
    const hour = new Date().getHours();
    if (hour < 12) return 'Good morning';
    if (hour < 18) return 'Good afternoon';
    return 'Good evening';
}

function Stat({ icon: Icon, label, value }) {
    return (
        <Card className="flex items-center gap-4 p-5">
      <span className="grid size-11 place-items-center rounded-xl bg-indigo-50 text-indigo-600">
        <Icon size={20} aria-hidden="true" />
      </span>
            <div>
                <p className="text-sm text-slate-500">{label}</p>
                <p className="text-2xl font-semibold tracking-tight">{value ?? '–'}</p>
            </div>
        </Card>
    );
}

export default function DashboardPage() {
    const { user, memberships, tenantId, permissions, can } = useAuth();
    const [counts, setCounts] = useState({});
    const tenant = memberships.find((m) => m.tenantId === tenantId);

    useEffect(() => {
        let cancelled = false;
        const jobs = [];
        if (can('organization.company.read')) jobs.push(['companies', listCompanies()]);
        if (can('identity.member.read')) jobs.push(['members', listMembers()]);
        Promise.allSettled(jobs.map(([, promise]) => promise)).then((results) => {
            if (cancelled) return;
            const next = {};
            results.forEach((result, i) => {
                if (result.status === 'fulfilled') next[jobs[i][0]] = result.value.length;
            });
            setCounts(next);
        });
        return () => {
            cancelled = true;
        };
    }, [tenantId, can]);

    const tiles = NAV_GROUPS.flatMap((g) => g.items)
        .filter((item) => item.to !== '/' && (!item.permission || can(item.permission)));

    return (
        <div className="grid gap-8">
            <div>
                <p className="text-sm font-medium text-indigo-600">{tenant?.tenantName}</p>
                <h1 className="mt-1 text-3xl font-semibold tracking-tight">{greeting()}, {user.displayName.split(' ')[0]}</h1>
                <p className="mt-1 text-slate-500">Here is where things stand in your organization.</p>
            </div>

            <div className="grid gap-4 sm:grid-cols-3">
                <Stat icon={Building2} label="Companies" value={counts.companies} />
                <Stat icon={Users} label="Members" value={counts.members} />
                <Stat icon={KeyRound} label="Your permissions" value={permissions.length} />
            </div>

            {tiles.length > 0 && (
                <div>
                    <h2 className="mb-3 text-sm font-semibold uppercase tracking-wider text-slate-500">Jump to</h2>
                    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
                        {tiles.map(({ to, label, icon: Icon, description }) => (
                            <Link key={to} to={to}
                                  className="group rounded-2xl border border-slate-200/70 bg-white p-5 shadow-sm transition hover:-translate-y-0.5 hover:border-indigo-200 hover:shadow-md">
                                <div className="flex items-center justify-between">
                  <span className="grid size-10 place-items-center rounded-xl bg-slate-100 text-slate-600 transition group-hover:bg-indigo-50 group-hover:text-indigo-600">
                    <Icon size={20} aria-hidden="true" />
                  </span>
                                    <ArrowUpRight size={18} className="text-slate-300 transition group-hover:text-indigo-500" aria-hidden="true" />
                                </div>
                                <p className="mt-4 font-semibold">{label}</p>
                                <p className="mt-0.5 text-sm text-slate-500">{description}</p>
                            </Link>
                        ))}
                    </div>
                </div>
            )}
        </div>
    );
}