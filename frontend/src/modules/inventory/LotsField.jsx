import { Plus, Trash2 } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import { TextAreaField } from '@/components/TextField.jsx';
import { parseSerials, resolveLots, suggestLots } from '@/utils/lots.js';

const INPUT = 'rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';
const NEW_ROW = { code: '', expiresOn: '', quantity: '' };
const MAX_CHIPS = 60;

function Serials({ line, onChange, name }) {
    const text = line.value?.text ?? '';
    const chosen = new Set(parseSerials(text));
    const left = (line.choices ?? []).filter((c) => !chosen.has(c.code));
    return (
        <>
            <TextAreaField label={`Serial numbers of ${name}`} rows={3} spellCheck={false} value={text} placeholder="Scan or type them, one per line"
                           onChange={(e) => onChange({ text: e.target.value })} />
            {left.length > 0 && left.length <= MAX_CHIPS && (
                <div className="flex max-h-28 flex-wrap gap-1.5 overflow-y-auto" role="group" aria-label={`In stock: ${name}`}>
                    {left.map((c) => (
                        <button key={c.code} type="button" onClick={() => onChange({ text: `${text.trimEnd()}${text.trim() ? '\n' : ''}${c.code}` })}
                                className="rounded-md border border-slate-200 bg-white px-2 py-0.5 font-mono text-xs text-slate-600 hover:border-indigo-300 hover:text-indigo-700">
                            {c.code}
                        </button>
                    ))}
                </div>
            )}
        </>
    );
}

function BatchesIn({ line, onChange, name }) {
    const rows = line.value?.rows ?? [NEW_ROW];
    const set = (index, field) => (e) => onChange({ rows: rows.map((r, i) => (i === index ? { ...r, [field]: e.target.value } : r)) });
    // While there was one batch its quantity was understood; now it has to be said.
    const add = () => onChange({ rows: [...rows.map((r) => (rows.length === 1 ? { ...r, quantity: line.quantity } : r)), NEW_ROW] });
    return (
        <>
            {rows.map((r, i) => (
                <div key={i} className="flex flex-wrap items-end gap-2 text-xs text-slate-500">
                    <label className="grid min-w-32 flex-1 gap-1">Batch number
                        <input aria-label={`Batch ${i + 1} of ${name}`} className={`${INPUT} w-full min-w-0`} maxLength={60} autoComplete="off" value={r.code} onChange={set(i, 'code')} />
                    </label>
                    <label className="grid gap-1">Expires (optional)
                        <input type="date" aria-label={`Expiry of batch ${i + 1} of ${name}`} className={INPUT} value={r.expiresOn} onChange={set(i, 'expiresOn')} />
                    </label>
                    {rows.length > 1 && (
                        <>
                            <label className="grid gap-1">Quantity
                                <input aria-label={`Quantity of batch ${i + 1} of ${name}`} inputMode="decimal" autoComplete="off" className={`${INPUT} w-24 text-right font-mono`}
                                       value={r.quantity} onChange={set(i, 'quantity')} />
                            </label>
                            <button type="button" aria-label={`Remove batch ${i + 1} of ${name}`} onClick={() => onChange({ rows: rows.filter((_, x) => x !== i) })}
                                    className="rounded p-2 text-slate-400 hover:bg-slate-200 hover:text-slate-700"><Trash2 size={14} /></button>
                        </>
                    )}
                </div>
            ))}
            <div><Button variant="ghost" size="sm" icon={Plus} onClick={add}>Another batch</Button></div>
        </>
    );
}

function BatchesOut({ line, onChange, name }) {
    if (line.choices.length === 0) return <p className="text-xs text-slate-500">No batch of this can be taken from here.</p>;
    const amounts = line.value?.amounts ?? (line.suggest || line.choices.length === 1 ? suggestLots(line.choices, line.quantity) : {});
    return (
        <>
            <ul className="grid max-h-52 gap-1.5 overflow-y-auto text-sm">
                {line.choices.map((c) => (
                    <li key={c.code} className="flex items-center gap-3">
                        <span className="min-w-0 flex-1 truncate font-mono text-xs font-semibold text-slate-700">{c.code}</span>
                        <span className="text-xs text-slate-500">{c.expired ? <Badge tone="rose">Expired {c.expiresOn}</Badge> : c.expiresOn && `Expires ${c.expiresOn}`}</span>
                        <input aria-label={`From batch ${c.code} of ${name}`} inputMode="decimal" autoComplete="off" className={`${INPUT} w-24 text-right font-mono`}
                               value={amounts[c.code] ?? ''} onChange={(e) => onChange({ amounts: { ...amounts, [c.code]: e.target.value } })} />
                        <span className="w-20 text-xs text-slate-400">of {c.onHand}</span>
                    </li>
                ))}
            </ul>
            {line.suggest && line.value?.amounts && <div><Button variant="ghost" size="sm" onClick={() => onChange(undefined)}>Soonest to expire first</Button></div>}
        </>
    );
}

/** Asks which batches or serial numbers move. line is what resolveLots takes. Shows nothing for an untracked product. */
export default function LotsField({ line, name, onChange }) {
    if (!line.tracking || line.tracking === 'NONE') return null;
    const { problem } = resolveLots(line);
    let field = null;
    if (line.choices !== null) {
        if (line.tracking === 'SERIAL') field = <Serials line={line} name={name} onChange={onChange} />;
        else field = line.choices ? <BatchesOut line={line} name={name} onChange={onChange} /> : <BatchesIn line={line} name={name} onChange={onChange} />;
    }
    return (
        <div className="grid gap-2.5 rounded-lg border border-slate-200 bg-slate-50 p-3">
            {field}
            {problem && <p className="text-xs text-amber-700" aria-live="polite">{problem}</p>}
        </div>
    );
}
