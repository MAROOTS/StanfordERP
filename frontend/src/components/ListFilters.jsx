import { Link } from 'react-router-dom';
import { Search } from 'lucide-react';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import PageHeader from '@/components/PageHeader.jsx';

const SELECT = 'rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';

export function FilterSelect({ label, value, onChange, children }) {
    return <select aria-label={label} className={SELECT} value={value} onChange={(e) => onChange(e.target.value)}>{children}</select>;
}

export function CompanyFilter({ companies, value, onChange }) {
    if (companies.length < 2) return null;
    return (
        <FilterSelect label="Company" value={value} onChange={onChange}>
            {companies.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </FilterSelect>
    );
}

export function SearchBox({ label, value, onChange }) {
    return (
        <label className="relative min-w-56 flex-1">
            <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" aria-hidden="true" />
            <input type="search" aria-label={label} placeholder={label} value={value} onChange={(e) => onChange(e.target.value)} className={`${SELECT} w-full pl-9`} />
        </label>
    );
}

export function CompanyNeeded({ title, icon }) {
    return (
        <div>
            <PageHeader title={title} />
            <Card>
                <EmptyState icon={icon} title="Create a company first" description={`${title} belong to a company.`}
                            action={<Link to="/companies" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Go to companies</Link>} />
            </Card>
        </div>
    );
}
