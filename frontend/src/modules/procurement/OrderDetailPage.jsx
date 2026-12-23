import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, Ban, Check, PackageCheck, Pencil, SquareCheckBig, Undo2 } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ConfirmDialog from '@/components/ConfirmDialog.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import OrderForm from '@/modules/procurement/OrderForm.jsx';
import OrderStatus from '@/modules/procurement/OrderStatus.jsx';
import { getOrder, orderAction } from '@/modules/procurement/procurementApi.js';
import ReceiveModal from '@/modules/procurement/ReceiveModal.jsx';
import ReturnModal from '@/modules/procurement/ReturnModal.jsx';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

const ENDINGS = {
    cancel: { title: 'Cancel this order?', description: 'Nothing can be received against a cancelled order.', action: 'Cancel order', done: 'Order cancelled' },
    close: { title: 'Close this order?', description: 'Nothing more will be received, even if some items came up short.', action: 'Close order', done: 'Order closed' },
};

function EndOrderModal({ kind, order, onClose, onDone }) {
    const config = ENDINGS[kind];
    const [reason, setReason] = useState('');
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            onDone(await orderAction(order.companyId, order.id, kind, { version: order.version, reason: reason.trim() }), config.done);
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={config.title} description={config.description}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Go back</Button>
                       <Button variant="danger" type="submit" form="end-order" loading={saving} disabled={!reason.trim()}>{config.action}</Button>
                   </>
               )}>
            <form id="end-order" onSubmit={onSubmit} className="grid gap-4">
                <TextField label="Reason" required maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)} hint="Kept on record." />
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}

function Fact({ label, children }) {
    return (
        <div>
            <dt className="text-xs font-medium uppercase tracking-wider text-slate-500">{label}</dt>
            <dd className="mt-1 text-sm text-slate-900">{children}</dd>
        </div>
    );
}

