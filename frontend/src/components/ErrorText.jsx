import { AlertCircle } from 'lucide-react';

export default function ErrorText({ children, className = '' }) {
    if (!children) return null;
    return (
        <p role="alert" className={`flex items-start gap-2 rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700 ${className}`}>
            <AlertCircle size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
            <span>{children}</span>
        </p>
    );
}