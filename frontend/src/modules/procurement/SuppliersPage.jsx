import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ChevronLeft, ChevronRight, Plus, Search, Truck } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import SupplierModal from '@/modules/procurement/SupplierModal.jsx';
import { listSuppliers } from '@/modules/procurement/procurementApi.js';
import { listCompanies } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

const PAGE_SIZE = 25;
const SELECT = 'rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';

export default function SuppliersPage() {
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const [companies, setCompanies] = useState([]);
    const [companyId, setCompanyId] = useState('');
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [status, setStatus] = useState('ACTIVE');
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [reloadKey, setReloadKey] = useState(0);
    const [setupDone, setSetupDone] = useState(false);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState(null);
    const [editor, setEditor] = useState(null);
    const canManage = can('procurement.supplier.manage');

    useEffect(() => {
        let cancelled = false;
        setSetupDone(false);
        listCompanies()
            .then((rows) => {
                if (cancelled) return;
                setCompanies(rows);
                setCompanyId(rows[0]?.id ?? '');
            })
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setSetupDone(true));
        return () => {
            cancelled = true;
        };
    }, [tenantId]);

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setLoading(true);
        setError(null);
        listSuppliers(companyId, { q, status, page, size: PAGE_SIZE })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, status, page, reloadKey]);

    const company = companies.find((c) => c.id === companyId);
    const resetPage = (setter) => (e) => {
        setter(e.target.value);
        setPage(0);
    };

    function saved(message) {
        setEditor(null);
        toast.success(message);
        setReloadKey((k) => k + 1);
    }

    if (setupDone && companies.length === 0 && !error) {
        return (
            <div>
                <PageHeader title="Suppliers" description="Who you buy from." />
                <Card>
                    <EmptyState icon={Truck} title="Create a company first"
                                description="Suppliers belong to a company."
                                action={<Link to="/companies" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Go to companies</Link>} />
                </Card>
            </div>
        );
    }

    const filtered = Boolean(q) || status !== 'ACTIVE';
    const newButton = canManage && company && <Button icon={Plus} onClick={() => setEditor({ supplier: null })}>New supplier</Button>;

    return (
        <div>
            <PageHeader title="Suppliers" description="Who a company buys from. Nothing here receives stock yet." actions={newButton} />

            <div className="mb-4 flex flex-wrap items-center gap-3">
                {companies.length > 1 && (
                    <select aria-label="Company" className={SELECT} value={companyId}
                            onChange={(e) => { setCompanyId(e.target.value); setPage(0); }}>
                        {companies.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                    </select>
                )}
                <label className="relative min-w-56 flex-1">
                    <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                    <span className="sr-only">Search suppliers</span>
                    <input type="search" value={search} onChange={resetPage(setSearch)} placeholder="Search by code, name or tax PIN"
                           className={`${SELECT} w-full pl-9`} />
                </label>
                <select aria-label="Status" className={SELECT} value={status} onChange={resetPage(setStatus)}>
                    <option value="ACTIVE">Active</option>
                    <option value="ARCHIVED">Archived</option>
                    <option value="ALL">All</option>
                </select>
            </div>

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && data.items.length === 0 && (
                    <EmptyState icon={Truck} title={filtered ? 'No suppliers match' : 'No suppliers yet'}
                                description={filtered ? 'Try a different search or filter.' : 'Add the first supplier for this company.'}
                                action={!filtered && newButton} />
                )}
                {data.items.length > 0 && !loading && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>{['Code', 'Supplier', 'Tax PIN', 'Terms', 'Currency', 'Status'].map((h) => (
                                <th key={h} className="px-5 py-3 font-semibold">{h}</th>
                            ))}</tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((s) => (
                                <tr key={s.id} className={`transition hover:bg-slate-50/60 ${canManage ? 'cursor-pointer' : ''}`}
                                    onClick={canManage ? () => setEditor({ supplier: s }) : undefined}>
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{s.code}</td>
                                    <td className="px-5 py-3.5">
                                        <p className="font-medium text-slate-900">{s.name}</p>
                                        <p className="text-xs text-slate-500">{[s.email, s.phone].filter(Boolean).join(' · ') || '–'}</p>
                                    </td>
                                    <td className="px-5 py-3.5 font-mono text-xs text-slate-600">{s.taxPin ?? '–'}</td>
                                    <td className="px-5 py-3.5 text-slate-600">{s.paymentTermsDays === 0 ? 'Due on receipt' : `${s.paymentTermsDays} days`}</td>
                                    <td className="px-5 py-3.5 font-mono text-xs text-slate-600">{s.currency ?? company?.baseCurrency ?? '–'}</td>
                                    <td className="px-5 py-3.5"><Badge tone={s.status === 'ACTIVE' ? 'emerald' : 'slate'}>{s.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge></td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>

            <div className="mt-4 flex items-center justify-end gap-2">
                <span className="mr-2 text-sm text-slate-500">Page {page + 1}</span>
                <Button variant="secondary" size="sm" icon={ChevronLeft} disabled={page === 0 || loading} onClick={() => setPage((p) => p - 1)}>Previous</Button>
                <Button variant="secondary" size="sm" disabled={!data.hasMore || loading} onClick={() => setPage((p) => p + 1)}>
                    Next <ChevronRight size={14} aria-hidden="true" />
                </Button>
            </div>

            {editor && company && (
                <SupplierModal company={company} supplier={editor.supplier} onClose={() => setEditor(null)} onSaved={saved} />
            )}
        </div>
    );
}