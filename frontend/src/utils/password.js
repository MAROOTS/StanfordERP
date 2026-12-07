const MIN_LENGTH = 12;
const MAX_BYTES = 72; // bcrypt ignores everything after 72 bytes, so the API rejects longer passwords

// Mirrors the server-side policy so people get feedback while typing. The server is still authoritative.
export function passwordRules(password, email = '') {
    const lower = password.toLowerCase();
    const mail = email.trim().toLowerCase();
    const localPart = mail.split('@')[0];
    return [
        { id: 'length', label: 'At least 12 characters', ok: [...password].length >= MIN_LENGTH },
        { id: 'email', label: 'Not your email address', ok: lower !== '' && lower !== mail && lower !== localPart },
        { id: 'variety', label: 'Not just a repeated character', ok: new Set(lower).size >= 4 },
    ];
}

export function passwordIsAcceptable(password, email = '') {
    const bytes = new TextEncoder().encode(password).length;
    return bytes <= MAX_BYTES && passwordRules(password, email).every((rule) => rule.ok);
}