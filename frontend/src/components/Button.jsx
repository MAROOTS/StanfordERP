import { Loader2 } from 'lucide-react';

const VARIANTS = {
    primary: 'bg-indigo-600 text-white shadow-sm shadow-indigo-600/25 hover:bg-indigo-500',
    secondary: 'border border-slate-200 bg-white text-slate-700 shadow-sm hover:bg-slate-50',
    danger: 'bg-rose-600 text-white shadow-sm shadow-rose-600/25 hover:bg-rose-500',
    ghost: 'text-slate-600 hover:bg-slate-100 hover:text-slate-900',
};
const SIZES = { md: 'px-3.5 py-2 text-sm', sm: 'px-2.5 py-1.5 text-xs' };

export default function Button({
                                   variant = 'primary', size = 'md', icon: Icon, loading = false, block = false,
                                   className = '', children, disabled, ...props
                               }) {
    return (
        <button
            type="button"
            disabled={disabled || loading}
            className={`inline-flex items-center justify-center gap-2 rounded-lg font-medium transition disabled:cursor-not-allowed disabled:opacity-60 ${VARIANTS[variant]} ${SIZES[size]} ${block ? 'w-full' : ''} ${className}`}
            {...props}
        >
            {loading ? <Loader2 size={16} className="animate-spin" aria-hidden="true" /> : Icon && <Icon size={16} aria-hidden="true" />}
            {children}
        </button>
    );
}