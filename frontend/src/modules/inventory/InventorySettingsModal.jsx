import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { getInventorySettings, updateInventorySettings } from '@/modules/inventory/stockCountApi.js';
import { describeError } from '@/utils/errors.js';

export default function InventorySettingsModal({ company, onClose, onSaved }) {
    const [form, setForm] = useState(null);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        getInventorySettings(company.id)
            .then((settings) => !cancelled && setForm(settings))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id]);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await updateInventorySettings(company.id, form);
            onSaved('Stock count rules saved');
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title="Stock count rules" description={company.name}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="inventory-settings" loading={saving} disabled={!form}>Save</Button>
                   </>
               )}>
            {!form && !error && <Skeleton rows={1} />}
            <form id="inventory-settings" onSubmit={onSubmit} className="grid gap-5">
                {form && (
                    <label className="flex items-start gap-3 text-sm text-slate-700">
                        <input type="checkbox" className="mt-0.5 size-4 rounded border-slate-300 accent-indigo-600" checked={form.allowSelfCountApproval}
                               onChange={(e) => setForm((f) => ({ ...f, allowSelfCountApproval: e.target.checked }))} />
                        <span>
                            <span className="font-medium">Allow people to approve counts they took part in</span>
                            <span className="mt-0.5 block text-xs text-slate-500">
                                Only for companies too small to have a second person. These counts are marked as self-approved.
                            </span>
                        </span>
                    </label>
                )}
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
