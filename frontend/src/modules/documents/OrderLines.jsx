import { Plus, Trash2 } from 'lucide-react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import TextField from '@/components/TextField.jsx';
import { blankLine, lineProblems } from '@/modules/documents/orderLines.js';
import ProductPicker from '@/modules/inventory/ProductPicker.jsx';
import { currencyDecimals, groupDigits, orderTotals } from '@/utils/money.js';

/** Edits the lines of an order. With a `priceList` name, a price may be left empty to use that list. */
export default function OrderLines({ companyId, units, currency, lines, setLines, priceList }) {
    const setLine = (key, patch) => setLines((rows) => rows.map((l) => (l.key === key ? { ...l, ...patch } : l)));
    const totals = orderTotals(lines, currencyDecimals(currency));
    const unpriced = lines.some((l) => l.product && l.unitPrice === '');

    return (
        <Card className="p-5">
            <h2 className="mb-4 font-semibold text-slate-900">Lines</h2>
            <ol className="grid gap-4">
                {lines.map((l, i) => {
                    const problem = lineProblems(l, units);
                    return (
                        <li key={l.key} className="grid items-start gap-3 rounded-xl border border-slate-200 p-4 sm:grid-cols-[minmax(0,2fr)_minmax(0,1fr)_minmax(0,1fr)_6rem_auto] [&_input]:w-full">
                            <ProductPicker companyId={companyId} label={`Product ${i + 1}`} value={l.product} onChange={(product) => setLine(l.key, { product })} />
                            <TextField label={`Quantity${l.product ? ` (${l.product.uomCode})` : ''}`} required inputMode="decimal" autoComplete="off" value={l.quantity}
                                       onChange={(e) => setLine(l.key, { quantity: e.target.value })} hint={problem.quantity} />
                            <TextField label="Unit price" required={!priceList} inputMode="decimal" autoComplete="off" value={l.unitPrice}
                                       onChange={(e) => setLine(l.key, { unitPrice: e.target.value })}
                                       hint={problem.unitPrice ?? (priceList ? `Before tax. Empty uses ${priceList}.` : 'Before tax')} />
                            <TextField label="Tax %" required inputMode="decimal" autoComplete="off" value={l.taxPercent}
                                       onChange={(e) => setLine(l.key, { taxPercent: e.target.value })} hint={problem.taxPercent} />
                            <Button variant="ghost" icon={Trash2} className="sm:mt-6" aria-label={`Remove line ${i + 1}`} disabled={lines.length === 1}
                                    onClick={() => setLines((rows) => rows.filter((x) => x.key !== l.key))} />
                        </li>
                    );
                })}
            </ol>
            <div className="mt-4 flex flex-wrap items-start justify-between gap-4">
                <Button variant="secondary" icon={Plus} disabled={lines.length >= 200} onClick={() => setLines((rows) => [...rows, blankLine()])}>Add line</Button>
                <div>
                    <dl className="grid grid-cols-[auto_auto] justify-end gap-x-6 gap-y-1 text-right text-sm tabular-nums">
                        <dt className="text-slate-500">Net</dt><dd className="font-mono">{groupDigits(totals.net)}</dd>
                        <dt className="text-slate-500">Tax</dt><dd className="font-mono">{groupDigits(totals.tax)}</dd>
                        <dt className="font-semibold">Total {currency}</dt><dd className="font-mono font-semibold">{groupDigits(totals.total)}</dd>
                    </dl>
                    {priceList && unpriced && <p className="mt-1 text-right text-xs text-slate-500">Lines priced from the list are added when you save.</p>}
                </div>
            </div>
        </Card>
    );
}
