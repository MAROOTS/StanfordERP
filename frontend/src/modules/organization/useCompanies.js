import { useEffect, useState } from 'react';
import { useAuth } from '@/hooks/useAuth.js';
import { listCompanies } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

/** The companies of the current organization, and the one being looked at (the first to begin with). */
export function useCompanies() {
    const { tenantId } = useAuth();
    const [companies, setCompanies] = useState([]);
    const [companyId, setCompanyId] = useState('');
    const [ready, setReady] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        setReady(false);
        setError(null);
        listCompanies()
            .then((rows) => {
                if (cancelled) return;
                setCompanies(rows);
                setCompanyId(rows[0]?.id ?? '');
            })
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setReady(true));
        return () => {
            cancelled = true;
        };
    }, [tenantId]);

    return { companies, companyId, setCompanyId, company: companies.find((c) => c.id === companyId), none: ready && !error && companies.length === 0, error };
}
