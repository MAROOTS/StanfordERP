export default function Skeleton({ rows = 4 }) {
    return (
        <div className="animate-pulse divide-y divide-slate-100" aria-busy="true" aria-label="Loading">
            {Array.from({ length: rows }, (_, i) => (
                <div key={i} className="flex items-center gap-4 px-5 py-4">
                    <div className="size-9 rounded-full bg-slate-100" />
                    <div className="grid flex-1 gap-2">
                        <div className="h-3 w-1/3 rounded bg-slate-100" />
                        <div className="h-3 w-1/2 rounded bg-slate-100" />
                    </div>
                </div>
            ))}
        </div>
    );
}