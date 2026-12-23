import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Plus, ShoppingCart } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useCompanies } from '@/modules/organization/useCompanies.js';
import { listSalesOrders } from '@/modules/sales/salesApi.js';
import { CompanyFilter, CompanyNeeded, FilterSelect, SearchBox } from '@/modules/sales/SalesFilters.jsx';
import SalesStatus from '@/modules/sales/SalesStatus.jsx';
import { SALES_STATUSES } from '@/modules/sales/salesStatuses.js';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

export default function SalesOrdersPage() {
    const { can } = useAuth();
    const navigate = useNavigate();
    const { companies, companyId, setCompanyId, company, none, error: setupError } = useCompanies();
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [status, setStatus] = useState('');
    const [backordered, setBackordered] = useState(false);
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [loading, setLoading] = useState(true);
    const [loadError, setLoadError] = useState(null);
    const error = setupError ?? loadError;

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setLoading(true);
        setLoadError(null);
        listSalesOrders(companyId, { q, status, backordered, page })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setLoadError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, status, backordered, page]);

    const fromStart = (setter) => (value) => {
        setter(value);
        setPage(0);
    };

    if (none) return <CompanyNeeded title="Sales orders" icon={ShoppingCart} />;
    const filtered = Boolean(q || status || backordered);
    const newButton = can('sales.order.manage') && company && <Button icon={Plus} onClick={() => navigate(`/sales/orders/${company.id}/new`)}>New order</Button>;

    return (
        <div>
            <PageHeader title="Sales orders" description="Quotations, orders, and what is still to be shipped." actions={newButton} />
            <div className="mb-4 flex flex-wrap items-center gap-3">
                <CompanyFilter companies={companies} value={companyId} onChange={fromStart(setCompanyId)} />
                <SearchBox label="Search by order, quotation or customer" value={search} onChange={fromStart(setSearch)} />
                <FilterSelect label="Status" value={status} onChange={fromStart(setStatus)}>
                    <option value="">All statuses</option>
                    {Object.entries(SALES_STATUSES).map(([value, s]) => <option key={value} value={value}>{s.label}</option>)}
                </FilterSelect>
                <label className="flex items-center gap-2 text-sm text-slate-600">
                    <input type="checkbox" className="size-4 rounded border-slate-300 accent-indigo-600" checked={backordered}
                           onChange={(e) => fromStart(setBackordered)(e.target.checked)} />
                    Backordered only
                </label>
            </div>

            <Card className="overflow-hidden">
                {error ? <div className="p-5"><ErrorText>{error}</ErrorText></div> : loading && <Skeleton />}
                {!loading && !error && data.items.length === 0 && (
                    <EmptyState icon={ShoppingCart} title={filtered ? 'No orders match' : 'No sales orders yet'}
                                description={filtered ? 'Try a different search or filter.' : 'Create the first order for this company.'}
                                action={!filtered && newButton} />
                )}
                {!loading && !error && data.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                {['Number', 'Customer', 'Ordered', 'Wanted by', 'Status'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                                <th className="px-5 py-3 text-right font-semibold">Total</th>
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((o) => (
                                <tr key={o.id} className="transition hover:bg-slate-50/60">
                                    <td className="whitespace-nowrap px-5 py-3.5">
                                        <Link to={`/sales/orders/${companyId}/${o.id}`} className="font-mono text-xs font-semibold text-indigo-600 hover:text-indigo-500">{o.number}</Link>
                                        {o.quoteNumber && <p className="font-mono text-xs text-slate-400">{o.quoteNumber}</p>}
                                    </td>
                                    <td className="px-5 py-3.5">
                                        <p className="font-medium text-slate-900">{o.customerName}</p>
                                        <p className="text-xs text-slate-500">by {o.createdBy}</p>
                                    </td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{o.orderDate}</td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{o.requestedDate ?? '–'}</td>
                                    <td className="px-5 py-3.5"><SalesStatus status={o.status} backordered={o.backordered} /></td>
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
            <Pager page={page} hasMore={data.hasMore} loading={loading} onChange={setPage} />
        </div>
    );
}
