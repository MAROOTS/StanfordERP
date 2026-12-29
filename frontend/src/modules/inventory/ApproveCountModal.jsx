import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField from '@/components/TextField.jsx';
import { COUNT_PROBLEMS } from '@/modules/inventory/countStatuses.js';
import { listCountLines } from '@/modules/inventory/stockCountApi.js';
import { describeError } from '@/utils/errors.js';
import { checkAmount, groupDigits } from '@/utils/money.js';

async function allProblems(companyId, countId) {
    const found = [];
    for (let page = 0; ; page += 1) {
        const result = await listCountLines(companyId, countId, { show: 'PROBLEM', page, size: 100 });
        found.push(...result.items);
        if (!result.hasMore) return found;
    }
}

/** The last look before the stock changes. Found goods with no known cost get one here. */
export default function ApproveCountModal({ count, submit, onClose }) {
    const [problems, setProblems] = useState(null);
    const [costs, setCosts] = useState({});
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        allProblems(count.companyId, count.id)
            .then((lines) => !cancelled && setProblems(lines))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [count.companyId, count.id]);

    const needCost = (problems ?? []).filter((l) => l.problem === 'COST');
    const blocking = (problems ?? []).filter((l) => l.problem !== 'COST');
    const costProblem = (l) => (costs[l.id] ? checkAmount(costs[l.id], { max: 999999999999, decimals: 6 }) : null);
    const ready = problems !== null && blocking.length === 0 && needCost.every((l) => costs[l.id]?.trim() && !costProblem(l));

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await submit({ costs: needCost.map((l) => ({ lineId: l.id, unitCost: costs[l.id].trim() })) });
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={`Approve ${count.number}?`} description={`${count.warehouseCode} · ${count.warehouseName}. This cannot be undone.`}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="approve-count" loading={saving} disabled={!ready}>Approve and correct stock</Button>
                   </>
               )}>
            <form id="approve-count" onSubmit={onSubmit} className="grid gap-4 text-sm text-slate-700">
                <p>
                    {count.different === 0 ? 'Everything counted matches the system. No stock will change.' : `${count.different} line${count.different === 1 ? '' : 's'} of the sheet differ${count.different === 1 ? 's' : ''}. The stock will be corrected.`}
                    {count.different > 0 && count.valueDifference !== null && ` Estimated effect on its value: ${groupDigits(count.valueDifference)} ${count.currency}${needCost.length > 0 ? ', plus the goods below' : ''}.`}
                </p>
                {!problems && !error && <Skeleton rows={1} />}
                {blocking.length > 0 && (
                    <div className="rounded-lg bg-amber-50 p-3">
                        <p className="font-medium">Send the count back first. These cannot be posted:</p>
                        <ul className="mt-2 grid gap-1.5">
                            {blocking.map((l) => <li key={l.id}><span className="font-medium">{l.sku} {l.lotCode}</span> {COUNT_PROBLEMS[l.problem]?.help}</li>)}
                        </ul>
                    </div>
                )}
                {needCost.map((l) => (
                    <TextField key={l.id} label={`Cost of ${l.sku} · ${l.productName}${l.lotCode ? ` (${l.lotCode})` : ''}, in ${count.currency} per ${l.uomCode}`} required inputMode="decimal" autoComplete="off"
                               value={costs[l.id] ?? ''} onChange={(e) => setCosts((c) => ({ ...c, [l.id]: e.target.value }))}
                               hint={costProblem(l) ?? `${l.counted} found, and no cost is known yet. Before tax.`} />
                ))}
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
