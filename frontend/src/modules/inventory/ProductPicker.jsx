import { useEffect, useState } from 'react';
import { Package, Search, X } from 'lucide-react';
import { useDebounced } from '@/hooks/useDebounced.js';
import { listProducts } from '@/modules/inventory/inventoryApi.js';

// Only stockable products are offered: goods that are not tracked by batch or serial number.
const stockable = (p) => p.kind === 'GOODS' && p.tracking === 'NONE';

export default function ProductPicker({ companyId, value, onChange, label = 'Product' }) {
    const [text, setText] = useState('');
    const q = useDebounced(text.trim());
    const [results, setResults] = useState([]);
    const [loading, setLoading] = useState(false);

    useEffect(() => {
        if (value) return undefined;
        let cancelled = false;
        setLoading(true);
        listProducts(companyId, { q, status: 'ACTIVE', size: 8 })
            .then((page) => !cancelled && setResults(page.items.filter(stockable)))
            .catch(() => !cancelled && setResults([]))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, value]);

    if (value) {
        return (
            <div className="grid gap-1.5 text-sm font-medium text-slate-700">
                {label}
                <div className="flex items-center gap-3 rounded-lg border border-slate-300 bg-slate-50 px-3 py-2">
                    <Package size={16} className="text-indigo-600" aria-hidden="true" />
                    <span className="flex-1">
            <span className="font-mono text-xs font-semibold">{value.sku}</span>
            <span className="ml-2 font-normal text-slate-700">{value.name}</span>
            <span className="ml-2 text-xs font-normal text-slate-400">{value.uomCode}</span>
          </span>
                    <button type="button" onClick={() => onChange(null)} aria-label="Choose a different product"
                            className="rounded p-1 text-slate-400 hover:bg-slate-200 hover:text-slate-700">
                        <X size={14} />
                    </button>
                </div>
            </div>
        );
    }

    return (
        <div className="grid gap-1.5 text-sm font-medium text-slate-700">
            <label className="grid gap-1.5">
                {label}
                <span className="relative">
          <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" aria-hidden="true" />
          <input type="search" value={text} onChange={(e) => setText(e.target.value)} placeholder="Search by SKU or name"
                 className="w-full rounded-lg border border-slate-300 bg-white py-2 pl-9 pr-3 text-sm font-normal shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10" />
        </span>
            </label>
            <ul className="max-h-44 overflow-y-auto rounded-lg border border-slate-200" aria-busy={loading}>
                {results.length === 0 && <li className="px-3 py-2 text-xs font-normal text-slate-400">{loading ? 'Searching…' : 'No stockable products found.'}</li>}
                {results.map((p) => (
                    <li key={p.id}>
                        <button type="button" onClick={() => onChange(p)}
                                className="flex w-full items-center gap-3 px-3 py-2 text-left font-normal hover:bg-indigo-50">
                            <span className="font-mono text-xs font-semibold text-slate-700">{p.sku}</span>
                            <span className="flex-1 truncate text-slate-700">{p.name}</span>
                            <span className="text-xs text-slate-400">{p.uomCode}</span>
                        </button>
                    </li>
                ))}
            </ul>
        </div>
    );
}