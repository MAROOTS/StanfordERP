import Badge from '@/components/Badge.jsx';
import { COUNT_STATUSES } from '@/modules/inventory/countStatuses.js';

export default function CountStatus({ status }) {
    const s = COUNT_STATUSES[status];
    return <Badge tone={s?.tone}>{s?.label ?? status}</Badge>;
}
