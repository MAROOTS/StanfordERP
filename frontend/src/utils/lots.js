import { checkQuantity } from '@/utils/quantity.js';

// Which batches or serial numbers move. Amounts are added up on whole numbers (BigInt), never on floating point.
const SCALE = 6;
export const MAX_LOTS = 500;

function units(text) {
    const match = /^(\d+)(?:\.(\d{1,6}))?$/.exec(String(text).trim());
    return match ? BigInt(match[1] + (match[2] ?? '').padEnd(SCALE, '0')) : null;
}

function show(value) {
    const digits = value.toString().padStart(SCALE + 1, '0');
    return `${digits.slice(0, -SCALE)}.${digits.slice(-SCALE)}`.replace(/\.?0+$/, '');
}

// One per line, or separated by commas: whatever a scanner or a spreadsheet gives.
export function parseSerials(text) {
    return text.split(/[\n\r\t,;]+/).map((s) => s.trim().toUpperCase()).filter(Boolean);
}

// Shares a quantity over what is in stock, in the given order (soonest to expire first). Expired stock is left alone.
export function suggestLots(choices, quantity) {
    let left = units(quantity) ?? 0n;
    const amounts = {};
    for (const c of choices) {
        if (c.expired || left === 0n) continue;
        const take = units(c.onHand) < left ? units(c.onHand) : left;
        amounts[c.code] = show(take);
        left -= take;
    }
    return amounts;
}

function serials({ quantity, choices, value }) {
    const codes = parseSerials(value?.text ?? '');
    const lots = codes.map((code) => ({ code }));
    const repeated = codes.find((c, i) => codes.indexOf(c) !== i);
    if (repeated) return { lots, problem: `${repeated} is in the list twice.` };
    if (choices) {
        const known = new Set(choices.map((c) => c.code));
        const stranger = codes.find((c) => !known.has(c));
        if (stranger) return { lots, problem: `${stranger} is not one of the serial numbers that can be taken.` };
    }
    const wrong = units(quantity) !== BigInt(codes.length) * 10n ** BigInt(SCALE);
    return { lots, problem: wrong ? `${codes.length} of ${quantity} serial numbers entered.` : null };
}

function batches({ quantity, decimals, choices, suggest, value }) {
    let lots;
    if (choices) {
        const amounts = value?.amounts ?? (suggest || choices.length === 1 ? suggestLots(choices, quantity) : {});
        lots = choices.map((c) => ({ code: c.code, quantity: (amounts[c.code] ?? '').trim(), onHand: c.onHand }))
            .filter((l) => l.quantity !== '' && !/^0*\.?0*$/.test(l.quantity));
    } else {
        const rows = value?.rows ?? [{ code: '', expiresOn: '', quantity: '' }];
        // A single batch is the whole quantity, so nobody has to type it twice.
        lots = rows.map((r) => ({ code: r.code.trim().toUpperCase(), expiresOn: r.expiresOn || null, quantity: rows.length === 1 ? quantity : r.quantity.trim() }));
        if (lots.some((l) => l.code === '')) return { lots, problem: 'Enter the batch number.' };
        const repeated = lots.find((l, i) => lots.findIndex((o) => o.code === l.code) !== i);
        if (repeated) return { lots, problem: `Batch ${repeated.code} is in the list twice.` };
    }
    let total = 0n;
    for (const lot of lots) {
        const problem = checkQuantity(lot.quantity, decimals);
        if (problem) return { lots, problem: `Batch ${lot.code}: ${problem}` };
        if (lot.onHand !== undefined && units(lot.quantity) > units(lot.onHand)) return { lots, problem: `Batch ${lot.code} has only ${lot.onHand}.` };
        total += units(lot.quantity);
    }
    return {
        lots: choices ? lots.map((l) => ({ code: l.code, quantity: l.quantity })) : lots,
        problem: total === units(quantity) ? null : `The batches add up to ${show(total)}, not ${quantity}.`,
    };
}

/**
 * What to send for one line, and what is still wrong with it.
 * choices: what can be taken; leave it out for goods coming in; null while loading. suggest: fill in soonest to expire first.
 * value: what the person has entered so far, { rows } or { amounts } or { text }.
 */
export function resolveLots(line) {
    if (!line.tracking || line.tracking === 'NONE') return { lots: undefined, problem: null };
    if (line.choices === null) return { lots: [], problem: 'Loading what is in stock…' };
    if (units(line.quantity) === null || units(line.quantity) === 0n) return { lots: [], problem: 'Enter the quantity first.' };
    const result = line.tracking === 'SERIAL' ? serials(line) : batches(line);
    if (result.lots.length > MAX_LOTS) return { ...result, problem: `At most ${MAX_LOTS} at a time. Split this into parts.` };
    return result;
}
