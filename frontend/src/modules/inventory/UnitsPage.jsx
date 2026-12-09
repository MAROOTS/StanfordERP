import { useEffect, useState } from 'react';
import { PauseCircle, PlayCircle, Plus, Ruler } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField, { SelectField } from '@/components/TextField.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useToast } from '@/hooks/useToast.js';
import {
    addDefaultUnits, createUnitOfMeasure, listUnitsOfMeasure, updateUnitOfMeasure,
} from '@/modules/inventory/inventoryApi.js';
import { describeError } from '@/utils/errors.js';

const EMPTY_FORM = { code: '', name: '', decimalPlaces: '0' };

export default function UnitsPage() {
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const [units, setUnits] = useState([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState(null);
    const [editor, setEditor] = useState(null); // { unit } where unit is null for a new one
    const [form, setForm] = useState(EMPTY_FORM);
    const [formError, setFormError] = useState(null);
    const [saving, setSaving] = useState(false);
    const [seeding, setSeeding] = useState(false);
    const canManage = can('inventory.product.manage');

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setError(null);
        listUnitsOfMeasure()
            .then((rows) => !cancelled && setUnits(rows))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [tenantId]);

    function openEditor(unit) {
        setForm(unit ? { code: unit.code, name: unit.name, decimalPlaces: String(unit.decimalPlaces) } : EMPTY_FORM);
        setFormError(null);
        setEditor({ unit });
    }

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setFormError(null);
        try {
            const unit = editor.unit;
            if (unit) {
                await updateUnitOfMeasure(unit.id, { name: form.name.trim(), status: unit.status, version: unit.version });
            } else {
                await createUnitOfMeasure({ code: form.code.trim(), name: form.name.trim(), decimalPlaces: Number(form.decimalPlaces) });
            }
            setUnits(await listUnitsOfMeasure());
            setEditor(null);
            toast.success(unit ? 'Unit updated' : 'Unit added');
        } catch (err) {
            setFormError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    async function toggleStatus(unit) {
        const status = unit.status === 'ACTIVE' ? 'ARCHIVED' : 'ACTIVE';
        try {
            await updateUnitOfMeasure(unit.id, { name: unit.name, status, version: unit.version });
            setUnits(await listUnitsOfMeasure());
        } catch (err) {
            toast.error(describeError(err));
        }
    }

    async function seedDefaults() {
        setSeeding(true);
        try {
            const result = await addDefaultUnits();
            setUnits(await listUnitsOfMeasure());
            toast.success(result.created > 0 ? `${result.created} common units added` : 'All common units already exist');
        } catch (err) {
            toast.error(describeError(err));
        } finally {
            setSeeding(false);
        }
    }

    const actions = canManage && (
        <>
            <Button variant="secondary" icon={Ruler} loading={seeding} onClick={seedDefaults}>Add common units</Button>
            <Button icon={Plus} onClick={() => openEditor(null)}>New unit</Button>
        </>
    );

    return (
        <div>
            <PageHeader title="Units of measure" description="How products are counted. Each unit decides how many decimals a quantity can carry." actions={actions} />

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && units.length === 0 && (
                    <EmptyState icon={Ruler} title="No units yet"
                                description="Start with the common ones (pieces, kilograms, litres, metres) and add your own as needed."
                                action={canManage && <Button icon={Ruler} loading={seeding} onClick={seedDefaults}>Add common units</Button>} />
                )}
                {units.length > 0 && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>{['Code', 'Name', 'Precision', 'Status', ''].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}</tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {units.map((u) => (
                                <tr key={u.id} className="transition hover:bg-slate-50/60">
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{u.code}</td>
                                    <td className="px-5 py-3.5 font-medium text-slate-900">{u.name}</td>
                                    <td className="px-5 py-3.5 text-slate-600">
                                        {u.decimalPlaces === 0 ? 'Whole numbers' : `${u.decimalPlaces} decimal${u.decimalPlaces === 1 ? '' : 's'}`}
                                        <span className="ml-2 font-mono text-xs text-slate-400">{(1).toFixed(u.decimalPlaces)}</span>
                                    </td>
                                    <td className="px-5 py-3.5"><Badge tone={u.status === 'ACTIVE' ? 'emerald' : 'slate'}>{u.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge></td>
                                    <td className="px-5 py-3.5">
                                        {canManage && (
                                            <div className="flex justify-end gap-1">
                                                <Button variant="ghost" size="sm" onClick={() => openEditor(u)}>Rename</Button>
                                                <Button variant="ghost" size="sm" icon={u.status === 'ACTIVE' ? PauseCircle : PlayCircle} onClick={() => toggleStatus(u)}>
                                                    {u.status === 'ACTIVE' ? 'Archive' : 'Restore'}
                                                </Button>
                                            </div>
                                        )}
                                    </td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>

            {editor && (
                <Modal
                    onClose={() => setEditor(null)}
                    title={editor.unit ? `Rename ${editor.unit.code}` : 'New unit of measure'}
                    footer={(
                        <>
                            <Button variant="secondary" onClick={() => setEditor(null)}>Cancel</Button>
                            <Button type="submit" form="unit-form" loading={saving}>{editor.unit ? 'Save' : 'Add unit'}</Button>
                        </>
                    )}
                >
                    <form id="unit-form" onSubmit={onSubmit} className="grid gap-4">
                        <TextField label="Code" required maxLength={16} pattern="[A-Za-z0-9]+" value={form.code} disabled={Boolean(editor.unit)}
                                   hint={editor.unit ? 'The code cannot be changed.' : 'Short and uppercase, for example PCS or KG.'}
                                   onChange={(e) => setForm((f) => ({ ...f, code: e.target.value.toUpperCase() }))} />
                        <TextField label="Name" required maxLength={100} value={form.name}
                                   onChange={(e) => setForm((f) => ({ ...f, name: e.target.value }))} />
                        <SelectField label="Decimal places" value={form.decimalPlaces} disabled={Boolean(editor.unit)}
                                     hint={editor.unit ? 'Precision cannot be changed once the unit exists.' : 'How fine quantities can be. Cannot be changed later.'}
                                     onChange={(e) => setForm((f) => ({ ...f, decimalPlaces: e.target.value }))}>
                            {[0, 1, 2, 3, 4, 5, 6].map((n) => <option key={n} value={n}>{n} ({(1).toFixed(n)})</option>)}
                        </SelectField>
                        <ErrorText>{formError}</ErrorText>
                    </form>
                </Modal>
            )}
        </div>
    );
}
