import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, Ban, Check, FileText, PackageOpen, Pencil, SquareCheckBig, Truck, Undo2 } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ConfirmDialog from '@/components/ConfirmDialog.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Fact from '@/components/Fact.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import EndOrderModal from '@/modules/documents/EndOrderModal.jsx';
import LotList from '@/modules/inventory/LotList.jsx';
import QuoteModal from '@/modules/sales/QuoteModal.jsx';
import { getSalesOrder, salesOrderAction } from '@/modules/sales/salesApi.js';
import SalesOrderForm from '@/modules/sales/SalesOrderForm.jsx';
import SalesStatus from '@/modules/sales/SalesStatus.jsx';
import ShipModal from '@/modules/sales/ShipModal.jsx';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

const ENDINGS = {
    cancel: { title: 'Cancel this order?', description: 'Its reserved stock becomes available to others.', action: 'Cancel order', done: 'Order cancelled' },
    close: { title: 'Close this order?', description: 'The rest will not be shipped. Its reserved stock becomes available to others.', action: 'Close order', done: 'Order closed' },
};
const NUMBER = 'whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums';

export default function SalesOrderPage() {
    const { companyId, orderId } = useParams();
    const { can } = useAuth();
    const toast = useToast();
    const [order, setOrder] = useState(null);
    const [error, setError] = useState(null);
    const [reloadKey, setReloadKey] = useState(0);
    const [dialog, setDialog] = useState(null);   // quote | confirm | ship | cancel | close
    const [editing, setEditing] = useState(false);
    const [busy, setBusy] = useState(null);

    useEffect(() => {
        let cancelled = false;
        setError(null);
        getSalesOrder(companyId, orderId)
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

    async function run(action, message) {
        setBusy(action);
        try {
            const next = await salesOrderAction(companyId, orderId, action, { version: order.version });
            changed(next, message(next));
        } catch (err) {
            setDialog(null);
            toast.error(describeError(err));
        } finally {
            setBusy(null);
        }
    }

    const back = (
        <Link to="/sales/orders" className="mb-4 inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 hover:text-slate-800">
            <ArrowLeft size={14} aria-hidden="true" /> All sales orders
        </Link>
    );
    if (!order) return <div>{back}{error ? <ErrorText>{error}</ErrorText> : <Skeleton />}</div>;

    if (editing) {
        return (
            <div>
                <PageHeader title={`Edit ${order.number}`} description="Only drafts can be edited." />
                <SalesOrderForm company={{ id: order.companyId, baseCurrency: order.baseCurrency }} order={order}
                                onCancel={() => setEditing(false)} onSaved={(o) => changed(o, 'Order saved')} />
            </div>
        );
    }

    const is = (...statuses) => statuses.includes(order.status);
    const open = is('CONFIRMED', 'PARTIALLY_SHIPPED');
    const short = order.lines.some((l) => Number(l.backorderedQuantity) > 0);
    const held = order.lines.some((l) => Number(l.reservedQuantity) > 0);
    const canManage = can('sales.order.manage');
    const covered = (o) => (o.lines.some((l) => Number(l.backorderedQuantity) > 0) ? 'Some items are backordered.' : 'Everything is reserved.');
    // Free stock only matters while something is still to be reserved.
    const showAvailable = is('DRAFT', 'QUOTED') || short;
    const columns = ['Ordered', ...(open || is('SHIPPED', 'CLOSED') ? ['Shipped'] : []), ...(open ? ['Reserved', 'Backordered'] : []),
        ...(showAvailable ? ['Free stock'] : []), 'Unit price', 'Tax %', 'Net'];
    const cell = (l) => ({
        Ordered: <>{groupDigits(l.quantity)} <span className="text-xs text-slate-400">{l.uomCode}</span></>,
        Shipped: groupDigits(l.shippedQuantity),
        Reserved: groupDigits(l.reservedQuantity),
        Backordered: <span className={Number(l.backorderedQuantity) > 0 ? 'font-semibold text-amber-600' : 'text-slate-400'}>{groupDigits(l.backorderedQuantity)}</span>,
        'Free stock': <span className="text-slate-500">{groupDigits(l.availableQuantity)}</span>,
        'Unit price': groupDigits(l.unitPrice),
        'Tax %': l.taxPercent,
        Net: groupDigits(l.netAmount),
    });
    const total = (label, value, className = '') => (
        <tr className={className}><td colSpan={columns.length} className="px-5 py-1">{label}</td><td className="px-5 py-1 font-mono tabular-nums">{groupDigits(value)}</td></tr>
    );

    return (
        <div>
            {back}
            <PageHeader title={order.number} description={`${order.customerCode} · ${order.customerName}`}
                        actions={(
                            <>
                                {canManage && is('DRAFT', 'QUOTED', 'CONFIRMED') && <Button variant="secondary" icon={Ban} onClick={() => setDialog('cancel')}>Cancel order</Button>}
                                {canManage && is('PARTIALLY_SHIPPED') && <Button variant="secondary" icon={SquareCheckBig} onClick={() => setDialog('close')}>Close</Button>}
                                {canManage && is('DRAFT') && <Button variant="secondary" icon={Pencil} onClick={() => setEditing(true)}>Edit</Button>}
                                {canManage && is('DRAFT') && <Button variant="secondary" icon={FileText} onClick={() => setDialog('quote')}>Quote</Button>}
                                {canManage && is('QUOTED') && <Button variant="secondary" icon={Undo2} loading={busy === 'revise'} onClick={() => run('revise', () => 'Back to draft')}>Revise</Button>}
                                {canManage && is('DRAFT', 'QUOTED') && <Button icon={Check} onClick={() => setDialog('confirm')}>Confirm</Button>}
                                {canManage && open && short && <Button variant="secondary" icon={PackageOpen} loading={busy === 'reserve'} onClick={() => run('reserve', covered)}>Reserve stock</Button>}
                                {can('sales.shipment.post') && open && held && <Button icon={Truck} onClick={() => setDialog('ship')}>Ship</Button>}
                            </>
                        )} />
            {error && <ErrorText className="mb-4">{error}</ErrorText>}

            <Card className="mb-6 p-5">
                <dl className="grid grid-cols-2 gap-5 sm:grid-cols-4">
                    <Fact label="Status"><SalesStatus status={order.status} backordered={open && short} /></Fact>
                    <Fact label="Ship from">{order.warehouseCode} · {order.warehouseName}</Fact>
                    <Fact label="Ordered">{order.orderDate}</Fact>
                    <Fact label="Wanted by">{order.requestedDate ?? '–'}</Fact>
                    {order.quoteNumber && <Fact label="Quotation">{order.quoteNumber}, valid until {order.validUntil}</Fact>}
                    {order.customerReference && <Fact label="Customer's order number">{order.customerReference}</Fact>}
                    <Fact label="Prepared by">{order.createdBy}</Fact>
                    {order.confirmedBy && <Fact label="Confirmed by">{order.confirmedBy}, {new Date(order.confirmedAt).toLocaleString()}</Fact>}
                    {order.currency !== order.baseCurrency && <Fact label="Exchange rate">1 {order.currency} = {order.exchangeRate} {order.baseCurrency}</Fact>}
                    {order.deliveryAddress && <Fact label="Deliver to"><span className="whitespace-pre-line">{order.deliveryAddress}</span></Fact>}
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
                            {columns.map((h) => <th key={h} className="px-5 py-3 text-right font-semibold">{h}</th>)}
                        </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-100">
                        {order.lines.map((l) => {
                            const cells = cell(l);
                            return (
                                <tr key={l.id}>
                                    <td className="px-5 py-3.5">
                                        <span className="font-mono text-xs font-semibold text-slate-700">{l.sku}</span> <span className="text-slate-900">{l.productName}</span>
                                        {l.description && <p className="text-xs text-slate-500">{l.description}</p>}
                                    </td>
                                    {columns.map((h) => <td key={h} className={NUMBER}>{cells[h]}</td>)}
                                </tr>
                            );
                        })}
                        </tbody>
                        <tfoot className="border-t border-slate-200 text-right">
                        {total('Net', order.netTotal, 'text-slate-500')}
                        {total('Tax', order.taxTotal, 'text-slate-500')}
                        {total(`Total ${order.currency}`, order.total, 'font-semibold')}
                        {order.currency !== order.baseCurrency && total(`In ${order.baseCurrency}`, order.baseTotal, 'text-slate-500')}
                        </tfoot>
                    </table>
                </div>
            </Card>

            <h2 className="mb-3 font-semibold text-slate-900">Shipments</h2>
            {order.shipments.length === 0 && <p className="text-sm text-slate-500">Nothing has been shipped yet.</p>}
            <div className="grid gap-3">
                {order.shipments.map((s) => (
                    <Card key={s.id} className="p-5">
                        <div className="flex flex-wrap items-baseline justify-between gap-2">
                            <p className="font-mono text-xs font-semibold text-slate-700">{s.number}</p>
                            <p className="text-xs text-slate-500">{new Date(s.shippedAt).toLocaleString()} · by {s.createdBy}</p>
                        </div>
                        <ul className="mt-2 text-sm text-slate-700">
                            {s.lines.map((l) => <li key={l.id}>{l.quantity} {l.uomCode} · {l.sku} {l.productName}<LotList lots={l.lots} /></li>)}
                        </ul>
                        {(s.carrier || s.trackingNumber || s.note) && (
                            <p className="mt-2 text-xs text-slate-500">{[s.carrier, s.trackingNumber && `Tracking ${s.trackingNumber}`, s.note].filter(Boolean).join(' · ')}</p>
                        )}
                    </Card>
                ))}
            </div>

            {dialog === 'quote' && <QuoteModal order={order} onClose={() => setDialog(null)} onDone={changed} />}
            {dialog === 'confirm' && (
                <ConfirmDialog tone="primary" title={`Confirm ${order.number}?`} confirmLabel="Confirm" loading={busy === 'confirm'}
                               message={`This promises ${groupDigits(order.total)} ${order.currency} of goods to ${order.customerName}. Free stock is reserved now and anything short is backordered. The order cannot be edited afterwards.`}
                               onConfirm={() => run('confirm', (o) => `Order confirmed. ${covered(o)}`)} onClose={() => setDialog(null)} />
            )}
            {dialog === 'ship' && (
                <ShipModal order={order} onClose={() => setDialog(null)}
                           onSaved={(message) => { setDialog(null); toast.success(message); setReloadKey((k) => k + 1); }} />
            )}
            {ENDINGS[dialog] && (
                <EndOrderModal {...ENDINGS[dialog]} onClose={() => setDialog(null)}
                               submit={async (reason) => changed(await salesOrderAction(companyId, orderId, dialog, { version: order.version, reason }), ENDINGS[dialog].done)} />
            )}
        </div>
    );
}
