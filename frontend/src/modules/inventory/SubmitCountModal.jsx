import { useState } from 'react';
import Button from '@/components/Button.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import Modal from '@/components/Modal.jsx';
import { describeError } from '@/utils/errors.js';

export default function SubmitCountModal({ count, submit, onClose }) {
    const missing = count.lines - count.counted;
    const [agreed, setAgreed] = useState(false);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState(null);

    async function onSubmit(event) {
        event.preventDefault();
        setSaving(true);
        setError(null);
        try {
            await submit({ leaveUncounted: agreed });
        } catch (err) {
            setError(describeError(err));
            setSaving(false);
        }
    }

    return (
        <Modal onClose={onClose} title={`Submit ${count.number}?`} description="Someone else then approves it, and the stock is corrected. Until then it can still be sent back."
               footer={(
                   <>
                       <Button variant="secondary" onClick={onClose}>Keep counting</Button>
                       <Button type="submit" form="submit-count" loading={saving} disabled={missing > 0 && !agreed}>Submit</Button>
                   </>
               )}>
            <form id="submit-count" onSubmit={onSubmit} className="grid gap-4 text-sm text-slate-700">
                <p>{count.counted} of {count.lines} products counted, {count.different} with a difference.</p>
                {missing > 0 && (
                    <label className="flex items-start gap-3 rounded-lg bg-amber-50 p-3">
                        <input type="checkbox" className="mt-0.5 size-4 rounded border-slate-300 accent-indigo-600" checked={agreed} onChange={(e) => setAgreed(e.target.checked)} />
                        <span>{missing === 1 ? 'One product was' : `${missing} products were`} not counted. Leave {missing === 1 ? 'its' : 'their'} stock as it is. If there are none on the shelf, go back and enter 0.</span>
                    </label>
                )}
                <ErrorText>{error}</ErrorText>
            </form>
        </Modal>
    );
}
