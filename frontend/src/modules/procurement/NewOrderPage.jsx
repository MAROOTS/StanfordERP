import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useToast } from '@/hooks/useToast.js';
import { getCompany } from '@/modules/organization/organizationApi.js';
import OrderForm from '@/modules/procurement/OrderForm.jsx';
import { describeError } from '@/utils/errors.js';

export default function NewOrderPage() {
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
        navigate(`/purchasing/orders/${companyId}/${order.id}`, { replace: true });
    }

    return (
        <div>
            <PageHeader title="New purchase order" description={company ? `For ${company.name}. It starts as a draft and needs approval before goods can be received.` : undefined} />
            <ErrorText>{error}</ErrorText>
            {!company && !error && <Skeleton />}
            {company && <OrderForm company={company} onCancel={() => navigate('/purchasing/orders')} onSaved={saved} />}
        </div>
    );
}
