import Badge from '@/components/Badge.jsx';
import { SALES_STATUSES } from '@/modules/sales/salesStatuses.js';

export default function SalesStatus({ status, backordered }) {
    const s = SALES_STATUSES[status];
    return (
        <span className="inline-flex flex-wrap gap-1">
            <Badge tone={s?.tone}>{s?.label ?? status}</Badge>
            {backordered && <Badge tone="amber">Backordered</Badge>}
        </span>
    );
}
