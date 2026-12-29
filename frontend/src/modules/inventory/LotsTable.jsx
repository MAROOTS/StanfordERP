import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';

/** Every batch and serial number in stock, soonest to expire first. */
export default function LotsTable({ lots, onTrace, onChangeExpiry }) {
    return (
        <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
                <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                <tr>{['Batch or serial number', 'Product', 'Warehouse', 'Expires'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}
                    <th className="px-5 py-3 text-right font-semibold">On hand</th><th className="px-5 py-3"><span className="sr-only">Actions</span></th></tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                {lots.map((l) => (
                    <tr key={`${l.id}-${l.warehouseId}`} className="transition hover:bg-slate-50/60">
                        <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-900">{l.code}</td>
                        <td className="px-5 py-3.5"><span className="font-mono text-xs font-semibold text-slate-700">{l.sku}</span> <span className="text-slate-600">{l.productName}</span></td>
                        <td className="px-5 py-3.5 text-slate-600">{l.warehouseCode}</td>
                        <td className="whitespace-nowrap px-5 py-3.5 text-slate-600">{l.expiresOn ?? '–'} {l.expired && <Badge tone="rose">Expired</Badge>}</td>
                        <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums text-slate-900">{l.onHand} <span className="text-xs text-slate-400">{l.uomCode}</span></td>
                        <td className="whitespace-nowrap px-5 py-2.5 text-right">
                            {onChangeExpiry && l.tracking === 'BATCH' && <Button variant="ghost" size="sm" onClick={() => onChangeExpiry(l)}>Change expiry</Button>}
                            <Button variant="ghost" size="sm" onClick={() => onTrace(l)}>History</Button>
                        </td>
                    </tr>
                ))}
                </tbody>
            </table>
        </div>
    );
}
