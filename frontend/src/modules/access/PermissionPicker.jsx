import { useMemo } from 'react';
import { Lock } from 'lucide-react';

const MODULE_LABELS = { identity: 'Identity & access', organization: 'Organization', inventory: 'Inventory', procurement: 'Purchasing', platform: 'Platform' };

// Permissions you do not hold yourself are shown but locked: you can only grant what you have.
export default function PermissionPicker({ catalogue, selected, onChange, held, disabled }) {
    const groups = useMemo(() => {
        const byModule = new Map();
        catalogue.forEach((p) => {
            if (!byModule.has(p.module)) byModule.set(p.module, []);
            byModule.get(p.module).push(p);
        });
        return [...byModule.entries()];
    }, [catalogue]);

    const grantable = (code) => !disabled && held.includes(code);

    function toggle(code) {
        const next = new Set(selected);
        if (next.has(code)) next.delete(code);
        else next.add(code);
        onChange(next);
    }

    function toggleGroup(items) {
        const usable = items.filter((p) => grantable(p.code));
        const allOn = usable.every((p) => selected.has(p.code));
        const next = new Set(selected);
        usable.forEach((p) => (allOn ? next.delete(p.code) : next.add(p.code)));
        onChange(next);
    }

    return (
        <div className="grid gap-3">
            {groups.map(([module, items]) => {
                const usable = items.filter((p) => grantable(p.code));
                const allOn = usable.length > 0 && usable.every((p) => selected.has(p.code));
                return (
                    <fieldset key={module} className="rounded-xl border border-slate-200">
                        <legend className="sr-only">{MODULE_LABELS[module] ?? module}</legend>
                        <div className="flex items-center justify-between border-b border-slate-100 bg-slate-50/70 px-4 py-2 text-sm">
                            <span className="font-semibold text-slate-700">{MODULE_LABELS[module] ?? module}</span>
                            {usable.length > 0 && (
                                <button type="button" onClick={() => toggleGroup(items)} className="text-xs font-medium text-indigo-600 hover:text-indigo-500">
                                    {allOn ? 'Clear all' : 'Select all'}
                                </button>
                            )}
                        </div>
                        <ul className="divide-y divide-slate-100">
                            {items.map((p) => {
                                const locked = !grantable(p.code);
                                return (
                                    <li key={p.code}>
                                        <label className={`flex items-start gap-3 px-4 py-2.5 ${locked ? 'opacity-60' : 'cursor-pointer hover:bg-slate-50'}`}
                                               title={locked && !disabled ? 'You do not hold this permission, so you cannot grant it' : undefined}>
                                            <input type="checkbox" className="mt-1 size-4 rounded border-slate-300 accent-indigo-600"
                                                   checked={selected.has(p.code)} disabled={locked} onChange={() => toggle(p.code)} />
                                            <span className="flex-1">
                        <span className="block text-sm font-medium text-slate-800">{p.description}</span>
                        <span className="block font-mono text-xs text-slate-400">{p.code}</span>
                      </span>
                                            {locked && !disabled && <Lock size={14} className="mt-1 text-slate-400" aria-hidden="true" />}
                                        </label>
                                    </li>
                                );
                            })}
                        </ul>
                    </fieldset>
                );
            })}
        </div>
    );
}
