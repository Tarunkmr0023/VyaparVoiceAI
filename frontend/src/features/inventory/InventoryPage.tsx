import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { EmptyStateCard, ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { getErrorMessage } from '../../services/apiClient';
import { productApi } from '../../services/vyaparApi';
import type { ProductResponse, StockLevelResponse } from '../../types/api';
import { formatDateTime, formatInr } from '../../utils/format';

type InventoryTab = 'all' | 'low' | 'out';

export function InventoryPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const filterParam = searchParams.get('filter');
  const initialTab: InventoryTab =
    filterParam === 'low' ? 'low' : filterParam === 'out' ? 'out' : 'all';

  const [tab, setTab] = useState<InventoryTab>(initialTab);
  const [searchQuery, setSearchQuery] = useState('');
  const [activeSearchTerm, setActiveSearchTerm] = useState('');
  const [requiresClarification, setRequiresClarification] = useState(false);

  const [products, setProducts] = useState<ProductResponse[]>([]);
  const [tabCounts, setTabCounts] = useState<{ all: number; low: number; out: number }>({
    all: 0,
    low: 0,
    out: 0,
  });
  const [currentPage, setCurrentPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalProducts, setTotalProducts] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [bannerSuccess, setBannerSuccess] = useState<string | null>(null);
  const loadRequestSeqRef = useRef(0);

  // Selected product details + edit + stock check + adjustment
  const [selectedProduct, setSelectedProduct] = useState<ProductResponse | null>(null);
  const [stockDetail, setStockDetail] = useState<StockLevelResponse | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [editingProduct, setEditingProduct] = useState(false);
  const [editSku, setEditSku] = useState('');
  const [editName, setEditName] = useState('');
  const [editCategory, setEditCategory] = useState('');
  const [editUnitLabel, setEditUnitLabel] = useState('');
  const [editPrice, setEditPrice] = useState('');
  const [editReorderLevel, setEditReorderLevel] = useState('');
  const [editAliases, setEditAliases] = useState('');
  const [savingEdit, setSavingEdit] = useState(false);
  const [editError, setEditError] = useState<string | null>(null);

  const [adjustDelta, setAdjustDelta] = useState('');
  const [adjustReason, setAdjustReason] = useState('');
  const [adjusting, setAdjusting] = useState(false);
  const [adjustError, setAdjustError] = useState<string | null>(null);

  // Create product form
  const [showCreateForm, setShowCreateForm] = useState(false);
  const [newSku, setNewSku] = useState('');
  const [newName, setNewName] = useState('');
  const [newCategory, setNewCategory] = useState('');
  const [newUnitLabel, setNewUnitLabel] = useState('pkt');
  const [newPrice, setNewPrice] = useState('');
  const [newStockQty, setNewStockQty] = useState('');
  const [newReorderLevel, setNewReorderLevel] = useState('5');
  const [newAliases, setNewAliases] = useState('');
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState<string | null>(null);

  const loadProducts = useCallback(async (mode: InventoryTab, query: string, targetPage = 0) => {
    const reqSeq = ++loadRequestSeqRef.current;
    setLoading(true);
    setError(null);
    try {
      const [lowRes, outRes] = await Promise.all([
        mode === 'low' ? Promise.resolve(null) : productApi.listLowStock().catch(() => null),
        mode === 'out' ? Promise.resolve(null) : productApi.outOfStock().catch(() => null),
      ]);

      if (query.trim().length > 0) {
        const res = await productApi.search(query.trim());
        if (reqSeq !== loadRequestSeqRef.current) return;
        const allMatches = Array.isArray(res.matches) ? res.matches : [];
        const filtered =
          mode === 'low'
            ? allMatches.filter((p) => p.lowStock || p.stockQty <= p.reorderLevel)
            : mode === 'out'
              ? allMatches.filter((p) => p.stockQty <= 0)
              : allMatches;

        setProducts(filtered);
        setTotalProducts(filtered.length);
        setTotalPages(1);
        setCurrentPage(0);
        setRequiresClarification(mode === 'all' ? res.requiresClarification : filtered.length > 1);
        setTabCounts((prev) => ({
          all: mode === 'all' ? allMatches.length : prev.all,
          low: Array.isArray(lowRes) ? lowRes.length : prev.low,
          out: Array.isArray(outRes) ? outRes.length : prev.out,
        }));
      } else if (mode === 'low') {
        const low = await productApi.listLowStock();
        if (reqSeq !== loadRequestSeqRef.current) return;
        const items = Array.isArray(low) ? low : [];
        setProducts(items);
        setTotalProducts(items.length);
        setTotalPages(1);
        setCurrentPage(0);
        setRequiresClarification(false);
        setTabCounts((prev) => ({
          all: prev.all,
          low: items.length,
          out: Array.isArray(outRes) ? outRes.length : items.filter((p) => p.stockQty <= 0).length,
        }));
      } else if (mode === 'out') {
        const out = await productApi.outOfStock();
        if (reqSeq !== loadRequestSeqRef.current) return;
        const items = Array.isArray(out) ? out : [];
        setProducts(items);
        setTotalProducts(items.length);
        setTotalPages(1);
        setCurrentPage(0);
        setRequiresClarification(false);
        setTabCounts((prev) => ({
          all: prev.all,
          low: Array.isArray(lowRes) ? lowRes.length : prev.low,
          out: items.length,
        }));
      } else {
        const pageRes = await productApi.list(targetPage, 50);
        if (reqSeq !== loadRequestSeqRef.current) return;
        const items = Array.isArray(pageRes.content) ? pageRes.content : [];
        const totalAll = typeof pageRes.totalElements === 'number' ? pageRes.totalElements : items.length;
        setProducts(items);
        setTotalProducts(totalAll);
        setTotalPages(Math.max(1, typeof pageRes.totalPages === 'number' ? pageRes.totalPages : 1));
        setCurrentPage(typeof pageRes.number === 'number' ? pageRes.number : targetPage);
        setRequiresClarification(false);
        setTabCounts({
          all: totalAll,
          low: Array.isArray(lowRes)
            ? lowRes.length
            : items.filter((p) => p.lowStock || p.stockQty <= p.reorderLevel).length,
          out: Array.isArray(outRes)
            ? outRes.length
            : items.filter((p) => p.stockQty <= 0).length,
        });
      }
    } catch (err) {
      if (reqSeq !== loadRequestSeqRef.current) return;
      setError(getErrorMessage(err));
    } finally {
      if (reqSeq === loadRequestSeqRef.current) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    void loadProducts(tab, activeSearchTerm, currentPage);
  }, [tab, activeSearchTerm, currentPage, loadProducts]);

  function handleTabChange(next: InventoryTab) {
    setProducts([]);
    setTab(next);
    setCurrentPage(0);
    if (next === 'low') {
      setSearchParams({ filter: 'low' });
    } else if (next === 'out') {
      setSearchParams({ filter: 'out' });
    } else {
      setSearchParams({});
    }
  }

  function handleSearchSubmit(e: FormEvent) {
    e.preventDefault();
    setCurrentPage(0);
    setActiveSearchTerm(searchQuery.trim());
  }

  function populateEditForm(product: ProductResponse) {
    setEditSku(product.sku);
    setEditName(product.name);
    setEditCategory(product.category ?? '');
    setEditUnitLabel(product.unitLabel);
    setEditPrice(String(product.unitPriceInr));
    setEditReorderLevel(String(product.reorderLevel));
    setEditAliases(product.aliases.join(', '));
    setEditError(null);
  }

  async function handleInspectProduct(product: ProductResponse) {
    setSelectedProduct(product);
    setStockDetail(null);
    setEditingProduct(false);
    setEditError(null);
    setAdjustError(null);
    setAdjustDelta('');
    setAdjustReason('');
    setDetailLoading(true);
    try {
      const [freshProduct, stock] = await Promise.all([
        productApi.getById(product.id),
        productApi.getStock(product.id),
      ]);
      setSelectedProduct(freshProduct);
      setStockDetail(stock);
      populateEditForm(freshProduct);
    } catch (err) {
      setAdjustError(getErrorMessage(err));
    } finally {
      setDetailLoading(false);
    }
  }

  async function handleUpdateProduct(e: FormEvent) {
    e.preventDefault();
    if (!selectedProduct) return;
    setEditError(null);
    setBannerSuccess(null);

    const price = Number(editPrice);
    const reorder = Number(editReorderLevel);
    if (!editSku.trim() || !editName.trim() || !editUnitLabel.trim()) {
      setEditError('SKU, product name, and unit label are required.');
      return;
    }
    if (Number.isNaN(price) || price < 0 || !Number.isInteger(reorder) || reorder < 0) {
      setEditError('Unit price and reorder level must be non-negative.');
      return;
    }

    setSavingEdit(true);
    try {
      const aliases = editAliases
        .split(',')
        .map((a) => a.trim())
        .filter(Boolean);
      const updated = await productApi.update(selectedProduct.id, {
        sku: editSku.trim(),
        name: editName.trim(),
        category: editCategory.trim() || undefined,
        unitLabel: editUnitLabel.trim(),
        unitPriceInr: price,
        reorderLevel: reorder,
        aliases,
      });
      setSelectedProduct(updated);
      setStockDetail({
        productId: updated.id,
        sku: updated.sku,
        name: updated.name,
        stockQty: updated.stockQty,
        reorderLevel: updated.reorderLevel,
        lowStock: updated.lowStock,
        unitLabel: updated.unitLabel,
      });
      setEditingProduct(false);
      setBannerSuccess(`Updated product ${updated.sku} — ${updated.name}.`);
      await loadProducts(tab, activeSearchTerm, currentPage);
    } catch (err) {
      setEditError(getErrorMessage(err));
    } finally {
      setSavingEdit(false);
    }
  }

  async function handleAdjustStock(e: FormEvent) {
    e.preventDefault();
    if (!selectedProduct) return;
    setAdjustError(null);
    setBannerSuccess(null);

    const delta = Number(adjustDelta);
    if (!Number.isInteger(delta) || delta === 0) {
      setAdjustError('Quantity delta must be a non-zero integer.');
      return;
    }
    if (!adjustReason.trim()) {
      setAdjustError('Adjustment reason is required.');
      return;
    }

    setAdjusting(true);
    try {
      const updated = await productApi.adjustStock(selectedProduct.id, {
        quantityDelta: delta,
        reason: adjustReason.trim(),
      });
      setSelectedProduct(updated);
      setStockDetail({
        productId: updated.id,
        sku: updated.sku,
        name: updated.name,
        stockQty: updated.stockQty,
        reorderLevel: updated.reorderLevel,
        lowStock: updated.lowStock,
        unitLabel: updated.unitLabel,
      });
      setAdjustDelta('');
      setAdjustReason('');
      setBannerSuccess(`Updated stock for ${updated.name} to ${updated.stockQty} ${updated.unitLabel}s.`);
      await loadProducts(tab, activeSearchTerm, currentPage);
    } catch (err) {
      setAdjustError(getErrorMessage(err));
    } finally {
      setAdjusting(false);
    }
  }

  async function handleCreateProduct(e: FormEvent) {
    e.preventDefault();
    setCreateError(null);
    setBannerSuccess(null);

    const price = Number(newPrice);
    const qty = Number(newStockQty);
    const reorder = Number(newReorderLevel);
    if (!newSku.trim() || !newName.trim() || !newUnitLabel.trim()) {
      setCreateError('SKU, product name, and unit label are required.');
      return;
    }
    if (Number.isNaN(price) || price < 0 || !Number.isInteger(qty) || qty < 0 || !Number.isInteger(reorder) || reorder < 0) {
      setCreateError('Price, stock quantity, and reorder level must be non-negative.');
      return;
    }

    setCreating(true);
    try {
      const aliases = newAliases
        .split(',')
        .map((a) => a.trim())
        .filter(Boolean);
      const created = await productApi.create({
        sku: newSku.trim(),
        name: newName.trim(),
        category: newCategory.trim() || undefined,
        unitLabel: newUnitLabel.trim(),
        unitPriceInr: price,
        stockQty: qty,
        reorderLevel: reorder,
        aliases,
      });
      setBannerSuccess(`Created product ${created.sku} — ${created.name}.`);
      setShowCreateForm(false);
      setNewSku('');
      setNewName('');
      setNewCategory('');
      setNewPrice('');
      setNewStockQty('');
      setNewAliases('');
      await loadProducts(tab, activeSearchTerm, currentPage);
    } catch (err) {
      setCreateError(getErrorMessage(err));
    } finally {
      setCreating(false);
    }
  }

  return (
    <AppShell subtitle="Inventory & Stock">
      <div className="px-4 py-4 flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h1 className="font-headline text-headline-lg-mobile text-light-on-surface">Stock &amp; Inventory</h1>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => setShowCreateForm((v) => !v)}
              className="inline-flex items-center gap-1.5 min-h-[44px] px-4 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-light-primary font-label text-label-lg hover:bg-light-surface-container-low transition-colors duration-state-change"
            >
              <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
                {showCreateForm ? 'close' : 'add'}
              </span>
              <span>{showCreateForm ? 'Close' : 'Add Item'}</span>
            </button>
            <Link
              to="/purchase-orders"
              className="inline-flex items-center gap-1.5 min-h-[44px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg hover:bg-light-primary-container transition-colors duration-state-change"
            >
              <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
                add_shopping_cart
              </span>
              <span>Reorder</span>
            </Link>
          </div>
        </div>

        {bannerSuccess ? <SuccessBanner message={bannerSuccess} /> : null}

        {/* Create Product Panel */}
        {showCreateForm ? (
          <form
            onSubmit={handleCreateProduct}
            className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3"
          >
            <h2 className="font-headline text-headline-md text-light-on-surface">Add Inventory Item</h2>
            {createError ? <ErrorBanner message={createError} /> : null}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">SKU</span>
                <input
                  type="text"
                  required
                  value={newSku}
                  onChange={(e) => setNewSku(e.target.value)}
                  placeholder="SKU-1201"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Product Name</span>
                <input
                  type="text"
                  required
                  value={newName}
                  onChange={(e) => setNewName(e.target.value)}
                  placeholder="Surf Excel 1kg"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Category</span>
                <input
                  type="text"
                  value={newCategory}
                  onChange={(e) => setNewCategory(e.target.value)}
                  placeholder="Home Care"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Unit Label</span>
                <input
                  type="text"
                  required
                  value={newUnitLabel}
                  onChange={(e) => setNewUnitLabel(e.target.value)}
                  placeholder="pkt / bag / kg"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Unit Price (₹)</span>
                <input
                  type="number"
                  step="0.01"
                  min="0"
                  required
                  value={newPrice}
                  onChange={(e) => setNewPrice(e.target.value)}
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Initial Stock</span>
                <input
                  type="number"
                  min="0"
                  required
                  value={newStockQty}
                  onChange={(e) => setNewStockQty(e.target.value)}
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Reorder Level</span>
                <input
                  type="number"
                  min="0"
                  required
                  value={newReorderLevel}
                  onChange={(e) => setNewReorderLevel(e.target.value)}
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Aliases (comma-separated)</span>
                <input
                  type="text"
                  value={newAliases}
                  onChange={(e) => setNewAliases(e.target.value)}
                  placeholder="detergent, surf"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
            </div>
            <button
              type="submit"
              disabled={creating}
              className="min-h-[48px] px-6 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
            >
              {creating ? 'Creating Product...' : 'Create Product'}
            </button>
          </form>
        ) : null}

        {/* Search Input with Leading Search Icon */}
        <form onSubmit={handleSearchSubmit} className="flex gap-2">
          <div className="relative flex-1 flex items-center">
            <span
              aria-hidden="true"
              className="material-symbols-outlined absolute left-3.5 text-light-outline text-[20px]"
            >
              search
            </span>
            <input
              type="search"
              aria-label="Search products or SKU"
              value={searchQuery}
              onChange={(e) => {
                setSearchQuery(e.target.value);
                if (!e.target.value.trim()) {
                  setCurrentPage(0);
                  setActiveSearchTerm('');
                }
              }}
              placeholder="Search products, SKU, or Hinglish alias (e.g. Maggi)..."
              className="w-full min-h-[48px] pl-11 pr-4 py-3 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface placeholder:text-light-outline focus:border-light-primary focus:ring-1 focus:ring-light-primary"
            />
          </div>
          <button
            type="submit"
            className="min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg"
          >
            Search
          </button>
        </form>

        {/* Segmented Filter Tabs */}
        <div className="flex items-center justify-between gap-2 flex-wrap">
          <div
            role="tablist"
            aria-label="Filter stock"
            className="inline-flex flex-wrap p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1"
          >
            <button
              type="button"
              role="tab"
              aria-selected={tab === 'all'}
              onClick={() => handleTabChange('all')}
              className={`min-h-[40px] px-4 py-2 rounded-full font-label text-label-lg inline-flex items-center gap-1.5 transition-colors duration-state-change ${
                tab === 'all'
                  ? 'bg-light-primary text-light-on-primary'
                  : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
              }`}
            >
              {`All Items (${tabCounts.all})`}
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={tab === 'low'}
              onClick={() => handleTabChange('low')}
              className={`min-h-[40px] px-4 py-2 rounded-full font-label text-label-lg inline-flex items-center gap-1.5 transition-colors duration-state-change ${
                tab === 'low'
                  ? 'bg-light-primary text-light-on-primary'
                  : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
              }`}
            >
              {`Low Stock (${tabCounts.low})`}
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={tab === 'out'}
              onClick={() => handleTabChange('out')}
              className={`min-h-[40px] px-4 py-2 rounded-full font-label text-label-lg inline-flex items-center gap-1.5 transition-colors duration-state-change ${
                tab === 'out'
                  ? 'bg-light-primary text-light-on-primary'
                  : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
              }`}
            >
              {`Out of Stock (${tabCounts.out})`}
            </button>
          </div>

          {activeSearchTerm ? (
            <button
              type="button"
              onClick={() => {
                setSearchQuery('');
                setCurrentPage(0);
                setActiveSearchTerm('');
              }}
              className="font-label text-label-sm text-light-primary underline min-h-[36px]"
            >
              Clear search (&quot;{activeSearchTerm}&quot;)
            </button>
          ) : null}
        </div>

        {requiresClarification && activeSearchTerm ? (
          <div className="rounded-lg bg-warning-container text-on-warning-container p-3.5 flex items-center justify-between gap-3">
            <span className="font-body text-body-md">
              Multiple variants match &quot;{activeSearchTerm}&quot;. Select a specific SKU below.
            </span>
            <Link
              to={`/voice/clarify?q=${encodeURIComponent(activeSearchTerm)}`}
              className="font-label text-label-lg underline shrink-0"
            >
              Clarify Flow
            </Link>
          </div>
        ) : null}

        {loading ? <LoadingCard message="Loading inventory..." /> : null}
        {error ? <ErrorBanner message={error} onRetry={() => loadProducts(tab, activeSearchTerm, currentPage)} /> : null}

        {!loading && !error && products.length === 0 ? (
          <EmptyStateCard
            icon="inventory_2"
            title="No products found"
            description={
              activeSearchTerm
                ? `No inventory items match "${activeSearchTerm}".`
                : 'No products in this view.'
            }
          />
        ) : null}

        {/* Product List & Detail Split on Desktop */}
        {!loading && !error && products.length > 0 ? (
          <div className="grid grid-cols-1 lg:grid-cols-[1fr_340px] gap-4 items-start">
            <section aria-label="Product list" className="flex flex-col gap-3">
              {products.map((product) => {
                const isSelected = selectedProduct?.id === product.id;
                return (
                  <button
                    key={product.id}
                    type="button"
                    onClick={() => void handleInspectProduct(product)}
                    className={`w-full text-left rounded-lg bg-light-surface-container-lowest p-4 flex items-center justify-between gap-3 transition-colors duration-state-change ${
                      isSelected
                        ? 'border-2 border-light-primary'
                        : 'border border-light-outline-variant hover:bg-light-surface-container-low'
                    }`}
                  >
                    <div className="flex flex-col gap-1 min-w-0">
                      <div className="flex items-center gap-2 flex-wrap">
                        <h2 className="font-title text-title-md text-light-on-surface">{product.name}</h2>
                        {product.stockQty <= 0 ? (
                          <StatusBadge tone="error" icon="error">
                            Out of Stock
                          </StatusBadge>
                        ) : product.lowStock ? (
                          <StatusBadge tone="warning" icon="warning">
                            Low Stock
                          </StatusBadge>
                        ) : null}
                      </div>
                      <span className="font-mono text-mono-sm text-light-outline">
                        {product.sku} • {product.stockQty} {product.unitLabel}s left (reorder ≤ {product.reorderLevel})
                      </span>
                    </div>
                    <div className="text-right shrink-0">
                      <p className="font-headline text-headline-md text-light-on-surface tabular-nums">
                        {formatInr(product.unitPriceInr)}
                      </p>
                      <span className="font-label text-label-sm text-light-on-surface-variant">
                        per {product.unitLabel}
                      </span>
                    </div>
                  </button>
                );
              })}

              {!activeSearchTerm && tab === 'all' && totalPages > 1 ? (
                <div className="flex items-center justify-between gap-2 pt-1">
                  <button
                    type="button"
                    disabled={currentPage <= 0 || loading}
                    onClick={() => setCurrentPage((p) => Math.max(0, p - 1))}
                    className="min-h-[40px] px-4 rounded-full bg-light-surface-container-lowest border border-light-outline-variant font-label text-label-sm disabled:opacity-50"
                  >
                    Previous
                  </button>
                  <span className="font-label text-label-sm text-light-on-surface-variant tabular-nums">
                    Page {currentPage + 1} of {totalPages} ({totalProducts} items)
                  </span>
                  <button
                    type="button"
                    disabled={currentPage + 1 >= totalPages || loading}
                    onClick={() => setCurrentPage((p) => p + 1)}
                    className="min-h-[40px] px-4 rounded-full bg-light-surface-container-lowest border border-light-outline-variant font-label text-label-sm disabled:opacity-50"
                  >
                    Next
                  </button>
                </div>
              ) : null}
            </section>

            {/* Product Details & Controlled Stock Adjustment Panel */}
            {selectedProduct ? (
              <aside
                aria-label="Selected product details"
                className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-4 sticky top-20"
              >
                <div className="flex items-start justify-between gap-2 pb-2 border-b border-light-outline-variant">
                  <div>
                    <span className="font-mono text-mono-sm text-light-outline">{selectedProduct.sku}</span>
                    <h3 className="font-headline text-headline-md text-light-on-surface">{selectedProduct.name}</h3>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => {
                        if (!editingProduct) {
                          populateEditForm(selectedProduct);
                        }
                        setEditingProduct((v) => !v);
                      }}
                      className="min-h-[36px] px-3 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm text-light-primary"
                    >
                      {editingProduct ? 'Cancel Edit' : 'Edit Product'}
                    </button>
                    <button
                      type="button"
                      aria-label="Close product details"
                      onClick={() => {
                        setSelectedProduct(null);
                        setEditingProduct(false);
                      }}
                      className="w-9 h-9 rounded-full bg-light-surface-container-low flex items-center justify-center"
                    >
                      <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
                        close
                      </span>
                    </button>
                  </div>
                </div>

                {detailLoading ? <LoadingCard message="Checking live stock..." /> : null}

                {editingProduct ? (
                  <form onSubmit={handleUpdateProduct} className="flex flex-col gap-3">
                    <h4 className="font-title text-title-md text-light-on-surface">Edit Product Details</h4>
                    {editError ? <ErrorBanner message={editError} /> : null}
                    <label className="flex flex-col gap-1">
                      <span className="font-label text-label-sm">Edit SKU</span>
                      <input
                        type="text"
                        required
                        value={editSku}
                        onChange={(e) => setEditSku(e.target.value)}
                        className="min-h-[44px] px-3 rounded-md border border-light-outline-variant"
                      />
                    </label>
                    <label className="flex flex-col gap-1">
                      <span className="font-label text-label-sm">Edit Product Name</span>
                      <input
                        type="text"
                        required
                        value={editName}
                        onChange={(e) => setEditName(e.target.value)}
                        className="min-h-[44px] px-3 rounded-md border border-light-outline-variant"
                      />
                    </label>
                    <label className="flex flex-col gap-1">
                      <span className="font-label text-label-sm">Edit Category</span>
                      <input
                        type="text"
                        value={editCategory}
                        onChange={(e) => setEditCategory(e.target.value)}
                        className="min-h-[44px] px-3 rounded-md border border-light-outline-variant"
                      />
                    </label>
                    <div className="grid grid-cols-2 gap-2">
                      <label className="flex flex-col gap-1">
                        <span className="font-label text-label-sm">Edit Unit Label</span>
                        <input
                          type="text"
                          required
                          value={editUnitLabel}
                          onChange={(e) => setEditUnitLabel(e.target.value)}
                          className="min-h-[44px] px-3 rounded-md border border-light-outline-variant"
                        />
                      </label>
                      <label className="flex flex-col gap-1">
                        <span className="font-label text-label-sm">Edit Unit Price (₹)</span>
                        <input
                          type="number"
                          step="0.01"
                          min="0"
                          required
                          value={editPrice}
                          onChange={(e) => setEditPrice(e.target.value)}
                          className="min-h-[44px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                        />
                      </label>
                    </div>
                    <label className="flex flex-col gap-1">
                      <span className="font-label text-label-sm">Edit Reorder Level</span>
                      <input
                        type="number"
                        min="0"
                        required
                        value={editReorderLevel}
                        onChange={(e) => setEditReorderLevel(e.target.value)}
                        className="min-h-[44px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                      />
                    </label>
                    <label className="flex flex-col gap-1">
                      <span className="font-label text-label-sm">Edit Aliases (comma-separated)</span>
                      <input
                        type="text"
                        value={editAliases}
                        onChange={(e) => setEditAliases(e.target.value)}
                        className="min-h-[44px] px-3 rounded-md border border-light-outline-variant"
                      />
                    </label>
                    <p className="font-label text-label-sm text-light-on-surface-variant">
                      Current Stock: {selectedProduct.stockQty} {selectedProduct.unitLabel}s (use Adjust Stock below to change quantity)
                    </p>
                    <button
                      type="submit"
                      disabled={savingEdit}
                      className="min-h-[46px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
                    >
                      {savingEdit ? 'Saving Changes...' : 'Save Product Changes'}
                    </button>
                  </form>
                ) : (
                  <dl className="flex flex-col gap-2 text-body-md">
                    <div className="flex justify-between">
                      <dt className="text-light-on-surface-variant">Category</dt>
                      <dd className="font-label">{selectedProduct.category ?? 'General'}</dd>
                    </div>
                    <div className="flex justify-between">
                      <dt className="text-light-on-surface-variant">Unit Price</dt>
                      <dd className="font-label tabular-nums">{formatInr(selectedProduct.unitPriceInr)}</dd>
                    </div>
                    <div className="flex justify-between">
                      <dt className="text-light-on-surface-variant">Live Stock</dt>
                      <dd className="font-title text-title-md text-light-primary tabular-nums">
                        {(stockDetail?.stockQty ?? selectedProduct.stockQty)} {selectedProduct.unitLabel}s
                      </dd>
                    </div>
                    <div className="flex justify-between">
                      <dt className="text-light-on-surface-variant">Reorder Level</dt>
                      <dd className="font-label tabular-nums">{selectedProduct.reorderLevel}</dd>
                    </div>
                    <div className="flex justify-between">
                      <dt className="text-light-on-surface-variant">Updated</dt>
                      <dd className="font-label text-label-sm">{formatDateTime(selectedProduct.updatedAt)}</dd>
                    </div>
                    {selectedProduct.aliases.length > 0 ? (
                      <div className="flex flex-col gap-1 pt-1">
                        <dt className="text-light-on-surface-variant">Aliases</dt>
                        <dd className="flex flex-wrap gap-1">
                          {selectedProduct.aliases.map((alias) => (
                            <StatusBadge key={alias} tone="neutral">
                              {alias}
                            </StatusBadge>
                          ))}
                        </dd>
                      </div>
                    ) : null}
                  </dl>
                )}

                <form onSubmit={handleAdjustStock} className="flex flex-col gap-3 pt-2 border-t border-light-outline-variant">
                  <h4 className="font-title text-title-md text-light-on-surface">Adjust Stock</h4>
                  {adjustError ? <ErrorBanner message={adjustError} /> : null}
                  <label className="flex flex-col gap-1">
                    <span className="font-label text-label-sm">Quantity Delta (+/-)</span>
                    <input
                      type="number"
                      required
                      value={adjustDelta}
                      onChange={(e) => setAdjustDelta(e.target.value)}
                      placeholder="e.g. 10 or -2"
                      className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                    />
                  </label>
                  <label className="flex flex-col gap-1">
                    <span className="font-label text-label-sm">Reason</span>
                    <input
                      type="text"
                      required
                      value={adjustReason}
                      onChange={(e) => setAdjustReason(e.target.value)}
                      placeholder="Restock received / damaged packet"
                      className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                    />
                  </label>
                  <button
                    type="submit"
                    disabled={adjusting}
                    className="min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
                  >
                    {adjusting ? 'Updating Stock...' : 'Apply Stock Adjustment'}
                  </button>
                </form>
              </aside>
            ) : null}
          </div>
        ) : null}
      </div>
    </AppShell>
  );
}
