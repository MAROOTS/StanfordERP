import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, GitBranch, Lock, Network, Plus, Wallet, Warehouse } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField, { TextAreaField } from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import { createUnit, getCompany, listUnits } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

const KINDS = [
    { key: 'branches', label: 'Branches', singular: 'branch', icon: GitBranch, hasBranch: false, hasAddress: false },
    { key: 'departments', label: 'Departments', singular: 'department', icon: Network, hasBranch: true, hasAddress: false },
    { key: 'cost-centers', label: 'Cost centres', singular: 'cost centre', icon: Wallet, hasBranch: false, hasAddress: false },
    { key: 'warehouses', label: 'Warehouses', singular: 'warehouse', icon: Warehouse, hasBranch: true, hasAddress: true },
];

const EMPTY_FORM = { code: '', name: '', branchId: '', address: '' };

export default function CompanyDetailPage() {
    const { companyId } = useParams();
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const [company, setCompany] = useState(null);
    const [kind, setKind] = useState(KINDS[0]);
    const [units, setUnits] = useState([]);
    const [branches, setBranches] = useState([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState(null);
    const [adding, setAdding] = useState(false);
    const [form, setForm] = useState(EMPTY_FORM);
    const [formError, setFormError] = useState(null);
    const [saving, setSaving] = useState(false);
    const canRead = can('organization.structure.read');
    const canManage = can('organization.structure.manage');

    useEffect(() => {
        let cancelled = false;
        getCompany(companyId)
            .then((data) => !cancelled && setCompany(data))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, tenantId]);

    useEffect(() => {
        if (!canRead) return undefined;
        let cancelled = false;
        setLoading(true);
        setError(null);
        Promise.all([listUnits(companyId, kind.key), kind.hasBranch ? listUnits(companyId, 'branches') : Promise.resolve([])])
            .then(([rows, branchRows]) => {
                if (cancelled) return;
                setUnits(rows);
                setBranches(branchRows);
            })
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, tenantId, kind, canRead]);

    function openForm() {
        setForm(EMPTY_FORM);
        setFormError(null);
        setAdding(true);
    }

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setFormError(null);
        const body = { code: form.code.trim(), name: form.name.trim() };
        if (kind.hasBranch) body.branchId = form.branchId || null;
        if (kind.hasAddress) body.address = form.address.trim() || null;
        try {
            const created = await createUnit(companyId, kind.key, body);
            setUnits((rows) => [...rows, created].sort((a, b) => a.code.localeCompare(b.code)));
            setAdding(false);
            toast.success(`${created.name} was added`);
        } catch (err) {
            setFormError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    const branchName = (id) => branches.find((b) => b.id === id)?.name;

    return (
        <div>
            <Link to="/companies" className="mb-4 inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 hover:text-slate-800">
                <ArrowLeft size={14} aria-hidden="true" /> All companies
            </Link>

            <div className="mb-6 flex flex-wrap items-center gap-3">
        <span className="grid size-12 place-items-center rounded-xl bg-indigo-50 font-mono text-sm font-semibold text-indigo-700">
          {company?.code.slice(0, 3)}
        </span>
                <div>
                    <h1 className="text-2xl font-semibold tracking-tight">{company?.name ?? 'Company'}</h1>
                    {company && (
                        <p className="text-sm text-slate-500">
                            {company.legalName ?? company.code} · {company.baseCurrency} · {company.countryCode} · {company.timezone}
                        </p>
                    )}
                </div>
                {company && <Badge tone={company.status === 'ACTIVE' ? 'emerald' : 'slate'}>{company.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge>}
            </div>

            <div className="mb-4 inline-flex rounded-xl bg-slate-100 p-1" role="tablist">
                {KINDS.map((k) => (
                    <button
                        key={k.key}
                        type="button"
                        role="tab"
                        aria-selected={kind.key === k.key}
                        onClick={() => setKind(k)}
                        className={`flex items-center gap-2 rounded-lg px-3 py-1.5 text-sm font-medium transition ${
                            kind.key === k.key ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-500 hover:text-slate-800'
                        }`}
                    >
                        <k.icon size={15} aria-hidden="true" /> {k.label}
                    </button>
                ))}
            </div>

            <Card className="overflow-hidden">
                {!canRead ? (
                    <EmptyState icon={Lock} title="You do not have access to this area"
                                description="Ask an administrator to grant you permission to view the organization structure." />
                ) : (
                    <>
                        <div className="flex items-center justify-between border-b border-slate-100 px-5 py-3">
                            <p className="text-sm font-medium text-slate-700">{kind.label} ({units.length})</p>
                            {canManage && <Button size="sm" icon={Plus} onClick={openForm}>Add {kind.singular}</Button>}
                        </div>
                        {loading && <Skeleton rows={3} />}
                        {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                        {!loading && !error && units.length === 0 && (
                            <EmptyState icon={kind.icon} title={`No ${kind.label.toLowerCase()} yet`}
                                        description={`Add a ${kind.singular} to organize this company.`}
                                        action={canManage && <Button icon={Plus} onClick={openForm}>Add {kind.singular}</Button>} />
                        )}
                        {units.length > 0 && (
                            <div className="overflow-x-auto">
                                <table className="w-full text-left text-sm">
                                    <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                                    <tr>
                                        <th className="px-5 py-3 font-semibold">Code</th>
                                        <th className="px-5 py-3 font-semibold">Name</th>
                                        {kind.hasBranch && <th className="px-5 py-3 font-semibold">Branch</th>}
                                        {kind.hasAddress && <th className="px-5 py-3 font-semibold">Address</th>}
                                        <th className="px-5 py-3 font-semibold">Status</th>
                                    </tr>
                                    </thead>
                                    <tbody className="divide-y divide-slate-100">
                                    {units.map((u) => (
                                        <tr key={u.id} className="transition hover:bg-slate-50/60">
                                            <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{u.code}</td>
                                            <td className="px-5 py-3.5 font-medium text-slate-900">{u.name}</td>
                                            {kind.hasBranch && <td className="px-5 py-3.5 text-slate-600">{branchName(u.branchId) ?? '–'}</td>}
                                            {kind.hasAddress && <td className="px-5 py-3.5 text-slate-600">{u.address ?? '–'}</td>}
                                            <td className="px-5 py-3.5">
                                                <Badge tone={u.status === 'ACTIVE' ? 'emerald' : 'slate'}>{u.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge>
                                            </td>
                                        </tr>
                                    ))}
                                    </tbody>
                                </table>
                            </div>
                        )}
                    </>
                )}
            </Card>

            {adding && (
                <Modal
                    onClose={() => setAdding(false)}
                    title={`Add ${kind.singular}`}
                    footer={(
                        <>
                            <Button variant="secondary" onClick={() => setAdding(false)}>Cancel</Button>
                            <Button type="submit" form="unit-form" loading={saving}>Add {kind.singular}</Button>
                        </>
                    )}
                >
                    <form id="unit-form" onSubmit={onSubmit} className="grid gap-4">
                        <TextField label="Code" required maxLength={32} pattern="[A-Za-z0-9_\-]+" value={form.code}
                                   hint="Letters, numbers, dashes. Unique within the company."
                                   onChange={(e) => setForm((f) => ({ ...f, code: e.target.value }))} />
                        <TextField label="Name" required maxLength={200} value={form.name}
                                   onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))} />
                        {kind.hasBranch && (
                            <label className="grid gap-1.5 text-sm font-medium text-slate-700">
                                Branch
                                <select value={form.branchId} onChange={(e) => setForm((f) => ({ ...f, branchId: e.target.value }))}
                                        className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-normal shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10">
                                    <option value="">No branch</option>
                                    {branches.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
                                </select>
                            </label>
                        )}
                        {kind.hasAddress && (
                            <TextAreaField label="Address" maxLength={500} value={form.address}
                                           onChange={(e) => setForm((f) => ({ ...f, address: e.target.value }))} />
                        )}
                        <ErrorText>{formError}</ErrorText>
                    </form>
                </Modal>
            )}
        </div>
    );
}