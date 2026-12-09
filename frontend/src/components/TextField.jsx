const INPUT =
    'rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-normal text-slate-900 shadow-sm outline-none transition placeholder:text-slate-400 focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10 disabled:bg-slate-50 disabled:text-slate-500';

export default function TextField({ label, hint, className = '', ...input }) {
    return (
        <label className={`grid gap-1.5 text-sm font-medium text-slate-700 ${className}`}>
            {label}
            <input className={INPUT} {...input} />
            {hint && <span className="text-xs font-normal text-slate-500">{hint}</span>}
        </label>
    );
}

export function TextAreaField({ label, hint, className = '', ...input }) {
    return (
        <label className={`grid gap-1.5 text-sm font-medium text-slate-700 ${className}`}>
            {label}
            <textarea rows={3} className={INPUT} {...input} />
            {hint && <span className="text-xs font-normal text-slate-500">{hint}</span>}
        </label>
    );
}


export function SelectField({ label, hint, className = '', children, ...select }) {
    return (
        <label className={`grid gap-1.5 text-sm font-medium text-slate-700 ${className}`}>
            {label}
            <select className={INPUT} {...select}>{children}</select>
            {hint && <span className="text-xs font-normal text-slate-500">{hint}</span>}
        </label>
    );
}