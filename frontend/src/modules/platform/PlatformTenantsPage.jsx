import { useEffect, useState } from 'react';
import { Globe, PauseCircle, PlayCircle, Plus } from 'lucide-react';
import Avatar from '@/components/Avatar.jsx';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ConfirmDialog from '@/components/ConfirmDialog.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField from '@/components/TextField.jsx';
import { useToast } from '@/hooks/useToast.js';
import { listTenants, provisionTenant, setTenantStatus } from '@/modules/platform/platformApi.js';
import { describeError } from '@/utils/errors.js';
import { slugify } from '@/utils/slug.js';

const TONES = { ACTIVE: 'emerald', TRIAL: 'slate', SUSPENDED: 'amber', CLOSED: 'rose' };
const EMPTY_FORM = { name: '', slug: '', adminEmail: '' };

export default function PlatformTenantsPage() {
    const toast = useToast();
    const [tenants, setTenants] = useState([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState(null);
    const [adding, setAdding] = useState(false);
    const [form, setForm] = useState(EMPTY_FORM);
    const [slugEdited, setSlugEdited] = useState(false);
    const [formError, setFormError] = useState(null);
    const [saving, setSaving] = useState(false);
    const [suspending, setSuspending] = useState(null);
    const [busy, setBusy] = useState(false);

    useEffect(() => {
        let cancelled = false;
        listTenants()
            .then((rows) => !cancelled && setTenants(rows))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, []);

    function openForm() {
        setForm(EMPTY_FORM);
        setSlugEdited(false);
        setFormError(null);
        setAdding(true);
    }

    function changeName(name) {
        setForm((f) => ({ ...f, name, slug: slugEdited ? f.slug : slugify(name) }));
    }

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setFormError(null);
        try {
            const result = await provisionTenant({ name: form.name.trim(), slug: form.slug, adminEmail: form.adminEmail.trim() });
            setTenants(await listTenants());
            setAdding(false);
            toast.success(result.adminStatus === 'INVITED'
                ? `${result.name} created. An invitation was sent to ${result.adminEmail}.`
                : `${result.name} created. ${result.adminEmail} was added as its administrator.`);
        } catch (err) {
            setFormError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    async function changeStatus(tenant, status) {
        setBusy(true);
        try {
            await setTenantStatus(tenant.id, status);
            setTenants(await listTenants());
            toast.success(status === 'ACTIVE' ? `${tenant.name} was reactivated` : `${tenant.name} was suspended`);
        } catch (err) {
            toast.error(describeError(err));
        } finally {
            setBusy(false);
            setSuspending(null);
        }
    }

    const newButton = <Button icon={Plus} onClick={openForm}>New organization</Button>;

    return (
        <div>
            <PageHeader title="Organizations" description="Customer organizations on this platform. Operators provision and suspend them but cannot see their data."
                        actions={newButton} />

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && tenants.length === 0 && (
                    <EmptyState icon={Globe} title="No organizations yet" description="Provision the first customer organization." action={newButton} />
                )}
                {tenants.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>{['Organization', 'Status', 'Created', ''].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}</tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {tenants.map((t) => (
                                <tr key={t.id} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5">
                                        <div className="flex items-center gap-3">
                                            <Avatar name={t.name} />
                                            <div>
                                                <p className="font-medium text-slate-900">{t.name}</p>
                                                <p className="font-mono text-xs text-slate-500">{t.slug}</p>
                                            </div>
                                        </div>
                                    </td>
                                    <td className="px-5 py-3.5"><Badge tone={TONES[t.status] ?? 'slate'}>{t.status.charAt(0) + t.status.slice(1).toLowerCase()}</Badge></td>
                                    <td className="px-5 py-3.5 text-slate-600">{new Date(t.createdAt).toLocaleDateString()}</td>
                                    <td className="px-5 py-3.5 text-right">
                                        {t.status === 'SUSPENDED' ? (
                                            <Button variant="ghost" size="sm" icon={PlayCircle} loading={busy} onClick={() => changeStatus(t, 'ACTIVE')}>Reactivate</Button>
                                        ) : (
                                            <Button variant="ghost" size="sm" icon={PauseCircle} onClick={() => setSuspending(t)}>Suspend</Button>
                                        )}
                                    </td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>

            {adding && (
                <Modal
                    onClose={() => setAdding(false)}
                    title="New organization"
                    description="Creates the organization and gives its first administrator full access."
                    footer={(
                        <>
                            <Button variant="secondary" onClick={() => setAdding(false)}>Cancel</Button>
                            <Button type="submit" form="tenant-form" loading={saving}>Create organization</Button>
                        </>
                    )}
                >
                    <form id="tenant-form" onSubmit={onSubmit} className="grid gap-4">
                        <TextField label="Name" required maxLength={200} value={form.name} onChange={(e) => changeName(e.target.value)} />
                        <TextField label="Short name" required pattern="[a-z0-9][a-z0-9\-]{1,62}" maxLength={63} value={form.slug}
                                   hint="Lowercase letters, numbers and dashes. Used in internal references."
                                   onChange={(e) => { setSlugEdited(true); setForm((f) => ({ ...f, slug: e.target.value.toLowerCase() })); }} />
                        <TextField label="Administrator email" type="email" required value={form.adminEmail}
                                   hint="They get an invitation, or are added directly if they already have an account."
                                   onChange={(e) => setForm((f) => ({ ...f, adminEmail: e.target.value }))} />
                        <ErrorText>{formError}</ErrorText>
                    </form>
                </Modal>
            )}
            {suspending && (
                <ConfirmDialog title={`Suspend ${suspending.name}?`} confirmLabel="Suspend" loading={busy}
                               message="Every member loses access immediately. Nothing is deleted, and you can reactivate it at any time."
                               onConfirm={() => changeStatus(suspending, 'SUSPENDED')} onClose={() => setSuspending(null)} />
            )}
        </div>
    );
}