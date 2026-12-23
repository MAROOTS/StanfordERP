import { useEffect, useState } from 'react';
import { Contact, Plus } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import { useCompanies } from '@/modules/organization/useCompanies.js';
import CustomerModal from '@/modules/sales/CustomerModal.jsx';
import { listCustomers } from '@/modules/sales/salesApi.js';
import { CompanyFilter, CompanyNeeded, FilterSelect, SearchBox } from '@/modules/sales/SalesFilters.jsx';
import { describeError } from '@/utils/errors.js';

export default function CustomersPage() {
    const { can } = useAuth();
    const toast = useToast();
    const { companies, companyId, setCompanyId, company, none, error: setupError } = useCompanies();
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [status, setStatus] = useState('ACTIVE');
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [reloadKey, setReloadKey] = useState(0);
    const [loading, setLoading] = useState(true);
    const [loadError, setLoadError] = useState(null);
    const [editor, setEditor] = useState(null);
    const canManage = can('sales.customer.manage');
    const error = setupError ?? loadError;

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setLoading(true);
        setLoadError(null);
        listCustomers(companyId, { q, status, page })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setLoadError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, status, page, reloadKey]);

    const fromStart = (setter) => (value) => {
        setter(value);
        setPage(0);
    };

    function saved(message) {
        setEditor(null);
        toast.success(message);
        setReloadKey((k) => k + 1);
    }

    if (none) return <CompanyNeeded title="Customers" icon={Contact} />;
    const filtered = Boolean(q) || status !== 'ACTIVE';
    const newButton = canManage && company && <Button icon={Plus} onClick={() => setEditor({ customer: null })}>New customer</Button>;

    return (
        <div>
            <PageHeader title="Customers" description="Who a company sells to." actions={newButton} />
            <div className="mb-4 flex flex-wrap items-center gap-3">
                <CompanyFilter companies={companies} value={companyId} onChange={fromStart(setCompanyId)} />
                <SearchBox label="Search by code, name or tax PIN" value={search} onChange={fromStart(setSearch)} />
                <FilterSelect label="Status" value={status} onChange={fromStart(setStatus)}>
                    <option value="ACTIVE">Active</option>
                    <option value="ARCHIVED">Archived</option>
                    <option value="ALL">All</option>
                </FilterSelect>
            </div>

            <Card className="overflow-hidden">
                {error ? <div className="p-5"><ErrorText>{error}</ErrorText></div> : loading && <Skeleton />}
                {!loading && !error && data.items.length === 0 && (
                    <EmptyState icon={Contact} title={filtered ? 'No customers match' : 'No customers yet'}
                                description={filtered ? 'Try a different search or filter.' : 'Add the first customer for this company.'}
                                action={!filtered && newButton} />
                )}
                {!loading && !error && data.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>{['Code', 'Customer', 'Terms', 'Price list', 'Currency', 'Status'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}</tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((c) => (
                                <tr key={c.id} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{c.code}</td>
                                    <td className="px-5 py-3.5">
                                        {canManage
                                            ? <button type="button" className="font-medium text-indigo-600 hover:text-indigo-500" onClick={() => setEditor({ customer: c })}>{c.name}</button>
                                            : <p className="font-medium text-slate-900">{c.name}</p>}
                                        <p className="text-xs text-slate-500">{[c.email, c.phone].filter(Boolean).join(' · ') || '–'}</p>
                                    </td>
                                    <td className="px-5 py-3.5 text-slate-600">{c.paymentTermsDays === 0 ? 'Due on receipt' : `${c.paymentTermsDays} days`}</td>
                                    <td className="px-5 py-3.5 font-mono text-xs text-slate-600">{c.priceListCode ?? '–'}</td>
                                    <td className="px-5 py-3.5 font-mono text-xs text-slate-600">{c.currency}</td>
                                    <td className="px-5 py-3.5"><Badge tone={c.status === 'ACTIVE' ? 'emerald' : 'slate'}>{c.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge></td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>
            <Pager page={page} hasMore={data.hasMore} loading={loading} onChange={setPage} />

            {editor && company && <CustomerModal company={company} customer={editor.customer} onClose={() => setEditor(null)} onSaved={saved} />}
        </div>
    );
}
