import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ChevronLeft, ChevronRight, ClipboardList, Plus, Search, Settings2 } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import { listCompanies } from '@/modules/organization/organizationApi.js';
import { ORDER_STATUSES } from '@/modules/procurement/orderStatuses.js';
import OrderStatus from '@/modules/procurement/OrderStatus.jsx';
import { listOrders } from '@/modules/procurement/procurementApi.js';
import PurchasingSettingsModal from '@/modules/procurement/PurchasingSettingsModal.jsx';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

const PAGE_SIZE = 25;
const SELECT = 'rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';

export default function OrdersPage() {
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const navigate = useNavigate();
    const [companies, setCompanies] = useState([]);
    const [companyId, setCompanyId] = useState('');
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [status, setStatus] = useState('');
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [setupDone, setSetupDone] = useState(false);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState(null);
    const [editingRules, setEditingRules] = useState(false);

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
        listOrders(companyId, { q, status, page, size: PAGE_SIZE })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, status, page]);

    const company = companies.find((c) => c.id === companyId);
    const resetPage = (setter) => (e) => {
        setter(e.target.value);
        setPage(0);
    };

    if (setupDone && companies.length === 0 && !error) {
        return (
            <div>
                <PageHeader title="Purchase orders" description="What has been ordered, and what has arrived." />
                <Card>
                    <EmptyState icon={ClipboardList} title="Create a company first" description="Purchase orders belong to a company."
                                action={<Link to="/companies" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Go to companies</Link>} />
                </Card>
            </div>
        );
    }

    const filtered = Boolean(q || status);
    const newButton = can('procurement.order.manage') && company && (
        <Button icon={Plus} onClick={() => navigate(`/purchasing/orders/${company.id}/new`)}>New order</Button>
    );

    return (
        <div>
            <PageHeader title="Purchase orders" description="What has been ordered, and what has arrived."
                        actions={(
                            <>
                                {can('procurement.settings.manage') && company && (
                                    <Button variant="secondary" icon={Settings2} onClick={() => setEditingRules(true)}>Rules</Button>
                                )}
                                {newButton}
                            </>
                        )} />

            <div className="mb-4 flex flex-wrap items-center gap-3">
                {companies.length > 1 && (
                    <select aria-label="Company" className={SELECT} value={companyId} onChange={resetPage(setCompanyId)}>
                        {companies.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                    </select>
                )}
                <label className="relative min-w-56 flex-1">
                    <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                    <span className="sr-only">Search purchase orders</span>
                    <input type="search" value={search} onChange={resetPage(setSearch)} placeholder="Search by number or supplier"
                           className={`${SELECT} w-full pl-9`} />
                </label>
                <select aria-label="Status" className={SELECT} value={status} onChange={resetPage(setStatus)}>
                    <option value="">All statuses</option>
                    {Object.entries(ORDER_STATUSES).map(([value, s]) => <option key={value} value={value}>{s.label}</option>)}
                </select>
            </div>

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && data.items.length === 0 && (
                    <EmptyState icon={ClipboardList} title={filtered ? 'No orders match' : 'No purchase orders yet'}
                                description={filtered ? 'Try a different search or filter.' : 'Create the first order for this company.'}
                                action={!filtered && newButton} />
                )}
                {data.items.length > 0 && !loading && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                {['Number', 'Supplier', 'Ordered', 'Expected', 'Status'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                                <th className="px-5 py-3 text-right font-semibold">Total</th>
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((o) => (
                                <tr key={o.id} className="transition hover:bg-slate-50/60">
                                    <td className="whitespace-nowrap px-5 py-3.5">
                                        <Link to={`/purchasing/orders/${companyId}/${o.id}`} className="font-mono text-xs font-semibold text-indigo-600 hover:text-indigo-500">{o.number}</Link>
                                    </td>
                                    <td className="px-5 py-3.5">
                                        <p className="font-medium text-slate-900">{o.supplierName}</p>
                                        <p className="text-xs text-slate-500">by {o.createdBy}</p>
                                    </td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{o.orderDate}</td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{o.expectedDate ?? '–'}</td>
                                    <td className="px-5 py-3.5"><OrderStatus status={o.status} /></td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums text-slate-900">
                                        {groupDigits(o.total)} <span className="text-xs text-slate-400">{o.currency}</span>
                                    </td>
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

            {editingRules && company && (
                <PurchasingSettingsModal company={company} onClose={() => setEditingRules(false)}
                                         onSaved={(message) => { setEditingRules(false); toast.success(message); }} />
            )}
        </div>
    );
}
