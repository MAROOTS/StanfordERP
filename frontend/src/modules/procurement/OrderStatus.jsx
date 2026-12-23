import Badge from '@/components/Badge.jsx';
import { ORDER_STATUSES } from '@/modules/procurement/orderStatuses.js';

export default function OrderStatus({ status }) {
    const s = ORDER_STATUSES[status];
    return <Badge tone={s?.tone}>{s?.label ?? status}</Badge>;
}
