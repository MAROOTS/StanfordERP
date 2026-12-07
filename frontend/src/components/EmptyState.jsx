export default function EmptyState({ icon: Icon, title, description, action }) {
    return (
        <div className="flex flex-col items-center px-6 py-14 text-center">
            {Icon && (
                <span className="mb-4 grid size-12 place-items-center rounded-full bg-indigo-50 text-indigo-600">
          <Icon size={22} aria-hidden="true" />
        </span>
            )}
            <h3 className="font-semibold text-slate-900">{title}</h3>
            {description && <p className="mt-1 max-w-sm text-sm text-slate-500">{description}</p>}
            {action && <div className="mt-5">{action}</div>}
        </div>
    );
}