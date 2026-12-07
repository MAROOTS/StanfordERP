export default function Logo({ size = 36 }) {
    return (
        <span
            aria-hidden="true"
            style={{ width: size, height: size, fontSize: size * 0.45 }}
            className="grid shrink-0 place-items-center rounded-xl bg-gradient-to-br from-indigo-400 to-violet-500 font-bold text-white shadow-lg shadow-indigo-500/30"
        >
      S
    </span>
    );
}