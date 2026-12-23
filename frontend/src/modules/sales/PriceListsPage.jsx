import { useEffect, useState } from 'react';
import { Pencil, Plus, Tags, Trash2 } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ConfirmDialog from '@/components/ConfirmDialog.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import { useCompanies } from '@/modules/organization/useCompanies.js';
import PriceListModal from '@/modules/sales/PriceListModal.jsx';
import PriceModal from '@/modules/sales/PriceModal.jsx';
import { listPriceLists, listPrices, removePrice } from '@/modules/sales/salesApi.js';
import { CompanyFilter, CompanyNeeded, FilterSelect, SearchBox } from '@/modules/sales/SalesFilters.jsx';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

export default function PriceListsPage() {
    const { can } = useAuth();
    const toast = useToast();
    const { companies, companyId, setCompanyId, company, none, error: setupError } = useCompanies();
    const [lists, setLists] = useState(null);
    const [listId, setListId] = useState('');
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [page, setPage] = useState(0);
    const [data, setData] = useState(null);
    const [reloadKey, setReloadKey] = useState(0);
    const [loadError, setLoadError] = useState(null);
    const [dialog, setDialog] = useState(null);   // { kind: list | price | remove, value }
    const [removing, setRemoving] = useState(false);
    const canManage = can('sales.price.manage');
    const error = setupError ?? loadError;

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setLists(null);
        setListId('');
        setLoadError(null);
        listPriceLists(companyId)
            .then((rows) => {
                if (cancelled) return;
                setLists(rows);
                setListId(rows[0]?.id ?? '');
            })
            .catch((err) => !cancelled && setLoadError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId]);

    useEffect(() => {
        if (!companyId || !listId) return undefined;
        let cancelled = false;
        setData(null);
        setLoadError(null);
        listPrices(companyId, listId, { q, page })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setLoadError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, listId, q, page, reloadKey]);

    const list = lists?.find((l) => l.id === listId);
    const fromStart = (setter) => (value) => {
        setter(value);
        setPage(0);
    };

    function listSaved(saved) {
        setLists((rows) => (rows.some((l) => l.id === saved.id) ? rows.map((l) => (l.id === saved.id ? saved : l)) : [...rows, saved]));
        fromStart(setListId)(saved.id);
        setDialog(null);
        toast.success(`${saved.code} saved`);
    }

    function pricesChanged(message) {
        setDialog(null);
        toast.success(message);
        setReloadKey((k) => k + 1);
    }

    async function remove() {
        setRemoving(true);
        try {
            await removePrice(companyId, listId, dialog.value.productId);
            pricesChanged(`Price of ${dialog.value.sku} removed`);
        } catch (err) {
            setDialog(null);
            toast.error(describeError(err));
        } finally {
            setRemoving(false);
        }
    }

    if (none) return <CompanyNeeded title="Price lists" icon={Tags} />;
    const newList = canManage && company && lists && <Button variant={list ? 'secondary' : 'primary'} icon={Plus} onClick={() => setDialog({ kind: 'list' })}>New list</Button>;

    return (
        <div>
            <PageHeader title="Price lists" description="What a company charges. Each list has one currency and can be given to any number of customers."
                        actions={(
                            <>
                                {newList}
                                {canManage && list && <Button variant="secondary" icon={Pencil} onClick={() => setDialog({ kind: 'list', value: list })}>Edit list</Button>}
                                {canManage && list && <Button icon={Tags} onClick={() => setDialog({ kind: 'price' })}>Set a price</Button>}
                            </>
                        )} />
            <div className="mb-4 flex flex-wrap items-center gap-3">
                <CompanyFilter companies={companies} value={companyId} onChange={fromStart(setCompanyId)} />
                {list && (
                    <>
                        <FilterSelect label="Price list" value={listId} onChange={fromStart(setListId)}>
                            {lists.map((l) => <option key={l.id} value={l.id}>{l.code} · {l.name} ({l.currency})</option>)}
                        </FilterSelect>
                        {list.status === 'ARCHIVED' && <Badge>Archived</Badge>}
                        <SearchBox label="Search by SKU or product name" value={search} onChange={fromStart(setSearch)} />
                    </>
                )}
            </div>

            <Card className="overflow-hidden">
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!error && (!lists || (list && !data)) && <Skeleton />}
                {!error && lists?.length === 0 && (
                    <EmptyState icon={Tags} title="No price lists yet" description="Create a list, add prices to it, then give it to customers." action={newList} />
                )}
                {!error && list && data?.items.length === 0 && (
                    <EmptyState icon={Tags} title={q ? 'No prices match' : 'No prices on this list'} description={q ? 'Try a different search.' : 'Set the first price.'} />
                )}
                {!error && list && data?.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                <th className="px-5 py-3 font-semibold">SKU</th>
                                <th className="px-5 py-3 font-semibold">Product</th>
                                <th className="px-5 py-3 text-right font-semibold">Price in {list.currency}, before tax</th>
                                {canManage && <th className="px-5 py-3"><span className="sr-only">Actions</span></th>}
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((p) => (
                                <tr key={p.productId}>
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{p.sku}</td>
                                    <td className="px-5 py-3.5 text-slate-900">{p.productName}</td>
                                    <td className="px-5 py-3.5 text-right font-mono tabular-nums">{groupDigits(p.unitPrice)} <span className="text-xs text-slate-400">/ {p.uomCode}</span></td>
                                    {canManage && (
                                        <td className="whitespace-nowrap px-5 py-2 text-right">
                                            <Button variant="ghost" size="sm" icon={Pencil} aria-label={`Change the price of ${p.sku}`} onClick={() => setDialog({ kind: 'price', value: p })} />
                                            <Button variant="ghost" size="sm" icon={Trash2} aria-label={`Remove the price of ${p.sku}`} onClick={() => setDialog({ kind: 'remove', value: p })} />
                                        </td>
                                    )}
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>
            {list && <Pager page={page} hasMore={Boolean(data?.hasMore)} loading={!data} onChange={setPage} />}

            {dialog?.kind === 'list' && <PriceListModal company={company} list={dialog.value} onClose={() => setDialog(null)} onSaved={listSaved} />}
            {dialog?.kind === 'price' && <PriceModal company={company} list={list} price={dialog.value} onClose={() => setDialog(null)} onSaved={pricesChanged} />}
            {dialog?.kind === 'remove' && (
                <ConfirmDialog title={`Remove the price of ${dialog.value.sku}?`} confirmLabel="Remove" loading={removing}
                               message="New orders will need a price typed in. Existing orders keep theirs." onConfirm={remove} onClose={() => setDialog(null)} />
            )}
        </div>
    );
}
