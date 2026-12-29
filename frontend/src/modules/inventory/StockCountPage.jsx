import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, Ban, Check, ClipboardCheck, PackagePlus, Send, Undo2 } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Fact from '@/components/Fact.jsx';
import { FilterSelect, SearchBox } from '@/components/ListFilters.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import EndOrderModal from '@/modules/documents/EndOrderModal.jsx';
import AddFoundModal from '@/modules/inventory/AddFoundModal.jsx';
import ApproveCountModal from '@/modules/inventory/ApproveCountModal.jsx';
import CountRow from '@/modules/inventory/CountRow.jsx';
import CountStatus from '@/modules/inventory/CountStatus.jsx';
import { countAction, getCount, listCountLines } from '@/modules/inventory/stockCountApi.js';
import SubmitCountModal from '@/modules/inventory/SubmitCountModal.jsx';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

const REASONS = {
    cancel: { title: 'Cancel this count?', description: 'Everything entered so far stays on record, but the stock is not changed.', action: 'Cancel count', done: 'Count cancelled' },
    'send-back': { title: 'Send this count back?', description: 'The entries are kept, and people can count again before it is submitted once more.', action: 'Send back', done: 'Count sent back' },
};

export default function StockCountPage() {
    const { companyId, countId } = useParams();
    const { can } = useAuth();
    const toast = useToast();
    const [count, setCount] = useState(null);
    const [lines, setLines] = useState(null);
    const [error, setError] = useState(null);
    const [show, setShow] = useState('ALL');
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [page, setPage] = useState(0);
    const [reloadKey, setReloadKey] = useState(0);
    const [dialog, setDialog] = useState(null);   // add | submit | approve | send-back | cancel

    useEffect(() => {
        let cancelled = false;
        setError(null);
        getCount(companyId, countId)
            .then((c) => !cancelled && setCount(c))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, countId, reloadKey]);

    useEffect(() => {
        let cancelled = false;
        setLines(null);
        listCountLines(companyId, countId, { show, q, page })
            .then((result) => !cancelled && setLines({ ...result, loadedAt: Date.now() }))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, countId, show, q, page, reloadKey]);

    // The line shows its own result; only the totals above the sheet need refreshing.
    function refreshTotals() {
        getCount(companyId, countId).then(setCount).catch(() => {});
    }

    async function act(action, body, message) {
        await countAction(companyId, countId, action, { version: count.version, ...body });
        setDialog(null);
        toast.success(message);
        setReloadKey((k) => k + 1);
    }

    const fromStart = (setter) => (value) => {
        setter(value);
        setPage(0);
    };

    const back = (
        <Link to="/inventory/counts" className="mb-4 inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 hover:text-slate-800">
            <ArrowLeft size={14} aria-hidden="true" /> All stock counts
        </Link>
    );
    if (!count) return <div>{back}{error ? <ErrorText>{error}</ErrorText> : <Skeleton />}</div>;

    const counting = count.status === 'COUNTING';
    const editable = counting && can('inventory.count.record');
    const showValue = count.valueDifference !== null;
    const posted = count.status === 'POSTED';

    return (
        <div>
            {back}
            <PageHeader title={count.number} description={`${count.warehouseCode} · ${count.warehouseName} · ${count.reason}`}
                        actions={(
                            <>
                                {editable && <Button variant="secondary" icon={Ban} onClick={() => setDialog('cancel')}>Cancel count</Button>}
                                {editable && can('inventory.product.read') && <Button variant="secondary" icon={PackagePlus} onClick={() => setDialog('add')}>Add product</Button>}
                                {editable && <Button icon={Send} disabled={count.counted === 0} onClick={() => setDialog('submit')}>Submit</Button>}
                                {count.returnable && <Button variant="secondary" icon={Undo2} onClick={() => setDialog('send-back')}>Send back</Button>}
                                {count.approvable && <Button icon={Check} onClick={() => setDialog('approve')}>Approve</Button>}
                            </>
                        )} />
            {error && <ErrorText className="mb-4">{error}</ErrorText>}

            <Card className="mb-6 p-5">
                <dl className="grid grid-cols-2 gap-5 sm:grid-cols-4">
                    <Fact label="Status">
                        <CountStatus status={count.status} /> {count.selfApproved && <Badge tone="amber">Self-approved</Badge>}
                    </Fact>
                    <Fact label="Counted">{count.counted} of {count.lines}</Fact>
                    <Fact label="Differences">{count.different}{count.problems > 0 && <> <Badge tone="amber">{count.problems} to resolve</Badge></>}</Fact>
                    {showValue && <Fact label={posted ? 'Value corrected' : 'Estimated value'}><span className="font-mono tabular-nums">{groupDigits(count.valueDifference)}</span> {count.currency}</Fact>}
                    <Fact label="Covers">{count.categoryName ? `Only ${count.categoryName}` : 'Everything in the warehouse'}</Fact>
                    <Fact label="Started by">{count.createdBy}, {new Date(count.createdAt).toLocaleString()}</Fact>
                    {count.submittedBy && <Fact label="Submitted by">{count.submittedBy}, {new Date(count.submittedAt).toLocaleString()}</Fact>}
                    {count.approvedBy && <Fact label="Approved by">{count.approvedBy}, {new Date(count.approvedAt).toLocaleString()}</Fact>}
                    {count.endReason && <Fact label="Why cancelled">{count.endReason}</Fact>}
                    {counting && count.sentBackReason && <Fact label="Why sent back">{count.sentBackReason}</Fact>}
                </dl>
                {count.status === 'SUBMITTED' && can('inventory.count.approve') && !count.approvable && (
                    <p className="mt-5 border-t border-slate-100 pt-4 text-sm text-slate-600">You took part in this count, so someone else has to approve it.</p>
                )}
            </Card>

            <div className="mb-4 flex flex-wrap items-center gap-3">
                <SearchBox label="Search by SKU, product, batch or serial number" value={search} onChange={fromStart(setSearch)} />
                <FilterSelect label="Show" value={show} onChange={fromStart(setShow)}>
                    <option value="ALL">All products</option>
                    <option value="UNCOUNTED">Not counted</option>
                    <option value="DIFFERENT">With a difference</option>
                    <option value="PROBLEM">To resolve</option>
                </FilterSelect>
            </div>

            <Card className="overflow-hidden">
                {!lines && !error && <Skeleton />}
                {lines?.items.length === 0 && (
                    <EmptyState icon={ClipboardCheck} title={q || show !== 'ALL' ? 'No products match' : 'The sheet is empty'}
                                description={q || show !== 'ALL' ? 'Try a different search or filter.' : 'The system has nothing in this warehouse. Add the products you find.'} />
                )}
                {lines?.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                <th className="px-5 py-3 font-semibold">Product</th>
                                {['Counted', 'System', 'Difference', ...(showValue ? [`Value ${count.currency}`] : [])].map((h) => <th key={h} className="px-5 py-3 text-right font-semibold">{h}</th>)}
                                <th className="px-5 py-3 font-semibold">Note</th>
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {lines.items.map((l) => (
                                <CountRow key={`${l.id}:${lines.loadedAt}`} companyId={companyId} countId={countId} initial={l} editable={editable}
                                          showValue={showValue} onSaved={refreshTotals} />
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>
            {counting && lines?.items.length > 0 && <p className="mt-3 text-xs text-slate-500">What the system expects appears once you have entered your own count. Entries save as you go; clear one to take it back.</p>}
            <Pager page={page} hasMore={Boolean(lines?.hasMore)} loading={!lines} onChange={setPage} />

            {dialog === 'add' && (
                <AddFoundModal count={count} onClose={() => setDialog(null)}
                               onAdded={(l) => { setDialog(null); setShow('ALL'); setSearch(l.lotCode ?? l.sku); setPage(0); setReloadKey((k) => k + 1); toast.success(`${l.sku} is on the sheet`); }} />
            )}
            {dialog === 'submit' && <SubmitCountModal count={count} onClose={() => setDialog(null)} submit={(body) => act('submit', body, 'Count submitted for approval')} />}
            {dialog === 'approve' && <ApproveCountModal count={count} onClose={() => setDialog(null)} submit={(body) => act('approve', body, 'Count posted. The stock is corrected.')} />}
            {REASONS[dialog] && <EndOrderModal {...REASONS[dialog]} onClose={() => setDialog(null)} submit={(reason) => act(dialog, { reason }, REASONS[dialog].done)} />}
        </div>
    );
}
