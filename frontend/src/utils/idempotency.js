// One key per opened form: if the request is repeated (double click, network retry) the server acts on it once.
export const newKey = () => globalThis.crypto?.randomUUID?.() ?? `k-${Date.now()}-${Math.random().toString(36).slice(2)}`;
