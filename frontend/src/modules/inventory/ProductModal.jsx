import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import TextField, { SelectField, TextAreaField } from '@/components/TextField.jsx';
import { createProduct, updateProduct } from '@/modules/inventory/inventoryApi.js';
import { describeError } from '@/utils/errors.js';

export default function ProductModal({ company, product, categories, units, onClose, onSaved }) {
    const editing = Boolean(product);
    const activeUnits = units.filter((u) => u.status === 'ACTIVE' || u.id === product?.baseUomId);
    const [form, setForm] = useState({
        sku: product?.sku ?? '',
        name: product?.name ?? '',
        description: product?.description ?? '',
        categoryId: product?.categoryId ?? '',
        baseUomId: product?.baseUomId ?? activeUnits[0]?.id ?? '',
        kind: product?.kind ?? 'GOODS',
        tracking: product?.tracking ?? 'NONE',
        status: product?.status ?? 'ACTIVE',
    });
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);
    const set = (field) => (e) => setForm((f) => ({ ...f, [field]: e.target.value }));

    function changeKind(e) {
        const kind = e.target.value;
        setForm((f) => ({ ...f, kind, tracking: kind === 'SERVICE' ? 'NONE' : f.tracking }));
    }

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        const common = {
            name: form.name.trim(),
            description: form.description.trim() || null,
            categoryId: form.categoryId || null,
        };
        try {
            if (editing) {
                await updateProduct(company.id, product.id, { ...common, status: form.status, version: product.version });
            } else {
                await createProduct(company.id, {
                    ...common, sku: form.sku.trim(), baseUomId: form.baseUomId, kind: form.kind, tracking: form.tracking,
                });
            }
            onSaved(editing ? 'Product updated' : 'Product added');
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <Modal
            size="lg"
            onClose={onClose}
            title={editing ? `Edit ${product.sku}` : 'New product'}
            description={company.name}
            footer={(
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button type="submit" form="product-form" loading={saving} disabled={!form.baseUomId}>{editing ? 'Save changes' : 'Add product'}</Button>
                </>
            )}
        >
            <form id="product-form" onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
                <TextField label="SKU" required maxLength={64} pattern="[A-Za-z0-9][A-Za-z0-9._\/\-]*" value={form.sku} disabled={editing}
                           hint={editing ? 'The SKU cannot be changed.' : 'Your own stock code. Unique within the company.'}
                           onChange={(e) => setForm((f) => ({ ...f, sku: e.target.value.toUpperCase() }))} />
                <TextField label="Name" required maxLength={200} value={form.name} onChange={set('name')} />
                <TextAreaField label="Description" className="sm:col-span-2" maxLength={1000} value={form.description} onChange={set('description')} />
                <SelectField label="Category" value={form.categoryId} onChange={set('categoryId')}>
                    <option value="">No category</option>
                    {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                </SelectField>
                <SelectField label="Unit of measure" required value={form.baseUomId} disabled={editing} onChange={set('baseUomId')}
                             hint={editing ? 'Fixed once the product exists.' : units.length === 0 ? 'Create a unit of measure first.' : undefined}>
                    {activeUnits.map((u) => <option key={u.id} value={u.id}>{u.code} · {u.name}</option>)}
                </SelectField>
                <SelectField label="Type" value={form.kind} disabled={editing} onChange={changeKind}
                             hint={editing ? 'Fixed once the product exists.' : 'Goods are stocked. Services are not.'}>
                    <option value="GOODS">Goods</option>
                    <option value="SERVICE">Service</option>
                </SelectField>
                <SelectField label="Tracking" value={form.tracking} disabled={editing || form.kind === 'SERVICE'} onChange={set('tracking')}
                             hint="Track stock by batch or by individual serial number.">
                    <option value="NONE">None</option>
                    <option value="BATCH">By batch</option>
                    <option value="SERIAL">By serial number</option>
                </SelectField>
                {editing && (
                    <SelectField label="Status" value={form.status} onChange={set('status')} className="sm:col-span-2"
                                 hint="Archived products stay in history but cannot be used on new documents.">
                        <option value="ACTIVE">Active</option>
                        <option value="ARCHIVED">Archived</option>
                    </SelectField>
                )}
                <ErrorText className="sm:col-span-2">{error}</ErrorText>
            </form>
        </Modal>
    );
}