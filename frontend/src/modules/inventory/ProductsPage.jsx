import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ChevronLeft, ChevronRight, Package, Plus, Search, Tags } from 'lucide-react';
import Badge from '@/components/Badge.jsx';
import Button from '@/components/Button.jsx';
import Card from '@/components/Card.jsx';
import EmptyState from '@/components/EmptyState.jsx';
import ErrorText from '@/components/ErrorText.jsx';
import PageHeader from '@/components/PageHeader.jsx';
import Skeleton from '@/components/Skeleton.jsx';
import { useAuth } from '@/hooks/useAuth.js';
import { useDebounced } from '@/hooks/useDebounced.js';
import { useToast } from '@/hooks/useToast.js';
import CategoriesModal from '@/modules/inventory/CategoriesModal.jsx';
import { listCategories, listProducts, listUnitsOfMeasure } from '@/modules/inventory/inventoryApi.js';
import ProductModal from '@/modules/inventory/ProductModal.jsx';
import { listCompanies } from '@/modules/organization/organizationApi.js';
import { describeError } from '@/utils/errors.js';

const PAGE_SIZE = 25;
const SELECT = 'rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm outline-none focus:border-indigo-500 focus:ring-4 focus:ring-indigo-500/10';

export default function ProductsPage() {
    const { tenantId, can } = useAuth();
    const toast = useToast();
    const [companies, setCompanies] = useState([]);
    const [units, setUnits] = useState([]);
    const [companyId, setCompanyId] = useState('');
    const [categories, setCategories] = useState([]);
    const [search, setSearch] = useState('');
    const q = useDebounced(search.trim());
    const [status, setStatus] = useState('ACTIVE');
    const [categoryId, setCategoryId] = useState('');
    const [page, setPage] = useState(0);
    const [data, setData] = useState({ items: [], hasMore: false });
    const [reloadKey, setReloadKey] = useState(0);
    const [setupDone, setSetupDone] = useState(false);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState(null);
    const [editor, setEditor] = useState(null);   // { product } (null product = new)
    const [showCategories, setShowCategories] = useState(false);
    const canManage = can('inventory.product.manage');

    // Companies and units once per organization.
    useEffect(() => {
        let cancelled = false;
        setSetupDone(false);
        Promise.all([listCompanies(), listUnitsOfMeasure()])
            .then(([c, u]) => {
                if (cancelled) return;
                setCompanies(c);
                setUnits(u);
                setCompanyId(c[0]?.id ?? '');
            })
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setSetupDone(true));
        return () => {
            cancelled = true;
        };
    }, [tenantId]);

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        listCategories(companyId)
            .then((rows) => !cancelled && setCategories(rows))
            .catch((err) => !cancelled && setError(describeError(err)));
        return () => {
            cancelled = true;
        };
    }, [companyId, reloadKey]);

    useEffect(() => {
        if (!companyId) return undefined;
        let cancelled = false;
        setLoading(true);
        setError(null);
        listProducts(companyId, { q, status, categoryId, page, size: PAGE_SIZE })
            .then((result) => !cancelled && setData(result))
            .catch((err) => !cancelled && setError(describeError(err)))
            .finally(() => !cancelled && setLoading(false));
        return () => {
            cancelled = true;
        };
    }, [companyId, q, status, categoryId, page, reloadKey]);

    const company = companies.find((c) => c.id === companyId);
    const resetPage = (setter) => (e) => {
        setter(e.target.value);
        setPage(0);
    };

    function saved(message) {
        setEditor(null);
        toast.success(message);
        setReloadKey((k) => k + 1);
    }

    if (setupDone && companies.length === 0 && !error) {
        return (
            <div>
                <PageHeader title="Products" description="What you buy, make and sell." />
                <Card>
                    <EmptyState icon={Package} title="Create a company first"
                                description="Products belong to a company. Add one, then come back to build its catalogue."
                                action={<Link to="/companies" className="text-sm font-medium text-indigo-600 hover:text-indigo-500">Go to companies</Link>} />
                </Card>
            </div>
        );
    }

    const newButton = canManage && company && <Button icon={Plus} onClick={() => setEditor({ product: null })}>New product</Button>;
    const actions = (
        <>
            {company && <Button variant="secondary" icon={Tags} onClick={() => setShowCategories(true)}>Categories</Button>}
            {newButton}
        </>
    );

    return (
        <div>
            <PageHeader title="Products" description="The catalogue of goods and services for a company." actions={actions} />

            <div className="mb-4 flex flex-wrap items-center gap-3">
                {companies.length > 1 && (
                    <select aria-label="Company" className={SELECT} value={companyId}
                            onChange={(e) => { setCompanyId(e.target.value); setCategoryId(''); setPage(0); }}>
                        {companies.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                    </select>
                )}
                <label className="relative min-w-[14rem] flex-1">
                    <Search size={16} className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" aria-hidden="true" />
                    <span className="sr-only">Search products</span>
                    <input type="search" value={search} onChange={resetPage(setSearch)} placeholder="Search by SKU or name"
                           className={`${SELECT} w-full pl-9`} />
                </label>
                <select aria-label="Category" className={SELECT} value={categoryId} onChange={resetPage(setCategoryId)}>
                    <option value="">All categories</option>
                    {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                </select>
                <select aria-label="Status" className={SELECT} value={status} onChange={resetPage(setStatus)}>
                    <option value="ACTIVE">Active</option>
                    <option value="ARCHIVED">Archived</option>
                    <option value="ALL">All</option>
                </select>
            </div>

            <Card className="overflow-hidden">
                {loading && <Skeleton />}
                {error && <div className="p-5"><ErrorText>{error}</ErrorText></div>}
                {!loading && !error && data.items.length === 0 && (
                    <EmptyState icon={Package} title={q || categoryId || status !== 'ACTIVE' ? 'No products match' : 'No products yet'}
                                description={q || categoryId || status !== 'ACTIVE' ? 'Try a different search or filter.' : 'Add your first product to start building the catalogue.'}
                                action={!q && !categoryId && newButton} />
                )}
                {data.items.length > 0 && !loading && (
                    <div className="overflow-x-auto">
                        <table className="w-full text-left text-sm">
                            <thead className="bg-slate-50/70 text-xs uppercase tracking-wider text-slate-500">
                            <tr>{['SKU', 'Product', 'Category', 'Unit', 'Type', 'Status'].map((h) => <th key={h} className="px-5 py-3 font-semibold">{h}</th>)}</tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                            {data.items.map((p) => (
                                <tr key={p.id} className={`transition hover:bg-slate-50/60 ${canManage ? 'cursor-pointer' : ''}`}
                                    onClick={canManage ? () => setEditor({ product: p }) : undefined}>
                                    <td className="px-5 py-3.5 font-mono text-xs font-semibold text-slate-700">{p.sku}</td>
                                    <td className="px-5 py-3.5">
                                        <p className="font-medium text-slate-900">{p.name}</p>
                                        {p.description && <p className="max-w-md truncate text-xs text-slate-500">{p.description}</p>}
                                    </td>
                                    <td className="px-5 py-3.5 text-slate-600">{p.categoryName ?? '–'}</td>
                                    <td className="px-5 py-3.5 font-mono text-xs text-slate-600">{p.uomCode}</td>
                                    <td className="px-5 py-3.5">
                                        <div className="flex gap-1.5">
                                            <Badge tone={p.kind === 'GOODS' ? 'indigo' : 'slate'}>{p.kind === 'GOODS' ? 'Goods' : 'Service'}</Badge>
                                            {p.tracking !== 'NONE' && <Badge tone="amber">{p.tracking === 'BATCH' ? 'Batch' : 'Serial'}</Badge>}
                                        </div>
                                    </td>
                                    <td className="px-5 py-3.5"><Badge tone={p.status === 'ACTIVE' ? 'emerald' : 'slate'}>{p.status === 'ACTIVE' ? 'Active' : 'Archived'}</Badge></td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </Card>

            <div className="mt-4 flex items-center justify-end gap-2">
                <span className="mr-2 text-sm text-slate-500">Page {page + 1}</span>
                <Button variant="secondary" size="sm" icon={ChevronLeft} disabled={page === 0 || loading} onClick={() => setPage((p) => p - 1)}>Previous</Button>
                <Button variant="secondary" size="sm" disabled={!data.hasMore || loading} onClick={() => setPage((p) => p + 1)}>
                    Next <ChevronRight size={14} aria-hidden="true" />
                </Button>
            </div>

            {editor && company && (
                <ProductModal company={company} product={editor.product} categories={categories} units={units}
                              onClose={() => setEditor(null)} onSaved={saved} />
            )}
            {showCategories && company && (
                <CategoriesModal company={company} categories={categories} canManage={canManage}
                                 onClose={() => setShowCategories(false)}
                                 onChanged={async () => setCategories(await listCategories(company.id))} />
            )}
        </div>
    );
}