export default function OrderDetailPage() {
    const { companyId, orderId } = useParams();
    const { can } = useAuth();
    const toast = useToast();
    const [order, setOrder] = useState(null);
    const [error, setError] = useState(null);
    const [reloadKey, setReloadKey] = useState(0);
    const [dialog, setDialog] = useState(null);   // approve | receive | cancel | close
    const [takingBack, setTakingBack] = useState(null);   // { kind, receipt }
    const [editing, setEditing] = useState(false);
    const [approving, setApproving] = useState(false);

    useEffect(() => {
        let cancelled = false;
        setError(null);
        getOrder(companyId, orderId)
            .then((o) => !cancelled && setOrder(o))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, orderId, reloadKey]);

    function changed(next, message) {
        setOrder(next);
        setDialog(null);
        setEditing(false);
        toast.success(message);
    }

    async function approve() {
        setApproving(true);
        try {
            changed(await orderAction(companyId, orderId, 'approve', { version: order.version }), 'Order approved');
        } catch (err) {
            setDialog(null);
            toast.error(describeError(err));
        } finally {
            setApproving(false);
        }
    }

    const back = (
        <Link to="/purchasing/orders" className="mb-4 inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 hover:text-slate-800">
            <ArrowLeft size={14} aria-hidden="true" /> All purchase orders
        </Link>
    );
    if (!order) return <div>{back}{error ? <ErrorText>{error}</ErrorText> : <Skeleton />}</div>;

    if (editing) {
        return (
            <div>
                <PageHeader title={`Edit ${order.number}`} description="Only drafts can be edited. Whoever edits an order cannot approve it." />
                <OrderForm company={{ id: order.companyId, baseCurrency: order.baseCurrency }} order={order}
                           onCancel={() => setEditing(false)} onSaved={(o) => changed(o, 'Order saved')} />
            </div>
        );
    }

    const is = (...statuses) => statuses.includes(order.status);
    const canManage = can('procurement.order.manage');

    return (
        <div>
            {back}
            <PageHeader title={order.number} description={`${order.supplierCode} · ${order.supplierName}`}
                        actions={(
                            <>
                                {canManage && is('DRAFT', 'APPROVED') && <Button variant="secondary" icon={Ban} onClick={() => setDialog('cancel')}>Cancel order</Button>}
                                {canManage && is('PARTIALLY_RECEIVED', 'RECEIVED') && <Button variant="secondary" icon={SquareCheckBig} onClick={() => setDialog('close')}>Close</Button>}
                                {canManage && is('DRAFT') && <Button variant="secondary" icon={Pencil} onClick={() => setEditing(true)}>Edit</Button>}
                                {order.approvable && <Button icon={Check} onClick={() => setDialog('approve')}>Approve</Button>}
                                {can('procurement.receipt.post') && is('APPROVED', 'PARTIALLY_RECEIVED') && <Button icon={PackageCheck} onClick={() => setDialog('receive')}>Receive goods</Button>}
                            </>
                        )} />
            {error && <ErrorText className="mb-4">{error}</ErrorText>}

            <Card className="mb-6 p-5">
                <dl className="grid grid-cols-2 gap-5 sm:grid-cols-4">
                    <Fact label="Status">
                        <OrderStatus status={order.status} /> {order.selfApproved && <Badge tone="amber">Self-approved</Badge>}
                    </Fact>
                    <Fact label="Deliver to">{order.warehouseCode} · {order.warehouseName}</Fact>
                    <Fact label="Ordered">{order.orderDate}</Fact>
                    <Fact label="Expected">{order.expectedDate ?? '–'}</Fact>
                    <Fact label="Prepared by">{order.createdBy}</Fact>
                    <Fact label="Approved by">{order.approvedBy ? `${order.approvedBy}, ${new Date(order.approvedAt).toLocaleString()}` : '–'}</Fact>
                    {order.currency !== order.baseCurrency && <Fact label="Exchange rate">1 {order.currency} = {order.exchangeRate} {order.baseCurrency}</Fact>}
                    {order.endReason && <Fact label={is('CANCELLED') ? 'Why cancelled' : 'Why closed'}>{order.endReason}</Fact>}
                </dl>
                {order.note && <p className="mt-5 whitespace-pre-line border-t border-slate-100 pt-4 text-sm text-slate-600">{order.note}</p>}
            </Card>

            <Card className="mb-6 overflow-hidden">
                <div className="overflow-x-auto">
                    <table className="w-full text-left text-sm">
                        <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                        <tr>
                            <th className="px-5 py-3 font-semibold">Product</th>
                            {['Ordered', 'Received', 'Unit price', 'Tax %', 'Net'].map((h) => <th key={h} className="px-5 py-3 text-right font-semibold">{h}</th>)}
                        </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-100">
                        {order.lines.map((l) => (
                            <tr key={l.id}>
                                <td className="px-5 py-3.5">
                                    <span className="font-mono text-xs font-semibold text-slate-700">{l.sku}</span> <span className="text-slate-900">{l.productName}</span>
                                    {l.description && <p className="text-xs text-slate-500">{l.description}</p>}
                                </td>
                                <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums">{groupDigits(l.quantity)} <span className="text-xs text-slate-400">{l.uomCode}</span></td>
                                <td className={`px-5 py-3.5 text-right font-mono tabular-nums ${Number(l.outstandingQuantity) > 0 ? 'text-slate-500' : 'text-emerald-600'}`}>{groupDigits(l.receivedQuantity)}</td>
                                <td className="px-5 py-3.5 text-right font-mono tabular-nums">{groupDigits(l.unitPrice)}</td>
                                <td className="px-5 py-3.5 text-right font-mono tabular-nums">{l.taxPercent}</td>
                                <td className="px-5 py-3.5 text-right font-mono tabular-nums">{groupDigits(l.netAmount)}</td>
                            </tr>
                        ))}
                        </tbody>
                        <tfoot className="border-t border-slate-200 text-right">
                        <tr><td colSpan={5} className="px-5 pt-3 text-slate-500">Net</td><td className="px-5 pt-3 font-mono tabular-nums">{groupDigits(order.netTotal)}</td></tr>
                        <tr><td colSpan={5} className="px-5 text-slate-500">Tax</td><td className="px-5 font-mono tabular-nums">{groupDigits(order.taxTotal)}</td></tr>
                        <tr className="font-semibold"><td colSpan={5} className="px-5 pb-3">Total {order.currency}</td><td className="px-5 pb-3 font-mono tabular-nums">{groupDigits(order.total)}</td></tr>
                        {order.currency !== order.baseCurrency && (
                            <tr className="text-slate-500"><td colSpan={5} className="px-5 pb-3">In {order.baseCurrency}</td><td className="px-5 pb-3 font-mono tabular-nums">{groupDigits(order.baseTotal)}</td></tr>
                        )}
                        </tfoot>
                    </table>
                </div>
            </Card>

            <h2 className="mb-3 font-semibold text-slate-900">Goods receipts</h2>
            {order.receipts.length === 0 && <p className="text-sm text-slate-500">Nothing has been received yet.</p>}
            <div className="grid gap-3">
                {order.receipts.map((r) => (
                    <Card key={r.id} className="p-5">
                        <div className="flex flex-wrap items-baseline justify-between gap-2">
                            <p className="font-mono text-xs font-semibold text-slate-700">{r.number}</p>
                            <p className="text-xs text-slate-500">{new Date(r.receivedAt).toLocaleString()} · {r.warehouseCode} · by {r.createdBy}</p>
                        </div>
                        <ul className="mt-2 text-sm text-slate-700">
                            {r.lines.map((l) => (
                                <li key={l.id}>
                                    {l.quantity} {l.uomCode} · {l.sku} {l.productName}
                                    {Number(l.returnedQuantity) > 0 && <span className="text-rose-600"> ({l.returnedQuantity} taken back)</span>}
                                </li>
                            ))}
                        </ul>
                        {(r.deliveryNote || r.note) && <p className="mt-2 text-xs text-slate-500">{[r.deliveryNote && `Delivery note ${r.deliveryNote}`, r.note].filter(Boolean).join(' · ')}</p>}
                        {can('procurement.return.post') && r.lines.some((l) => Number(l.returnableQuantity) > 0) && (
                            <div className="mt-3 flex gap-2">
                                <Button variant="secondary" size="sm" icon={Undo2} onClick={() => setTakingBack({ kind: 'RETURN', receipt: r })}>Return to supplier</Button>
                                <Button variant="ghost" size="sm" onClick={() => setTakingBack({ kind: 'CORRECTION', receipt: r })}>Correct a mistake</Button>
                            </div>
                        )}
                    </Card>
                ))}
            </div>

            {order.returns.length > 0 && (
                <>
                    <h2 className="mb-3 mt-6 font-semibold text-slate-900">Corrections and returns</h2>
                    <div className="grid gap-3">
                        {order.returns.map((r) => (
                            <Card key={r.id} className="p-5">
                                <div className="flex flex-wrap items-center justify-between gap-2">
                                    <p className="flex items-center gap-2">
                                        <span className="font-mono text-xs font-semibold text-slate-700">{r.number}</span>
                                        <Badge tone={r.kind === 'RETURN' ? 'rose' : 'amber'}>{r.kind === 'RETURN' ? 'Returned to supplier' : 'Correction'}</Badge>
                                        {r.kind === 'RETURN' && r.reopensOrder && <Badge tone="indigo">Replacement expected</Badge>}
                                    </p>
                                    <p className="text-xs text-slate-500">{new Date(r.returnedAt).toLocaleString()} · from {r.receiptNumber} · {r.warehouseCode} · by {r.createdBy}</p>
                                </div>
                                <ul className="mt-2 text-sm text-slate-700">
                                    {r.lines.map((l) => <li key={l.id}>−{l.quantity} {l.uomCode} · {l.sku} {l.productName}</li>)}
                                </ul>
                                <p className="mt-2 text-xs text-slate-500">{[r.reason, r.supplierReference && `Supplier reference ${r.supplierReference}`].filter(Boolean).join(' · ')}</p>
                            </Card>
                        ))}
                    </div>
                </>
            )}

            {takingBack && (
                <ReturnModal kind={takingBack.kind} receipt={takingBack.receipt} order={order} onClose={() => setTakingBack(null)}
                             onSaved={(message) => { setTakingBack(null); toast.success(message); setReloadKey((k) => k + 1); }} />
            )}
            {dialog === 'approve' && (
                <ConfirmDialog tone="primary" title={`Approve ${order.number}?`} confirmLabel="Approve" loading={approving}
                               message={`This commits ${groupDigits(order.total)} ${order.currency} to ${order.supplierName}. The order cannot be edited afterwards.`}
                               onConfirm={approve} onClose={() => setDialog(null)} />
            )}
            {dialog === 'receive' && (
                <ReceiveModal order={order} onClose={() => setDialog(null)}
                              onSaved={(message) => { setDialog(null); toast.success(message); setReloadKey((k) => k + 1); }} />
            )}
            {ENDINGS[dialog] && <EndOrderModal kind={dialog} order={order} onClose={() => setDialog(null)} onDone={changed} />}
        </div>
    );
}
