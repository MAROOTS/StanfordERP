import { ChevronLeft, ChevronRight } from 'lucide-react';
import Button from '@/components/Button.jsx';

export default function Pager({ page, hasMore, loading, onChange }) {
    return (
        <div className="mt-4 flex items-center justify-end gap-2">
            <span className="mr-2 text-sm text-slate-500">Page {page + 1}</span>
            <Button variant="secondary" size="sm" icon={ChevronLeft} disabled={page === 0 || loading} onClick={() => onChange(page - 1)}>Previous</Button>
            <Button variant="secondary" size="sm" disabled={!hasMore || loading} onClick={() => onChange(page + 1)}>
                Next <ChevronRight size={14} aria-hidden="true" />
            </Button>
        </div>
    );
}
