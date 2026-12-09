// "Acme Trading Ltd." -> "acme-trading-ltd". Matches the API pattern ^[a-z0-9][a-z0-9-]{1,62}$.
export function slugify(name) {
    return name
        .toLowerCase()
        .normalize('NFKD')
        .replace(/[\u0300-\u036f]/g, '')
        .replace(/[^a-z0-9]+/g, '-')
        .replace(/^-+|-+$/g, '')
        .slice(0, 63)
        .replace(/-+$/g, '');
}