import { Fragment, useEffect, useState } from 'react';
import { ChevronDown, ChevronLeft, ChevronRight, ScrollText } from 'lucide-react';
import Avatar from '@/components/Avatar.jsx';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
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
    { value: 'role', label: 'Roles' },
    { value: 'membership', label: 'Members' },
    { value: 'invitation', label: 'Invitations' },
    { value: 'tenant', label: 'Organization' },
    { value: 'product', label: 'Products' },
    { value: 'product_category', label: 'Categories' },
    { value: 'uom', label: 'Units of measure' },
    { value: 'stock', label: 'Stock adjustments' },
    { value: 'supplier', label: 'Suppliers' },
];

function toneFor(action) {
    if (/(created|added|reactivated)$/.test(action)) return 'emerald';
    if (/(removed|deleted)$/.test(action)) return 'rose';
    if (/suspended$/.test(action)) return 'amber';
    return 'indigo';
}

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

    const filter = (
        <select
            aria-label="Filter by record type"
            value={entityType}
            onChange={(e) => changeFilter(e.target.value)}
            className="rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10"
        >
            {ENTITY_TYPES.map((t) => <option key={t.value} value={t.value}>{t.label}</option>)}
        </select>
    );

    return (
        <div>
            <PageHeader title="Audit trail" description="An append-only record of who changed what, and when." actions={filter} />

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && data.items.length === 0 && (
                    <EmptyState icon={ScrollText} title="No events yet" description="Changes to your organization will be recorded here." />
                )}
                {data.items.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                {['When', 'Action', 'By', 'Request', ''].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((e) => (
                                <Fragment key={e.id}>
                                    <tr className="transition hover:bg-slate-50/60">
                                        <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{new Date(e.createdAt).toLocaleString()}</td>
                                        <td className="px-5 py-3.5"><Badge tone={toneFor(e.action)}>{e.action}</Badge></td>
                                        <td className="px-5 py-3.5">
                                            {e.actorName || e.actorEmail ? (
                                                <span className="flex items-center gap-2">
                            <Avatar name={e.actorName ?? e.actorEmail} size={24} />
                                                    {e.actorName ?? e.actorEmail}
                          </span>
                                            ) : 'System'}
                                        </td>
                                        <td className="px-5 py-3.5 font-mono text-xs text-slate-400">{e.requestId?.slice(0, 8)}</td>
                                        <td className="px-5 py-3.5 text-right">
                                            <Button variant="ghost" size="sm" onClick={() => setOpenId(openId === e.id ? null : e.id)}>
                                                Details
                                                <ChevronDown size={14} className={`transition ${openId === e.id ? 'rotate-180' : ''}`} aria-hidden="true" />
                                            </Button>
                                        </td>
                                    </tr>
                                    {openId === e.id && (
                                        <tr>
                                            <td colSpan={5} className="bg-slate-50 px-5 py-3">
                          <pre className="overflow-x-auto rounded-lg bg-slate-900 p-4 text-xs leading-relaxed text-slate-100">
                            {JSON.stringify(e.summary, null, 2)}
                          </pre>
                                            </td>
                                        </tr>
                                    )}
                                </Fragment>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>

            <div className="mt-4 flex items-center justify-end gap-2">
                <span className="mr-2 text-sm text-slate-500">Page {page + 1}</span>
                <Button variant="secondary" size="sm" icon={ChevronLeft} disabled={page === 0 || loading} onClick={() => setPage((p) => p - 1)}>Newer</Button>
                <Button variant="secondary" size="sm" disabled={!data.hasMore || loading} onClick={() => setPage((p) => p + 1)}>
                    Older <ChevronRight size={14} aria-hidden="true" />
                </Button>
            </div>
        </div>
    );
}
