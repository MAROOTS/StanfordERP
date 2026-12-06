export default function TextField({ label, className = '', ...input }) {
    return (
        <label className={`grid gap-1 text-sm text-slate-500 ${className}`}>
            {label}
            <input
                className="rounded-md border border-slate-300 bg-white px-2.5 py-2 text-slate-900 outline-none focus:border-brand focus:ring-2 focus:ring-brand/20"
                {...input}
            />
        </label>
    );
}