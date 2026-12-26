import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { ClipboardCheck, Plus, Settings2 } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import { CompanyFilter, CompanyNeeded, FilterSelect } from '@/components/ListFilters.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import CountStatus from '@/modules/inventory/CountStatus.jsx';
import { COUNT_STATUSES } from '@/modules/inventory/countStatuses.js';
import InventorySettingsModal from '@/modules/inventory/InventorySettingsModal.jsx';
import StartCountModal from '@/modules/inventory/StartCountModal.jsx';
import { listCounts } from '@/modules/inventory/stockCountApi.js';
import { useCompanies } from '@/modules/organization/useCompanies.js';
import { describeError } from '@/utils/errors.js';

export default function StockCountsPage() {
    const { can } = useAuth();
    const toast = useToast();
    const navigate = useNavigate();
    const { companies, companyId, setCompanyId, company, none, error: setupError } = useCompanies();
    const [status, setStatus] = useState('');
    const [page, setPage] = useState(0);
    const [data, setData] = useState(null);
    const [loadError, setLoadError] = useState(null);
    const [dialog, setDialog] = useState(null);   // start | rules
    const error = setupError ?? loadError;

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setData(null);
        setLoadError(null);
        listCounts(companyId, { status, page })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setLoadError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, status, page]);

    const fromStart = (setter) => (value) => {
        setter(value);
        setPage(0);
    };

    if (none) return <CompanyNeeded title="Stock counts" icon={ClipboardCheck} />;

    const startButton = can('inventory.count.record') && company && <Button icon={Plus} onClick={() => setDialog('start')}>New count</Button>;

    return (
        <div>
            <PageHeader title="Stock counts" description="Count what is really in a warehouse. The stock is corrected once someone else approves the result."
                        actions={(
                            <>
                                {can('inventory.settings.manage') && company && <Button variant="secondary" icon={Settings2} onClick={() => setDialog('rules')}>Rules</Button>}
                                {startButton}
                            </>
                        )} />
            <div className="mb-4 flex flex-wrap items-center gap-3">
                <CompanyFilter companies={companies} value={companyId} onChange={fromStart(setCompanyId)} />
                <FilterSelect label="Status" value={status} onChange={fromStart(setStatus)}>
                    <option value="">All statuses</option>
                    {Object.entries(COUNT_STATUSES).map(([value, s]) => <option key={value} value={value}>{s.label}</option>)}
                </FilterSelect>
            </div>

            <Card className="overflow-hidden">
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!error && !data && <Skeleton />}
                {!error && data?.items.length === 0 && (
                    <EmptyState icon={ClipboardCheck} title={status ? 'No counts match' : 'No stock counts yet'}
                                description={status ? 'Try a different status.' : 'Start one to check the shelves against the system.'} action={!status && startButton} />
                )}
                {!error && data?.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                {['Number', 'Warehouse', 'Reason', 'Started', 'Status'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                                <th className="px-5 py-3 text-right font-semibold">Counted</th>
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((c) => (
                                <tr key={c.id} className="transition hover:bg-slate-50/60">
                                    <td className="whitespace-nowrap px-5 py-3.5">
                                        <Link to={`/inventory/counts/${companyId}/${c.id}`} className="font-mono text-xs font-semibold text-indigo-600 hover:text-indigo-500">{c.number}</Link>
                                    </td>
                                    <td className="px-5 py-3.5 text-slate-700">{c.warehouseCode} · {c.warehouseName}</td>
                                    <td className="max-w-xs truncate px-5 py-3.5 text-slate-600">{c.reason}</td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">
                                        {new Date(c.createdAt).toLocaleDateString()} <span className="text-xs text-slate-400">by {c.createdBy}</span>
                                    </td>
                                    <td className="px-5 py-3.5"><CountStatus status={c.status} /></td>
                                    <td className="whitespace-nowrap px-5 py-3.5 text-right tabular-nums text-slate-600">{c.counted} of {c.lines}</td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>
            <Pager page={page} hasMore={Boolean(data?.hasMore)} loading={!data} onChange={setPage} />

            {dialog === 'start' && <StartCountModal company={company} onClose={() => setDialog(null)} onStarted={(c) => navigate(`/inventory/counts/${companyId}/${c.id}`)} />}
            {dialog === 'rules' && (
                <InventorySettingsModal company={company} onClose={() => setDialog(null)} onSaved={(message) => { setDialog(null); toast.success(message); }} />
            )}
        </div>
    );
}
