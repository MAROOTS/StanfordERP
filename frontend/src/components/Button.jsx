const VARIANTS = {
    primary: 'bg-brand text-white hover:bg-brand/90',
    secondary: 'bg-slate-100 text-brand hover:bg-slate-200',
    ghost: 'text-slate-500 hover:text-slate-800',
};

export default function Button({ variant = 'primary', block = false, className = '', ...props }) {
    return (
        <button
            type="button"
            className={`inline-flex cursor-pointer items-center justify-center gap-2 rounded-md px-3.5 py-2 text-sm font-medium transition-colors disabled:cursor-default disabled:opacity-60 ${VARIANTS[variant]} ${block ? 'w-full' : ''} ${className}`}
            {...props}
        />
    );
}