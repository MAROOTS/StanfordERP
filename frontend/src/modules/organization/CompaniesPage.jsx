import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import TextField from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { createCompany, listCompanies } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

const browserTimezone = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
const EMPTY_FORM = { code: '', name: '', legalName: '', baseCurrency: 'KES', countryCode: 'KE', timezone: browserTimezone };

export default function CompaniesPage() {
    const { tenantId, can } = useAuth();
    const [companies, setCompanies] = useState([]);
    const [loading, setLoading] = useState(true);
    const [loadError, setLoadError] = useState(null);
    const [form, setForm] = useState(EMPTY_FORM);
    const [formError, setFormError] = useState(null);
    const [saving, setSaving] = useState(false);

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
            setForm(EMPTY_FORM);
        } catch (err) {
            setFormError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <div className="grid gap-4">
            <h2 className="text-xl font-semibold">Companies</h2>

            <Card className="overflow-x-auto">
                {loading && <p className="text-slate-500">Loading…</p>}
                <ErrorText>{loadError}</ErrorText>
                {!loading && !loadError && companies.length === 0 && <p className="text-slate-500">No companies yet.</p>}
                {companies.length > 0 && (
                    <table className="w-full text-left text-sm">
                        <thead className="text-slate-500">
                        <tr>
                            {['Code', 'Name', 'Currency', 'Country', 'Timezone', 'Status'].map((h) => (
                                <th key={h} className="border-b border-slate-200 px-3 py-2 font-semibold">{h}</th>
                            ))}
                        </tr>
                        </thead>
                        <tbody>
                        {companies.map((c) => (
                            <tr key={c.id} className="border-b border-slate-100 last:border-0">
                                <td className="px-3 py-2 font-medium">{c.code}</td>
                                <td className="px-3 py-2">{c.name}</td>
                                <td className="px-3 py-2">{c.baseCurrency}</td>
                                <td className="px-3 py-2">{c.countryCode}</td>
                                <td className="px-3 py-2">{c.timezone}</td>
                                <td className="px-3 py-2">{c.status}</td>
                            </tr>
                        ))}
                        </tbody>
                    </table>
                )}
            </Card>

            {can('organization.company.manage') && (
                <Card>
                    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
                        <h3 className="font-semibold sm:col-span-2 lg:col-span-3">Add company</h3>
                        <TextField label="Code" required maxLength={32} pattern="[A-Za-z0-9_\-]+" value={form.code}
                                   onChange={(e) => update('code', e.target.value)} />
                        <TextField label="Name" required maxLength={200} value={form.name}
                                   onChange={(e) => update('name', e.target.value)} />
                        <TextField label="Legal name" maxLength={300} value={form.legalName}
                                   onChange={(e) => update('legalName', e.target.value)} />
                        <TextField label="Currency" required pattern="[A-Z]{3}" maxLength={3} value={form.baseCurrency}
                                   onChange={(e) => update('baseCurrency', e.target.value.toUpperCase())} />
                        <TextField label="Country" required pattern="[A-Z]{2}" maxLength={2} value={form.countryCode}
                                   onChange={(e) => update('countryCode', e.target.value.toUpperCase())} />
                        <TextField label="Timezone" required maxLength={64} value={form.timezone}
                                   onChange={(e) => update('timezone', e.target.value)} />
                        <ErrorText className="sm:col-span-2 lg:col-span-3">{formError}</ErrorText>
                        <div className="sm:col-span-2 lg:col-span-3">
                            <Button type="submit" disabled={saving}>{saving ? 'Saving…' : 'Add company'}</Button>
                        </div>
                    </form>
                </Card>
            )}
        </div>
    );
}