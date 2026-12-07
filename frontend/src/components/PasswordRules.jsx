import { Check, Circle } from 'lucide-react';
import { passwordRules } from '@/utils/password.js';

export default function PasswordRules({ password, email }) {
    if (!password) return null;
    return (
        <ul className="grid gap-1 text-xs" aria-label="Password requirements">
            {passwordRules(password, email).map((rule) => (
                <li key={rule.id} className={`flex items-center gap-1.5 ${rule.ok ? 'text-emerald-600' : 'text-slate-400'}`}>
                    {rule.ok ? <Check size={14} aria-hidden="true" /> : <Circle size={14} aria-hidden="true" />}
                    {rule.label}
                </li>
            ))}
        </ul>
    );
}