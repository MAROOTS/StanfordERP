const MAX_INTEGER_DIGITS = 9;

// Quantities are handled as text, never as floating-point numbers: "0.1 + 0.2" must never creep into a ledger.
// Returns a message when the text is not a valid quantity for a unit with `decimalPlaces`, otherwise null.
export function checkQuantity(text, decimalPlaces, { signed = false, zero = false } = {}) {
    const value = text.trim();
    if (value === '') return 'Enter a quantity.';
    const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(value);
    if (!match) return 'Use digits and an optional decimal point, for example 12.5.';
    const [, minus, integer, fraction = ''] = match;
    if (minus && !signed) return 'The quantity must be positive.';
    if (!zero && /^0*$/.test(integer) && /^0*$/.test(fraction)) return 'The quantity cannot be zero.';
    if (integer.replace(/^0+(?=\d)/, '').length > MAX_INTEGER_DIGITS) return 'That quantity is too large.';
    if (fraction.length > decimalPlaces) {
        return decimalPlaces === 0 ? 'This unit only allows whole numbers.' : `This unit allows at most ${decimalPlaces} decimal place${decimalPlaces === 1 ? '' : 's'}.`;
    }
    return null;
}

// How much was gained or lost, with its sign: "+2", "−2", "0".
export function showDifference(text) {
    if (text.startsWith('-')) return `−${text.slice(1)}`;
    return /[1-9]/.test(text) ? `+${text}` : text;
}
