import { useEffect, useState } from 'react';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import Pager from '@/components/Pager.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { listValueEntries } from '@/modules/inventory/inventoryApi.js';
import { describeError } from '@/utils/errors.js';
import { groupDigits } from '@/utils/money.js';

const MOVEMENTS = { RECEIPT: 'Receipt', ISSUE: 'Issue', ADJUSTMENT: 'Adjustment' };
const KINDS = { OPENING: 'Opening value', REVALUATION: 'Cost changed' };
const NUMBER = 'whitespace-nowrap py-3 pl-4 text-right font-mono tabular-nums';
const signed = (text) => (text.startsWith('-') ? `−${groupDigits(text.slice(1))}` : `+${groupDigits(text)}`);
const isZero = (text) => /^0*\.?0*$/.test(text);

export default function ValueHistoryModal({ companyId, currency, item, onClose }) {
    const [page, setPage] = useState(0);
    const [data, setData] = useState(null);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        setData(null);
        setError(null);
        listValueEntries(companyId, item.productId, { page, size: 10 })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, item.productId, page]);

    return (
        <Modal size="lg" onClose={onClose} title={`${item.sku} · ${item.productName}`} description={`How its value in ${currency} came about, newest first. Transfers do not change it.`}>
            <ErrorText>{error}</ErrorText>
            {!data && !error && <Skeleton />}
            {data && (
                <div className="overflow-x-auto">
                    <table className="w-full text-left text-sm">
                        <thead className="text-xs uppercase tracking-wider text-slate-500">
                        <tr>
                            <th className="pb-2 font-semibold">What happened</th>
                            {['Quantity', 'Value', 'Worth after'].map((h) => <th key={h} className="pb-2 pl-4 text-right font-semibold">{h}</th>)}
                        </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-100">
                        {data.items.map((e) => (
                            <tr key={e.entryNo}>
                                <td className="py-3">
                                    <p className="font-medium text-slate-900">
                                        {MOVEMENTS[e.movementType] ?? KINDS[e.kind]}
                                        {e.sourceNumber && <span className="ml-2 font-mono text-xs font-semibold text-slate-600">{e.sourceNumber}</span>}
                                    </p>
                                    <p className="text-xs text-slate-500">{[new Date(e.createdAt).toLocaleString(), e.warehouseCode, e.createdBy].filter(Boolean).join(' · ')}</p>
                                    {e.note && <p className="text-xs text-slate-500">{e.note}</p>}
                                </td>
                                <td className={NUMBER}>{isZero(e.quantity) ? '–' : signed(e.quantity)}</td>
                                <td className={`${NUMBER} ${e.value.startsWith('-') ? 'text-rose-600' : 'text-emerald-600'}`}>{signed(e.value)}</td>
                                <td className={NUMBER}>{groupDigits(e.valueAfter)}</td>
                            </tr>
                        ))}
                        </tbody>
                    </table>
                </div>
            )}
            {(page > 0 || data?.hasMore) && <Pager page={page} hasMore={Boolean(data?.hasMore)} loading={!data} onChange={setPage} />}
        </Modal>
    );
}
