import { Layers, ScrollText, ShieldCheck } from 'lucide-react';
import Logo from '@/components/Logo.jsx';

const FEATURES = [
    { icon: ShieldCheck, title: 'Isolated by design', text: 'Every organization lives behind database-enforced boundaries.' },
    { icon: ScrollText, title: 'Every change on record', text: 'A tamper-resistant audit trail across finance, stock and access.' },
    { icon: Layers, title: 'Grows with you', text: 'Start with the essentials and switch on modules as you need them.' },
];

// The branded split screen shared by every signed-out page.
export default function AuthLayout({ children }) {
    return (
        <div className="grid min-h-screen lg:grid-cols-[1.1fr_1fr]">
            <section className="relative hidden overflow-hidden bg-gradient-to-br from-indigo-600 via-violet-700 to-slate-950 p-12 text-white lg:flex lg:flex-col lg:justify-between">
                <div className="pointer-events-none absolute -left-24 -top-24 size-96 rounded-full bg-indigo-400/30 blur-3xl" />
                <div className="pointer-events-none absolute -bottom-32 -right-20 size-[28rem] rounded-full bg-violet-500/30 blur-3xl" />
                <div className="relative flex items-center gap-3">
                    <Logo size={40} />
                    <span className="text-xl font-semibold tracking-tight">StanfordERP</span>
                </div>
                <div className="relative max-w-md">
                    <h2 className="text-4xl font-semibold leading-tight tracking-tight">One platform for every part of your business.</h2>
                    <ul className="mt-10 space-y-6">
                        {FEATURES.map(({ icon: Icon, title, text }) => (
                            <li key={title} className="flex gap-4">
                <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-white/10 ring-1 ring-white/20">
                  <Icon size={20} aria-hidden="true" />
                </span>
                                <div>
                                    <p className="font-medium">{title}</p>
                                    <p className="text-sm text-indigo-100/80">{text}</p>
                                </div>
                            </li>
                        ))}
                    </ul>
                </div>
                <p className="relative text-xs text-indigo-100/60">Enterprise resource planning, built for trust.</p>
            </section>

            <section className="grid place-items-center p-6">
                <div className="w-full max-w-sm">
                    <div className="mb-6 lg:hidden"><Logo size={40} /></div>
                    {children}
                </div>
            </section>
        </div>
    );
}