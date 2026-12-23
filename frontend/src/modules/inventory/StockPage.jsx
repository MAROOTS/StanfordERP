import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
    ArrowDownToLine, ArrowLeftRight, ArrowUpFromLine, Boxes, ChevronLeft, ChevronRight, Search, ShieldCheck, SlidersHorizontal,
} from 'lucide-react';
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
import {
    listBalances, listMovements, listStockWarehouses, listUnitsOfMeasure, reconcileStock,
} from '@/modules/inventory/inventoryApi.js';
import MovementModal from '@/modules/inventory/MovementModal.jsx';
import { listCompanies } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

const PAGE_SIZE = 25;
const SELECT = 'rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';
const TYPES = {
    RECEIPT: { label: 'Receipt', tone: 'emerald' },
    ISSUE: { label: 'Issue', tone: 'rose' },
    ADJUSTMENT: { label: 'Adjustment', tone: 'amber' },
    TRANSFER_OUT: { label: 'Transfer out', tone: 'indigo' },
    TRANSFER_IN: { label: 'Transfer in', tone: 'indigo' },
};

export default function StockPage() {
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const [companies, setCompanies] = useState([]);
    const [companyId, setCompanyId] = useState('');
    const [warehouses, setWarehouses] = useState([]);
    const [units, setUnits] = useState([]);
    const [tab, setTab] = useState('balances');
    const [warehouseId, setWarehouseId] = useState('');
    const [type, setType] = useState('');
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [includeZero, setIncludeZero] = useState(false);
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [reloadKey, setReloadKey] = useState(0);
    const [setupDone, setSetupDone] = useState(false);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState(null);
    const [modal, setModal] = useState(null);
    const [verifying, setVerifying] = useState(false);
    const canPost = can('inventory.stock.post');
    const canAdjust = can('inventory.stock.adjust');

    useEffect(() => {
        let cancelled = false;
        setSetupDone(false);
        Promise.all([listCompanies(), listUnitsOfMeasure()])
            .then(([c, u]) => {
                if (cancelled) return;
                setCompanies(c);
                setUnits(u);
                setCompanyId(c[0]?.id ?? '');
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
        listStockWarehouses(companyId)
            .then((rows) => !cancelled && setWarehouses(rows))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId]);

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setLoading(true);
        setError(null);
        const request = tab === 'balances'
            ? listBalances(companyId, { warehouseId, q, includeZero, page, size: PAGE_SIZE })
            : listMovements(companyId, { warehouseId, type, page, size: PAGE_SIZE });
        request
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, tab, warehouseId, type, q, includeZero, page, reloadKey]);

    const company = companies.find((c) => c.id === companyId);
    const reset = (setter) => (e) => {
        setter(e.target.type === 'checkbox' ? e.target.checked : e.target.value);
        setPage(0);
    };

    function saved(message) {
        setModal(null);
        toast.success(message);
        setReloadKey((k) => k + 1);
    }

    async function verify() {
        setVerifying(true);
        try {
            const result = await reconcileStock(companyId);
            if (result.consistent) toast.success('Every balance matches the ledger.');
            else toast.error(`${result.discrepancies.length} balance(s) do not match the ledger. Contact support.`);
        } catch (err) {
            toast.error(describeError(err));
        } finally {
            setVerifying(false);
        }
    }

    if (setupDone && companies.length === 0 && !error) {
        return (
            <div>
                <PageHeader title="Stock" description="What you have, and where." />
                <Card><EmptyState icon={Boxes} title="Create a company first" description="Stock is kept per company and warehouse."
                                  action={<Link to="/companies" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Go to companies</Link>} /></Card>
            </div>
        );
    }

    const noWarehouses = setupDone && company && warehouses.length === 0;
    const open = (mode) => () => setModal(mode);
    const actions = company && warehouses.length > 0 && (
        <>
            {canPost && <Button icon={ArrowDownToLine} onClick={open('receipt')}>Receive</Button>}
            {canPost && <Button variant="secondary" icon={ArrowUpFromLine} onClick={open('issue')}>Issue</Button>}
            {canPost && warehouses.length > 1 && <Button variant="secondary" icon={ArrowLeftRight} onClick={open('transfer')}>Transfer</Button>}
            {canAdjust && <Button variant="secondary" icon={SlidersHorizontal} onClick={open('adjustment')}>Adjust</Button>}
        </>
    );

    return (
        <div>
            <PageHeader title="Stock" description="What is on hand in each warehouse, and every movement that got it there." actions={actions} />

            <div className="mb-4 flex flex-wrap items-center gap-3">
                <div className="inline-flex rounded-xl bg-slate-100 p-1" role="tablist">
                    {[['balances', 'On hand'], ['movements', 'Movements']].map(([key, label]) => (
                        <button key={key} type="button" role="tab" aria-selected={tab === key} onClick={() => { setTab(key); setPage(0); }}
                                className={`rounded-lg px-3 py-1.5 text-sm font-medium transition ${tab === key ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-500 hover:text-slate-800'}`}>
                            {label}
                        </button>
                    ))}
                </div>
                {companies.length > 1 && (
                    <select aria-label="Company" className={SELECT} value={companyId}
                            onChange={(e) => { setCompanyId(e.target.value); setWarehouseId(''); setPage(0); }}>
                        {companies.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                    </select>
                )}
                <select aria-label="Warehouse" className={SELECT} value={warehouseId} onChange={reset(setWarehouseId)}>
                    <option value="">All warehouses</option>
                    {warehouses.map((w) => <option key={w.id} value={w.id}>{w.code} · {w.name}</option>)}
                </select>
                {tab === 'balances' ? (
                    <>
                        <label className="relative min-w-[12rem] flex-1">
                            <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                            <span className="sr-only">Search products</span>
                            <input type="search" value={search} onChange={reset(setSearch)} placeholder="Search by SKU or name" className={`${SELECT} w-full pl-9`} />
                        </label>
                        <label className="flex items-center gap-2 text-sm text-slate-600">
                            <input type="checkbox" className="size-4 rounded border-slate-300 accent-indigo-600" checked={includeZero} onChange={reset(setIncludeZero)} />
                            Show zero stock
                        </label>
                    </>
                ) : (
                    <select aria-label="Movement type" className={SELECT} value={type} onChange={reset(setType)}>
                        <option value="">All movements</option>
                        {Object.entries(TYPES).map(([value, t]) => <option key={value} value={value}>{t.label}</option>)}
                    </select>
                )}
                <div className="flex-1" />
                {company && <Button variant="ghost" icon={ShieldCheck} loading={verifying} onClick={verify}>Verify ledger</Button>}
            </div>

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {noWarehouses && !error && (
                    <EmptyState icon={Boxes} title="This company has no warehouses"
                                description="Add a warehouse to the company first, then you can start receiving stock."
                                action={company && <Link to={`/companies/${company.id}`} className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Open company</Link>} />
                )}
                {!noWarehouses && !loading && !error && data.items.length === 0 && (
                    <EmptyState icon={Boxes} title={tab === 'balances' ? 'No stock yet' : 'No movements yet'}
                                description={tab === 'balances' ? 'Receive stock to see it here.' : 'Every receipt, issue, transfer and adjustment will appear here.'} />
                )}

                {data.items.length > 0 && !loading && tab === 'balances' && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr><th className="px-5 py-3 font-semibold">SKU</th><th className="px-5 py-3 font-semibold">Product</th>
                                <th className="px-5 py-3 font-semibold">Warehouse</th>{['On hand', 'Reserved', 'Available'].map((h) => <th key={h} className="px-5 py-3 text-right font-semibold">{h}</th>)}</tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((b) => (
                                <tr key={`${b.productId}-${b.warehouseId}`} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{b.sku}</td>
                                    <td className="px-5 py-3.5 font-medium text-slate-900">{b.productName}</td>
                                    <td className="px-5 py-3.5 text-slate-600">{b.warehouseCode} · {b.warehouseName}</td>
                                    <td className="px-5 py-3.5 text-right font-mono tabular-nums text-slate-900">
                                        {b.onHand} <span className="text-xs text-slate-400">{b.uomCode}</span>
                                    </td>
                                    <td className="px-5 py-3.5 text-right font-mono tabular-nums text-slate-500">{b.reserved}</td>
                                    <td className="px-5 py-3.5 text-right font-mono tabular-nums text-slate-900">{b.available}</td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}

                {data.items.length > 0 && !loading && tab === 'movements' && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>{['When', 'Type', 'Product', 'Warehouse'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                                <th className="px-5 py-3 text-right font-semibold">Quantity</th>
                                <th className="px-5 py-3 font-semibold">Document or note</th><th className="px-5 py-3 font-semibold">By</th></tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((m) => (
                                <tr key={m.id} className="transition hover:bg-slate-50/60">
                                    <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{new Date(m.occurredAt).toLocaleString()}</td>
                                    <td className="px-5 py-3.5"><Badge tone={TYPES[m.type]?.tone ?? 'slate'}>{TYPES[m.type]?.label ?? m.type}</Badge></td>
                                    <td className="px-5 py-3.5"><span className="font-mono text-xs font-semibold text-slate-700">{m.sku}</span> <span className="text-slate-600">{m.productName}</span></td>
                                    <td className="px-5 py-3.5 text-slate-600">{m.warehouseCode}</td>
                                    <td className={`px-5 py-3.5 text-right font-mono tabular-nums ${m.quantity.startsWith('-') ? 'text-rose-600' : 'text-emerald-600'}`}>
                                        {m.quantity.startsWith('-') ? m.quantity : `+${m.quantity}`}
                                    </td>
                                    <td className="max-w-xs truncate px-5 py-3.5 text-slate-500">{m.sourceNumber ?? m.note ?? '–'}</td>
                                    <td className="px-5 py-3.5 text-slate-600">{m.createdBy}</td>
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

            {modal && company && (
                <MovementModal mode={modal} company={company} warehouses={warehouses} units={units}
                               onClose={() => setModal(null)} onSaved={saved} />
            )}
        </div>
    );
}