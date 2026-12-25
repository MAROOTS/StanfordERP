import { useEffect, useState } from 'react';
import { Coins, Pencil, ShieldCheck } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import { CompanyFilter, CompanyNeeded, SearchBox } from '@/components/ListFilters.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import { listStockValues, reconcileStockValues } from '@/modules/inventory/inventoryApi.js';
import RevalueModal from '@/modules/inventory/RevalueModal.jsx';
import ValueHistoryModal from '@/modules/inventory/ValueHistoryModal.jsx';
import { useCompanies } from '@/modules/organization/useCompanies.js';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

export default function StockValuePage() {
    const { can } = useAuth();
    const toast = useToast();
    const { companies, companyId, setCompanyId, none, error: setupError } = useCompanies();
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [page, setPage] = useState(0);
    const [data, setData] = useState(null);
    const [reloadKey, setReloadKey] = useState(0);
    const [loadError, setLoadError] = useState(null);
    const [dialog, setDialog] = useState(null);   // { kind: history | revalue, item }
    const [verifying, setVerifying] = useState(false);
    const canAdjust = can('inventory.cost.adjust');
    const error = setupError ?? loadError;

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setData(null);
        setLoadError(null);
        listStockValues(companyId, { q, page })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setLoadError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, page, reloadKey]);

    const fromStart = (setter) => (value) => {
        setter(value);
        setPage(0);
    };

    async function verify() {
        setVerifying(true);
        try {
            const result = await reconcileStockValues(companyId);
            if (result.consistent) toast.success('Every value matches its ledger and the stock on hand.');
            else toast.error(`${result.discrepancies.length} product(s) do not match. Contact support.`);
        } catch (err) {
            toast.error(describeError(err));
        } finally {
            setVerifying(false);
        }
    }

    if (none) return <CompanyNeeded title="Stock values" icon={Coins} />;

    return (
        <div>
            <PageHeader title="Stock value" description="What the stock on hand is worth, at the moving average cost of each product across all warehouses."
                        actions={companyId && <Button variant="ghost" icon={ShieldCheck} loading={verifying} onClick={verify}>Verify values</Button>} />
            <div className="mb-4 flex flex-wrap items-center gap-3">
                <CompanyFilter companies={companies} value={companyId} onChange={fromStart(setCompanyId)} />
                <SearchBox label="Search by SKU or product name" value={search} onChange={fromStart(setSearch)} />
                {data && (
                    <p className="text-sm text-slate-500">
                        All stock <span className="ml-1 font-mono text-base font-semibold tabular-nums text-slate-900">{groupDigits(data.total)}</span> {data.currency}
                    </p>
                )}
            </div>

            <Card className="overflow-hidden">
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!error && !data && <Skeleton />}
                {!error && data?.items.length === 0 && (
                    <EmptyState icon={Coins} title={q ? 'No products match' : 'No stock yet'} description={q ? 'Try a different search.' : 'Receive stock to see what it is worth.'} />
                )}
                {!error && data?.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                <th className="px-5 py-3 font-semibold">SKU</th>
                                <th className="px-5 py-3 font-semibold">Product</th>
                                {['On hand', 'Average cost', `Value ${data.currency}`].map((h) => <th key={h} className="px-5 py-3 text-right font-semibold">{h}</th>)}
                                {canAdjust && <th className="px-5 py-3"><span className="sr-only">Actions</span></th>}
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((v) => (
                                <tr key={v.productId} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{v.sku}</td>
                                    <td className="px-5 py-3.5">
                                        <button type="button" className="text-left font-medium text-indigo-600 hover:text-indigo-500" onClick={() => setDialog({ kind: 'history', item: v })}>{v.productName}</button>
                                    </td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums">{groupDigits(v.quantity)} <span className="text-xs text-slate-400">{v.uomCode}</span></td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums text-slate-600">{v.unitCost === null ? <Badge tone="amber">Cost unknown</Badge> : groupDigits(v.unitCost)}</td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums text-slate-900">{groupDigits(v.value)}</td>
                                    {canAdjust && (
                                        <td className="px-5 py-2 text-right">
                                            <Button variant="ghost" size="sm" icon={Pencil} aria-label={`Change the cost of ${v.sku}`} onClick={() => setDialog({ kind: 'revalue', item: v })} />
                                        </td>
                                    )}
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>
            <Pager page={page} hasMore={Boolean(data?.hasMore)} loading={!data} onChange={setPage} />

            {dialog?.kind === 'history' && <ValueHistoryModal companyId={companyId} currency={data?.currency ?? ''} item={dialog.item} onClose={() => setDialog(null)} />}
            {dialog?.kind === 'revalue' && (
                <RevalueModal companyId={companyId} currency={data?.currency ?? ''} item={dialog.item} onClose={() => setDialog(null)}
                              onSaved={(message) => { setDialog(null); toast.success(message); setReloadKey((k) => k + 1); }} />
            )}
        </div>
    );
}
