import { useState } from 'react';

const SHORT = 6;

/** The batches or serial numbers of something that moved. Long lists open on request. */
export default function LotList({ lots, className = '' }) {
    const [all, setAll] = useState(false);
    if (!lots || lots.length === 0) return null;
    const several = lots.length > 1;
    return (
        <span className={`block text-xs text-slate-500 ${className}`}>
            {(all ? lots : lots.slice(0, SHORT)).map((l, i) => (
                <span key={l.code}>{i > 0 && ', '}<span className="font-mono">{l.code}</span>{several && Number(l.quantity) !== 1 && ` × ${l.quantity}`}{l.expiresOn && ` (expires ${l.expiresOn})`}</span>
            ))}
            {!all && lots.length > SHORT && (
                <button type="button" className="ml-1 font-medium text-indigo-600 hover:text-indigo-500" onClick={() => setAll(true)}>and {lots.length - SHORT} more</button>
            )}
        </span>
    );
}
