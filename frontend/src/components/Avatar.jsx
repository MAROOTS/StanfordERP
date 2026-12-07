const COLORS = ['bg-indigo-500', 'bg-violet-500', 'bg-sky-500', 'bg-emerald-500', 'bg-amber-500', 'bg-rose-500', 'bg-teal-500'];

function initials(name) {
    const parts = (name || '?').trim().split(/\s+/);
    const first = parts[0]?.[0] ?? '?';
    const last = parts.length > 1 ? parts[parts.length - 1][0] : '';
    return (first + last).toUpperCase();
}

export default function Avatar({ name, size = 36 }) {
    let hash = 0;
    for (const ch of name || '') hash = (hash * 31 + ch.charCodeAt(0)) >>> 0;
    return (
        <span
            aria-hidden="true"
            style={{ width: size, height: size, fontSize: size * 0.38 }}
            className={`inline-flex shrink-0 items-center justify-center rounded-full font-semibold text-white ${COLORS[hash % COLORS.length]}`}
        >
      {initials(name)}
    </span>
    );
}