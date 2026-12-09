import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Building2, Plus } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import { createCompany, listCompanies } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

const browserTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
const EMPTY_FORM = { code: '', name: '', legalName: '', baseCurrency: 'KES', countryCode: 'KE', timezone: browserTimezone };

export default function CompaniesPage() {
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const [companies, setCompanies] = useState([]);
    const [loading, setLoading] = useState(true);
    const [loadError, setLoadError] = useState(null);
    const [adding, setAdding] = useState(false);
    const [form, setForm] = useState(EMPTY_FORM);
    const [formError, setFormError] = useState(null);
    const [saving, setSaving] = useState(false);
    const canManage = can('organization.company.manage');

    // Reload whenever the organization changes; ignore answers that arrive after the user moved on.
    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setLoadError(null);
        listCompanies()
            .then((rows) => !cancelled && setCompanies(rows))
            .catch((err) => !cancelled && setLoadError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [tenantId]);

    function update(field, value) {
        setForm((f) => ({ ...f, [field]: value }));
    }

    function openForm() {
        setForm(EMPTY_FORM);
        setFormError(null);
        setAdding(true);
    }

    async function onSubmit(event) {
        event.preventDefault();
        setFormError(null);
        setSaving(true);
        try {
            const created = await createCompany({
                ...form,
                code: form.code.trim(),
                name: form.name.trim(),
                legalName: form.legalName.trim() || null,
            });
            setCompanies((rows) => [...rows, created].sort((a, b) => a.code.localeCompare(b.code)));
            setAdding(false);
            toast.success(`${created.name} was added`);
        } catch (err) {
            setFormError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    const addButton = canManage && <Button icon={Plus} onClick={openForm}>Add company</Button>;

    return (
        <div>
            <PageHeader title="Companies" description="The legal entities that own your accounting records." actions={addButton} />

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {loadError && <div className="p-5"><ErrorText>{loadError}</ErrorText></div>}
                {!loading && !loadError && companies.length === 0 && (
                    <EmptyState icon={Building2} title="No companies yet"
                                description="Add your first company to start organizing branches, warehouses and books."
                                action={addButton} />
                )}
                {companies.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>
                                {['Company', 'Currency', 'Country', 'Timezone', 'Status'].map((h) => (
                                    <th key={h} className="px-5 py-3 font-semibold">{h}</th>
                                ))}
                            </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {companies.map((c) => (
                                <tr key={c.id} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5">
                                        <div className="flex items-center gap-3">
                        <span className="grid size-9 place-items-center rounded-lg bg-indigo-50 font-mono text-xs font-semibold text-indigo-700">
                          {c.code.slice(0, 3)}
                        </span>
                                            <div>
                                                <Link to={`/companies/${c.id}`} className="font-medium text-slate-900 hover:text-indigo-600">{c.name}</Link>
                                                <p className="text-xs text-slate-500">{c.legalName ?? c.code}</p>
                                            </div>
                                        </div>
                                    </td>
                                    <td className="px-5 py-3.5">{c.baseCurrency}</td>
                                    <td className="px-5 py-3.5">{c.countryCode}</td>
                                    <td className="px-5 py-3.5 text-slate-600">{c.timezone}</td>
                                    <td className="px-5 py-3.5">
                                        <Badge tone={c.status === 'ACTIVE' ? 'emerald' : 'slate'}>{c.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge>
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
                    size="lg"
                    onClose={() => setAdding(false)}
                    title="Add company"
                    description="A legal entity with its own base currency and fiscal settings."
                    footer={(
                        <>
                            <Button variant="secondary" onClick={() => setAdding(false)}>Cancel</Button>
                            <Button type="submit" form="company-form" loading={saving}>Add company</Button>
                        </>
                    )}
                >
                    <form id="company-form" onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
                        <TextField label="Code" required maxLength={32} pattern="[A-Za-z0-9_\-]+" value={form.code}
                                   hint="Letters, numbers, dashes. Shown in documents." onChange={(e) => update('code', e.target.value)} />
                        <TextField label="Name" required maxLength={200} value={form.name}
                                   onChange={(e) => update('name', e.target.value)} />
                        <TextField label="Legal name" maxLength={300} value={form.legalName} className="sm:col-span-2"
                                   onChange={(e) => update('legalName', e.target.value)} />
                        <TextField label="Currency" required pattern="[A-Z]{3}" maxLength={3} value={form.baseCurrency}
                                   onChange={(e) => update('baseCurrency', e.target.value.toUpperCase())} />
                        <TextField label="Country" required pattern="[A-Z]{2}" maxLength={2} value={form.countryCode}
                                   onChange={(e) => update('countryCode', e.target.value.toUpperCase())} />
                        <TextField label="Timezone" required maxLength={64} value={form.timezone} className="sm:col-span-2"
                                   onChange={(e) => update('timezone', e.target.value)} />
                        <ErrorText className="sm:col-span-2">{formError}</ErrorText>
                    </form>
                </Modal>
            )}
        </div>
    );
}
