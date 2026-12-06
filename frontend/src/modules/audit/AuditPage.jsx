import { Fragment, useEffect, useState } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { listAuditEvents } from '@/modules/audit/auditApi.js';
import { describeError } from '@/utils/errors.js';

const PAGE_SIZE = 25;
const ENTITY_TYPES = [
    { value: '', label: 'All records' },
    { value: 'company', label: 'Companies' },
    { value: 'branch', label: 'Branches' },
    { value: 'department', label: 'Departments' },
    { value: 'cost_center', label: 'Cost centres' },
    { value: 'warehouse', label: 'Warehouses' },
];

export default function AuditPage() {
    const { tenantId } = useAuth();
    const [entityType, setEntityType] = useState('');
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState(null);
    const [openId, setOpenId] = useState(null);

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setError(null);
        listAuditEvents({ entityType, page, size: PAGE_SIZE })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [tenantId, entityType, page]);

    function changeFilter(value) {
        setEntityType(value);
        setPage(0);
        setOpenId(null);
    }

    return (
        <div className="grid gap-4">
            <div className="flex flex-wrap items-center gap-3">
                <h2 className="text-xl font-semibold">Audit trail</h2>
                <div className="flex-1" />
                <select
                    aria-label="Filter by record type"
                    value={entityType}
                    onChange={(e) => changeFilter(e.target.value)}
                    className="rounded-md border border-slate-300 bg-white px-2 py-1.5 text-sm"
                >
                    {ENTITY_TYPES.map((t) => <option key={t.value} value={t.value}>{t.label}</option>)}
                </select>
            </div>

            <Card className="overflow-x-auto">
                {loading && <p className="text-slate-500">Loading…</p>}
                <ErrorText>{error}</ErrorText>
                {!loading && !error && data.items.length === 0 && <p className="text-slate-500">No events yet.</p>}
                {data.items.length > 0 && (
                    <table className="w-full text-left text-sm">
                        <thead className="text-slate-500">
                        <tr>
                            {['When', 'Action', 'Record', 'By', 'Request', ''].map((h) => (
                                <th key={h} className="border-b border-slate-200 px-3 py-2 font-semibold">{h}</th>
                            ))}
                        </tr>
                        </thead>
                        <tbody>
                        {data.items.map((e) => (
                            <Fragment key={e.id}>
                                <tr className="border-b border-slate-100">
                                    <td className="whitespace-nowrap px-3 py-2">{new Date(e.createdAt).toLocaleString()}</td>
                                    <td className="px-3 py-2">
                                        <span className="rounded bg-slate-100 px-1.5 py-0.5 font-mono text-xs">{e.action}</span>
                                    </td>
                                    <td className="px-3 py-2">{e.entityType}</td>
                                    <td className="px-3 py-2">{e.actorName ?? e.actorEmail ?? 'System'}</td>
                                    <td className="px-3 py-2 font-mono text-xs text-slate-500">{e.requestId?.slice(0, 8)}</td>
                                    <td className="px-3 py-2 text-right">
                                        <Button variant="ghost" onClick={() => setOpenId(openId === e.id ? null : e.id)}>
                                            {openId === e.id ? 'Hide' : 'Details'}
                                        </Button>
                                    </td>
                                </tr>
                                {openId === e.id && (
                                    <tr className="border-b border-slate-100 bg-slate-50">
                                        <td colSpan={6} className="px-3 py-2">
                                            <pre className="overflow-x-auto text-xs">{JSON.stringify(e.summary, null, 2)}</pre>
                                        </td>
                                    </tr>
                                )}
                            </Fragment>
                        ))}
                        </tbody>
                    </table>
                )}
            </Card>

            <div className="flex items-center justify-end gap-2">
                <span className="text-sm text-slate-500">Page {page + 1}</span>
                <Button variant="secondary" disabled={page === 0 || loading} onClick={() => setPage((p) => p - 1)}>
                    <ChevronLeft size={14} aria-hidden="true" /> Newer
                </Button>
                <Button variant="secondary" disabled={!data.hasMore || loading} onClick={() => setPage((p) => p + 1)}>
                    Older <ChevronRight size={14} aria-hidden="true" />
                </Button>
            </div>
        </div>
    );
}