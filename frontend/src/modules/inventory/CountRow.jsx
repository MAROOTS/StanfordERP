import { useRef, useState } from 'react';
import Badge from '@/components/Badge.jsx';
import { COUNT_PROBLEMS } from '@/modules/inventory/countStatuses.js';
import { recordCountLine } from '@/modules/inventory/stockCountApi.js';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';
import { checkQuantity, showDifference } from '@/utils/quantity.js';

const INPUT = 'rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';
const TONES = { '-': 'text-rose-600', '+': 'text-emerald-600' };

// Enter goes down the sheet, like a paper list.
function toNextInput(event) {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    const all = [...event.target.closest('table').querySelectorAll('input[data-counted]')];
    const next = all[all.indexOf(event.target) + 1];
    if (next) next.focus();
    else event.target.blur();
}

/** One product on the sheet, or one batch or serial number of it. It saves itself when you leave the field. */
export default function CountRow({ companyId, countId, initial, editable, showValue, onSaved }) {
    const [line, setLine] = useState(initial);
    const [counted, setCounted] = useState(initial.counted ?? '');
    const [note, setNote] = useState(initial.note ?? '');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState(null);
    const saved = useRef(initial);                  // what the server has, for the save that comes after this one
    const queue = useRef(Promise.resolve());        // one at a time, so quick edits do not trip over each other's version

    function save(next) {
        queue.current = queue.current.then(async () => {
            setBusy(true);
            setError(null);
            try {
                const result = await recordCountLine(companyId, countId, saved.current.id, {
                    counted: saved.current.counted, note: saved.current.note, version: saved.current.version, ...next,
                });
                saved.current = result;
                setLine(result);
                onSaved();
            } catch (err) {
                setError(err.code === 'stale_version' ? 'Someone else has counted this. Reload the page to see their entry.' : describeError(err));
            } finally {
                setBusy(false);
            }
        });
    }

    function leaveCounted() {
        const text = counted.trim();
        if (text === (saved.current.counted ?? '')) {
            setError(null);
            return;
        }
        const problem = text === '' ? null : checkQuantity(text, line.decimalPlaces, { zero: true });
        if (problem) setError(problem);
        else save({ counted: text === '' ? null : text });
    }

    function leaveNote() {
        const text = note.trim() || null;
        if (text !== (saved.current.note ?? null)) save({ note: text });
    }

    const name = line.lotCode ? `${line.sku} ${line.lotCode}` : line.sku;
    const problem = COUNT_PROBLEMS[line.problem];
    const difference = line.difference === null ? null : showDifference(line.difference);
    const movedSince = line.problem !== 'RECOUNT' && line.onHand !== null && line.onHand !== line.expected;

    return (
        <tr className="align-top">
            <td className="px-5 py-3.5">
                <p className="font-medium text-slate-900">{line.productName}</p>
                <p className="font-mono text-xs text-slate-500">{line.sku}</p>
                {line.lotCode && (
                    <p className="mt-0.5 text-xs text-slate-600">
                        {line.tracking === 'SERIAL' ? 'Serial number' : 'Batch'} <span className="font-mono font-semibold text-slate-800">{line.lotCode}</span>
                        {line.expiresOn && ` · expires ${line.expiresOn}`}
                        {line.tracking === 'SERIAL' && editable && <span className="text-slate-400"> · 1 if it is there, 0 if not</span>}
                    </p>
                )}
                {problem && (
                    <p className="mt-1.5 max-w-sm text-xs text-amber-700">
                        <Badge tone="amber">{problem.label}</Badge> {problem.help}
                        {editable && line.problem !== 'COST' && (
                            <button type="button" className="ml-1 font-medium text-indigo-600 hover:text-indigo-500" onClick={() => save({})}>Still {line.counted}</button>
                        )}
                    </p>
                )}
                {error && <p role="alert" className="mt-1.5 max-w-sm text-xs text-rose-600">{error}</p>}
            </td>
            <td className="whitespace-nowrap px-5 py-3 text-right" aria-busy={busy}>
                {editable ? (
                    <input data-counted aria-label={`Counted ${name}`} inputMode="decimal" autoComplete="off" value={counted}
                           className={`${INPUT} w-28 text-right font-mono tabular-nums ${busy ? 'opacity-60' : ''}`}
                           onChange={(e) => setCounted(e.target.value)} onBlur={leaveCounted} onKeyDown={toNextInput} />
                ) : (
                    <span className="font-mono tabular-nums text-slate-900">{line.counted === null ? <span className="font-sans text-slate-400">Not counted</span> : groupDigits(line.counted)}</span>
                )}
                <span className="ml-1.5 inline-block w-9 text-left text-xs text-slate-400">{line.uomCode}</span>
            </td>
            <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums text-slate-600">
                {line.expected === null ? '–' : groupDigits(line.expected)}
                {movedSince && <span className="block font-sans text-xs text-slate-400">now {groupDigits(line.onHand)}</span>}
            </td>
            <td className={`whitespace-nowrap px-5 py-3.5 text-right font-mono font-semibold tabular-nums ${difference === null ? 'text-slate-400' : TONES[line.difference.startsWith('-') ? '-' : difference[0]] ?? 'text-slate-400'}`}>
                {difference ?? '–'}
            </td>
            {showValue && <td className="whitespace-nowrap px-5 py-3.5 text-right font-mono tabular-nums text-slate-600">{line.value === null ? '–' : groupDigits(line.value)}</td>}
            <td className="px-5 py-3">
                {editable ? (
                    <input aria-label={`Note for ${name}`} placeholder="Note" maxLength={300} value={note} className={`${INPUT} w-full min-w-36`}
                           onChange={(e) => setNote(e.target.value)} onBlur={leaveNote} />
                ) : <span className="text-slate-600">{line.note ?? ''}</span>}
                {line.countedBy && <p className="mt-1 text-xs text-slate-400">{line.countedBy}, {new Date(line.countedAt).toLocaleString()}</p>}
            </td>
        </tr>
    );
}
