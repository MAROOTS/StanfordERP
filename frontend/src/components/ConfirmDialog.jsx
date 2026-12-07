import Button from '@/components/Button.jsx';
import Modal from '@/components/Modal.jsx';

export default function ConfirmDialog({ title, message, confirmLabel = 'Confirm', tone = 'danger', loading, onConfirm, onClose }) {
    return (
        <Modal
            onClose={onClose}
            title={title}
            footer={(
                <>
                    <Button variant="secondary" onClick={onClose}>Cancel</Button>
                    <Button variant={tone} loading={loading} onClick={onConfirm}>{confirmLabel}</Button>
                </>
            )}
        >
            <p className="text-sm text-slate-600">{message}</p>
        </Modal>
    );
}