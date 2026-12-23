import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useToast } from '@/hooks/useToast.js';
import { getCompany } from '@/modules/organization/organizationApi.js';
import SalesOrderForm from '@/modules/sales/SalesOrderForm.jsx';
import { describeError } from '@/utils/errors.js';

export default function NewSalesOrderPage() {
    const { companyId } = useParams();
    const navigate = useNavigate();
    const toast = useToast();
    const [company, setCompany] = useState(null);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        getCompany(companyId)
            .then((c) => !cancelled && setCompany(c))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId]);

    function saved(order) {
        toast.success(`${order.number} was created as a draft`);
        navigate(`/sales/orders/${companyId}/${order.id}`, { replace: true });
    }

    return (
        <div>
            <PageHeader title="New sales order" description={company ? `For ${company.name}. It starts as a draft: nothing is reserved until you confirm it.` : undefined} />
            <ErrorText>{error}</ErrorText>
            {!company && !error && <Skeleton />}
            {company && <SalesOrderForm company={company} onCancel={() => navigate('/sales/orders')} onSaved={saved} />}
        </div>
    );
}
