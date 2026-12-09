import { Lock } from 'lucide-react';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import { useAuth } from '@/hooks/useAuth.js';

export default function OperatorOnly({ children }) {
    const { user } = useAuth();
    if (!user.platformOperator) {
        return (
            <Card>
                <EmptyState icon={Lock} title="Platform operators only" description="This area is for the people who run the platform." />
            </Card>
        );
    }
    return children;
}