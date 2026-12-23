// Money is computed on whole numbers (BigInt), never on floating point. The server computes the amounts that count;
// this only previews them while typing, using the same rule: round half up, to the currency's own decimals.

function parse(text) {
    const match = /^(\d+)(?:\.(\d+))?$/.exec(String(text).trim());
    if (!match) return null;
    const fraction = match[2] ?? '';
    return { units: BigInt(match[1] + fraction), scale: fraction.length };
}

function rescale(units, from, to) {
    if (from <= to) return units * 10n ** BigInt(to - from);
    const divisor = 10n ** BigInt(from - to);
    return (units + divisor / 2n) / divisor;
}

function format(units, decimals) {
    const digits = units.toString().padStart(decimals + 1, '0');
    return decimals === 0 ? digits : `${digits.slice(0, -decimals)}.${digits.slice(-decimals)}`;
}

export function currencyDecimals(code) {
    try {
        return new Intl.NumberFormat('en', { style: 'currency', currency: code }).resolvedOptions().maximumFractionDigits;
    } catch {
        return 2;
    }
}

// Lines that are not valid numbers yet are left out.
export function orderTotals(lines, decimals) {
    let net = 0n;
    let tax = 0n;
    for (const line of lines) {
        const quantity = parse(line.quantity);
        const price = parse(line.unitPrice);
        const percent = parse(line.taxPercent);
        if (!quantity || !price || !percent) continue;
        const lineNet = rescale(quantity.units * price.units, quantity.scale + price.scale, decimals);
        net += lineNet;
        tax += rescale(lineNet * percent.units, decimals + percent.scale + 2, decimals);
    }
    return { net: format(net, decimals), tax: format(tax, decimals), total: format(net + tax, decimals) };
}

// Returns a message when the text is not a valid non-negative number, otherwise null.
export function checkAmount(text, { max, decimals }) {
    const value = String(text).trim();
    const parsed = parse(value);
    if (!parsed) return 'Use digits and an optional decimal point, for example 12.50.';
    if (parsed.scale > decimals) return `Use at most ${decimals} decimal places.`;
    if (parsed.units > BigInt(max) * 10n ** BigInt(parsed.scale)) return `The most allowed is ${max}.`;
    return null;
}

// "1234567.50" becomes "1,234,567.50". Works on the text, so no digit is ever lost.
export function groupDigits(text) {
    const [integer, fraction] = String(text).split('.');
    const grouped = integer.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
    return fraction === undefined ? grouped : `${grouped}.${fraction}`;
}
