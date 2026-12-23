import { useEffect, useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import TextField from '@/components/TextField.jsx';
import { getPurchasingSettings, updatePurchasingSettings } from '@/modules/procurement/procurementApi.js';
import { describeError } from '@/utils/errors.js';
import { checkAmount } from '@/utils/money.js';

export default function PurchasingSettingsModal({ company, onClose, onSaved }) {
    const [form, setForm] = useState(null);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    useEffect(() => {
        let cancelled = false;
        getPurchasingSettings(company.id)
            .then((settings) => !cancelled && setForm(settings))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [company.id]);

    const problem = form && checkAmount(form.overReceiptPercent, { max: 100, decimals: 2 });

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await updatePurchasingSettings(company.id, { ...form, overReceiptPercent: form.overReceiptPercent.trim() });
            onSaved('Purchasing rules saved');
        } catch (err) {
            setError(describeError(err));
        } finally {
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title="Purchasing rules" description={company.name}
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Cancel</Button>
                       <Button type="submit" form="purchasing-settings" loading={saving} disabled={!form || Boolean(problem)}>Save</Button>
                   </>
               )}>
            {!form && !error && <Skeleton rows={2} />}
            <form id="purchasing-settings" onSubmit={onSubmit} className="grid gap-5">
                {form && (
                    <>
                        <TextField label="Over-receipt tolerance (%)" inputMode="decimal" value={form.overReceiptPercent}
                                   onChange={(e) => setForm((f) => ({ ...f, overReceiptPercent: e.target.value }))}
                                   hint={problem ?? 'How much more than ordered may be received. 0 refuses any extra. Applies to orders approved from now on.'} />
                        <label className="flex items-start gap-3 text-sm text-slate-700">
                            <input type="checkbox" className="mt-0.5 size-4 rounded border-slate-300 accent-indigo-600" checked={form.allowSelfApproval}
                                   onChange={(e) => setForm((f) => ({ ...f, allowSelfApproval: e.target.checked }))} />
                            <span>
                                <span className="font-medium">Allow people to approve their own orders</span>
                                <span className="mt-0.5 block text-xs text-slate-500">
                                    Only for companies too small to have a second approver. These orders are marked as self-approved.
                                </span>
                            </span>
                        </label>
                    </>
                )}
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
