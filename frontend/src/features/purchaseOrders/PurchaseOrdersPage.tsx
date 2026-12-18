import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { useStore } from '../../app/StoreContext';
import { EmptyStateCard, ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { FlowHeader } from '../../components/layout/FlowHeader';
import { ApiClientError, getErrorMessage } from '../../services/apiClient';
import { productApi, purchaseOrderApi, supplierApi } from '../../services/vyaparApi';
import type {
  ProductResponse,
  PurchaseOrderItemRequest,
  PurchaseOrderResponse,
  SupplierResponse,
} from '../../types/api';
import { formatDateTime, formatInr, parseOptionalTenDigitPhone } from '../../utils/format';

interface PoDraftLine {
  productId: string;
  quantity: number;
  estimatedUnitCostInr: string;
}

const STATUS_BADGE_TONE: Record<string, 'neutral' | 'warning' | 'success' | 'error' | 'primary'> = {
  DRAFT: 'neutral',
  PENDING_APPROVAL: 'warning',
  CONFIRMED: 'primary',
  APPROVED: 'success',
  REJECTED: 'error',
  CANCELLED: 'neutral',
};

export function PurchaseOrdersPage() {
  const { store, refreshPendingApprovals } = useStore();

  const [orders, setOrders] = useState<PurchaseOrderResponse[]>([]);
  const [suppliers, setSuppliers] = useState<SupplierResponse[]>([]);
  const [products, setProducts] = useState<ProductResponse[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('ALL');

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [bannerSuccess, setBannerSuccess] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  // Create / Edit Draft Form
  const [showForm, setShowForm] = useState(false);
  const [editingPoId, setEditingPoId] = useState<string | null>(null);
  const [supplierId, setSupplierId] = useState('');
  const [notes, setNotes] = useState('');
  const [lines, setLines] = useState<PoDraftLine[]>([]);
  const [savingDraft, setSavingDraft] = useState(false);
  const [busyPoId, setBusyPoId] = useState<string | null>(null);
  const busyPoRef = useRef<Set<string>>(new Set());
  const latestLoadSeqRef = useRef(0);

  // Add Supplier Form
  const [showSupplierForm, setShowSupplierForm] = useState(false);
  const [supName, setSupName] = useState('');
  const [supContactName, setSupContactName] = useState('');
  const [supPhone, setSupPhone] = useState('');
  const [supGstin, setSupGstin] = useState('');
  const [supAddress, setSupAddress] = useState('');
  const [savingSupplier, setSavingSupplier] = useState(false);
  const [supplierError, setSupplierError] = useState<string | null>(null);

  const loadData = useCallback(async () => {
    const reqSeq = ++latestLoadSeqRef.current;
    setLoading(true);
    setError(null);
    try {
      const [poPage, supplierList, productPage] = await Promise.all([
        purchaseOrderApi.list(statusFilter === 'ALL' ? undefined : statusFilter, 0, 50),
        supplierApi.list(),
        productApi.list(0, 100),
      ]);
      if (reqSeq === latestLoadSeqRef.current) {
        setOrders(poPage.content);
        setSuppliers(supplierList);
        setProducts(productPage.content);
      }
    } catch (err) {
      if (reqSeq === latestLoadSeqRef.current) {
        setError(getErrorMessage(err));
      }
    } finally {
      if (reqSeq === latestLoadSeqRef.current) {
        setLoading(false);
      }
    }
  }, [statusFilter]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  function openNewDraft() {
    const defaultSupplier = suppliers[0]?.id ?? '';
    const defaultProduct = products[0];
    setEditingPoId(null);
    setSupplierId(defaultSupplier);
    setNotes('');
    setLines(
      defaultProduct
        ? [{ productId: defaultProduct.id, quantity: 10, estimatedUnitCostInr: String(defaultProduct.unitPriceInr) }]
        : []
    );
    setActionError(null);
    setShowForm(true);
  }

  function openEditDraft(po: PurchaseOrderResponse) {
    setEditingPoId(po.id);
    setSupplierId(po.supplierId ?? suppliers[0]?.id ?? '');
    setNotes(po.sourceTranscript ?? '');
    setLines(
      po.items.map((item) => ({
        productId: item.productId ?? products[0]?.id ?? '',
        quantity: item.quantity,
        estimatedUnitCostInr: String(item.estimatedUnitCostInr),
      }))
    );
    setActionError(null);
    setShowForm(true);
  }

  function addLine() {
    const prod = products[0];
    if (!prod) return;
    setLines((prev) => [
      ...prev,
      { productId: prod.id, quantity: 5, estimatedUnitCostInr: String(prod.unitPriceInr) },
    ]);
  }

  async function handleCreateSupplier(e: FormEvent) {
    e.preventDefault();
    setSupplierError(null);
    setBannerSuccess(null);

    if (!supName.trim()) {
      setSupplierError('Supplier name is required.');
      return;
    }
    const phoneCheck = parseOptionalTenDigitPhone(supPhone);
    if (!phoneCheck.valid) {
      setSupplierError(phoneCheck.error);
      return;
    }

    setSavingSupplier(true);
    try {
      const created = await supplierApi.create({
        name: supName.trim(),
        contactName: supContactName.trim() || undefined,
        phone: phoneCheck.phone,
        gstin: supGstin.trim() || undefined,
        address: supAddress.trim() || undefined,
      });
      const updatedSuppliers = await supplierApi.list().catch(() => null);
      if (Array.isArray(updatedSuppliers)) {
        setSuppliers(updatedSuppliers);
      } else {
        setSuppliers((prev) => [...prev, created].sort((a, b) => a.name.localeCompare(b.name)));
      }
      setSupplierId(created.id);
      setShowSupplierForm(false);
      setSupName('');
      setSupContactName('');
      setSupPhone('');
      setSupGstin('');
      setSupAddress('');
      setBannerSuccess(`Added supplier ${created.name}.`);
    } catch (err) {
      setSupplierError(getErrorMessage(err));
    } finally {
      setSavingSupplier(false);
    }
  }

  async function handleSaveDraft(e: FormEvent) {
    e.preventDefault();
    setActionError(null);
    setBannerSuccess(null);

    if (!supplierId || lines.length === 0) {
      setActionError('Select a supplier and at least one product line.');
      return;
    }

    const mappedItems: PurchaseOrderItemRequest[] = [];
    for (const line of lines) {
      const cost = Number(line.estimatedUnitCostInr);
      if (!line.productId || line.quantity < 1 || Number.isNaN(cost) || cost <= 0) {
        setActionError('Each PO line requires a valid product, quantity >= 1, and positive unit cost.');
        return;
      }
      mappedItems.push({
        productId: line.productId,
        quantity: line.quantity,
        estimatedUnitCostInr: cost,
      });
    }

    setSavingDraft(true);
    try {
      const payload = {
        supplierId,
        sourceTranscript: notes.trim() || undefined,
        items: mappedItems,
      };
      const saved = editingPoId
        ? await purchaseOrderApi.update(editingPoId, payload)
        : await purchaseOrderApi.create(payload);

      setBannerSuccess(`${saved.poNumber} saved as DRAFT (Est. ${formatInr(saved.estimatedTotalInr)}).`);
      setShowForm(false);
      setEditingPoId(null);
      await loadData();
    } catch (err) {
      setActionError(getErrorMessage(err));
    } finally {
      setSavingDraft(false);
    }
  }

  async function handleSubmitOrder(poId: string) {
    if (busyPoRef.current.has(poId)) {
      return;
    }
    busyPoRef.current.add(poId);
    setActionError(null);
    setBannerSuccess(null);
    setBusyPoId(poId);
    try {
      const updated = await purchaseOrderApi.submit(poId);
      if (updated.status === 'PENDING_APPROVAL') {
        setBannerSuccess(
          `${updated.poNumber} (${formatInr(updated.estimatedTotalInr)}) exceeds limit — submitted to Approval Center as PENDING_APPROVAL.`
        );
      } else {
        setBannerSuccess(`${updated.poNumber} submitted with status ${updated.status}.`);
      }
      await Promise.all([loadData(), refreshPendingApprovals()]);
    } catch (err) {
      if (err instanceof ApiClientError && err.status === 409) {
        await Promise.all([loadData(), refreshPendingApprovals()]);
      }
      setActionError(getErrorMessage(err));
    } finally {
      busyPoRef.current.delete(poId);
      setBusyPoId(null);
    }
  }

  async function handleCancelOrder(poId: string) {
    if (busyPoRef.current.has(poId)) {
      return;
    }
    busyPoRef.current.add(poId);
    setActionError(null);
    setBannerSuccess(null);
    setBusyPoId(poId);
    try {
      const updated = await purchaseOrderApi.cancel(poId);
      setBannerSuccess(`${updated.poNumber} marked CANCELLED.`);
      await Promise.all([loadData(), refreshPendingApprovals()]);
    } catch (err) {
      if (err instanceof ApiClientError && err.status === 409) {
        await Promise.all([loadData(), refreshPendingApprovals()]);
      }
      setActionError(getErrorMessage(err));
    } finally {
      busyPoRef.current.delete(poId);
      setBusyPoId(null);
    }
  }

  const draftEstimatedTotal = lines.reduce(
    (sum, l) => sum + (Number(l.estimatedUnitCostInr) || 0) * Math.max(0, l.quantity),
    0
  );
  const approvalThreshold = store?.poApprovalLimitInr ?? 10000;

  const draftFormElement = showForm ? (
    <form
      onSubmit={handleSaveDraft}
      className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-4"
    >
      <div className="flex items-center justify-between gap-2">
        <h2 className="font-headline text-headline-md text-light-on-surface">
          {editingPoId ? 'Edit Draft Purchase Order' : 'New Purchase Order Draft'}
        </h2>
        <button
          type="button"
          onClick={() => {
            setShowForm(false);
            setEditingPoId(null);
          }}
          className="min-h-[36px] px-3 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm"
        >
          Close
        </button>
      </div>

      <div className="flex flex-col gap-1">
        <div className="flex items-center justify-between gap-2">
          <span className="font-label text-label-sm">Supplier</span>
          <button
            type="button"
            onClick={() => {
              setSupplierError(null);
              setShowSupplierForm(true);
            }}
            className="font-label text-label-sm text-light-primary underline"
          >
            + New Supplier
          </button>
        </div>
        <select
          aria-label="Supplier"
          value={supplierId}
          onChange={(e) => setSupplierId(e.target.value)}
          className="min-h-[48px] px-3 rounded-md border border-light-outline-variant bg-light-surface-container-lowest"
        >
          {suppliers.map((s) => (
            <option key={s.id} value={s.id}>
              {s.name} {s.contactName ? `(${s.contactName})` : ''}
            </option>
          ))}
        </select>
      </div>

      <div className="flex flex-col gap-3">
        {lines.map((line, index) => (
          <div key={index} className="grid grid-cols-[1fr_80px_100px_auto] gap-2 items-end">
            <label className="flex flex-col gap-1">
              <span className="font-label text-label-sm">Product</span>
              <select
                value={line.productId}
                onChange={(e) => {
                  const chosen = products.find((p) => p.id === e.target.value);
                  setLines((prev) =>
                    prev.map((l, i) =>
                      i === index
                        ? {
                            ...l,
                            productId: e.target.value,
                            estimatedUnitCostInr: chosen ? String(chosen.unitPriceInr) : l.estimatedUnitCostInr,
                          }
                        : l
                    )
                  );
                }}
                className="min-h-[48px] px-3 rounded-md border border-light-outline-variant bg-light-surface-container-lowest"
              >
                {products.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.name}
                  </option>
                ))}
              </select>
            </label>
            <label className="flex flex-col gap-1">
              <span className="font-label text-label-sm">Qty</span>
              <input
                type="number"
                min={1}
                value={line.quantity}
                onChange={(e) =>
                  setLines((prev) =>
                    prev.map((l, i) =>
                      i === index ? { ...l, quantity: Math.max(1, Number(e.target.value) || 1) } : l
                    )
                  )
                }
                className="min-h-[48px] px-2 rounded-md border border-light-outline-variant text-center tabular-nums"
              />
            </label>
            <label className="flex flex-col gap-1">
              <span className="font-label text-label-sm">Cost (₹)</span>
              <input
                type="number"
                step="0.01"
                min="0.01"
                value={line.estimatedUnitCostInr}
                onChange={(e) =>
                  setLines((prev) =>
                    prev.map((l, i) => (i === index ? { ...l, estimatedUnitCostInr: e.target.value } : l))
                  )
                }
                className="min-h-[48px] px-2 rounded-md border border-light-outline-variant text-right tabular-nums"
              />
            </label>
            {lines.length > 1 ? (
              <button
                type="button"
                onClick={() => setLines((prev) => prev.filter((_, i) => i !== index))}
                className="w-11 h-11 rounded-full bg-light-surface-container-low text-light-error flex items-center justify-center"
              >
                <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                  delete
                </span>
              </button>
            ) : (
              <span />
            )}
          </div>
        ))}
        <div>
          <button
            type="button"
            onClick={addLine}
            className="min-h-[40px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm"
          >
            + Add Item
          </button>
        </div>
      </div>

      <label className="flex flex-col gap-1">
        <span className="font-label text-label-sm">Notes</span>
        <input
          type="text"
          value={notes}
          onChange={(e) => setNotes(e.target.value)}
          placeholder="Optional supplier / stock note"
          className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
        />
      </label>

      <div className="flex items-center justify-between pt-2 border-t border-light-outline-variant">
        <span className="font-body text-body-md text-light-on-surface-variant">
          Estimated Total {draftEstimatedTotal > approvalThreshold ? '(Requires Owner Approval)' : '(Within Limit)'}
        </span>
        <span className="font-headline text-headline-md text-light-primary tabular-nums">
          {formatInr(draftEstimatedTotal)}
        </span>
      </div>

      <button
        type="submit"
        disabled={savingDraft}
        className="min-h-[48px] px-6 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
      >
        {savingDraft ? 'Saving Draft...' : editingPoId ? 'Update Draft PO' : 'Create Draft PO'}
      </button>
    </form>
  ) : null;

  return (
    <AppShell
      showBottomNav={false}
      customHeader={
        <FlowHeader
          title="Purchase Orders"
          backTo="/"
          backLabel="Back to Home Dashboard"
          rightSlot={
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => {
                  setSupplierError(null);
                  setShowSupplierForm((v) => !v);
                }}
                className="min-h-[40px] px-3.5 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-light-primary font-label text-label-sm"
              >
                {showSupplierForm ? 'Close Supplier' : '+ Add Supplier'}
              </button>
              <button
                type="button"
                onClick={() => (showForm ? setShowForm(false) : openNewDraft())}
                className="min-h-[40px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-sm"
              >
                {showForm ? 'Close' : '+ New Draft'}
              </button>
            </div>
          }
        />
      }
    >
      <div className="px-4 py-4 flex flex-col gap-4">
        <div className="rounded-lg bg-light-surface-container-low border border-light-outline-variant p-3.5 flex items-center justify-between gap-2">
          <span className="font-body text-body-md text-light-on-surface-variant">
            Orders above <strong>{formatInr(approvalThreshold)}</strong> require owner approval in Approval Center.
          </span>
          <Link to="/approvals" className="font-label text-label-sm text-light-primary underline shrink-0">
            Approvals
          </Link>
        </div>

        {bannerSuccess ? <SuccessBanner message={bannerSuccess} /> : null}
        {actionError ? <ErrorBanner message={actionError} /> : null}

        {/* Add Supplier Panel */}
        {showSupplierForm ? (
          <form
            onSubmit={handleCreateSupplier}
            className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3"
          >
            <h2 className="font-headline text-headline-md text-light-on-surface">Add New Supplier</h2>
            {supplierError ? <ErrorBanner message={supplierError} /> : null}
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Supplier Name</span>
                <input
                  type="text"
                  required
                  maxLength={160}
                  value={supName}
                  onChange={(e) => setSupName(e.target.value)}
                  placeholder="Shree Ganesh Traders"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Contact Person</span>
                <input
                  type="text"
                  maxLength={120}
                  value={supContactName}
                  onChange={(e) => setSupContactName(e.target.value)}
                  placeholder="Manoj Agarwal"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <div className="flex flex-col gap-1">
                <label className="flex flex-col gap-1">
                  <span className="font-label text-label-sm">Supplier Phone</span>
                  <input
                    type="tel"
                    inputMode="numeric"
                    maxLength={10}
                    value={supPhone}
                    onChange={(e) => setSupPhone(e.target.value)}
                    placeholder="9899012345"
                    className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                  />
                </label>
                <span className="font-body text-body-sm text-light-on-surface-variant">
                  10 digits only (no +91 or prefix)
                </span>
              </div>
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">GSTIN</span>
                <input
                  type="text"
                  maxLength={20}
                  value={supGstin}
                  onChange={(e) => setSupGstin(e.target.value)}
                  placeholder="07AABCS1234F1Z5"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
              <label className="flex flex-col gap-1 sm:col-span-2">
                <span className="font-label text-label-sm">Address</span>
                <input
                  type="text"
                  maxLength={255}
                  value={supAddress}
                  onChange={(e) => setSupAddress(e.target.value)}
                  placeholder="Naya Bazar, Delhi"
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                />
              </label>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="submit"
                disabled={savingSupplier}
                className="min-h-[48px] px-6 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
              >
                {savingSupplier ? 'Saving Supplier...' : 'Save Supplier'}
              </button>
              <button
                type="button"
                onClick={() => setShowSupplierForm(false)}
                className="min-h-[44px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm"
              >
                Cancel
              </button>
            </div>
          </form>
        ) : null}

        {/* Create Draft Form at Top (Edit renders inline below clicked PO) */}
        {showForm && !editingPoId ? draftFormElement : null}

        {/* Status Filter Tabs */}
        <div className="flex flex-wrap gap-2">
          {['ALL', 'DRAFT', 'PENDING_APPROVAL', 'CONFIRMED', 'APPROVED', 'REJECTED', 'CANCELLED'].map((st) => (
            <button
              key={st}
              type="button"
              onClick={() => setStatusFilter(st)}
              className={`min-h-[38px] px-3.5 rounded-full font-label text-label-sm border transition-colors duration-state-change ${
                statusFilter === st
                  ? 'bg-light-primary text-light-on-primary border-light-primary'
                  : 'bg-light-surface-container-lowest text-light-on-surface-variant border-light-outline-variant'
              }`}
            >
              {st}
            </button>
          ))}
        </div>

        {loading ? <LoadingCard message="Loading purchase orders..." /> : null}
        {error ? <ErrorBanner message={error} onRetry={loadData} /> : null}

        {!loading && !error && orders.length === 0 ? (
          <EmptyStateCard
            icon="local_shipping"
            title="No purchase orders"
            description="Create a new draft purchase order for your suppliers."
            action={
              <button
                type="button"
                onClick={openNewDraft}
                className="min-h-[44px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg"
              >
                Create Draft PO
              </button>
            }
          />
        ) : null}

        {!loading && !error && orders.length > 0 ? (
          <div className="flex flex-col gap-3">
            {orders.map((po) => {
              const isBusy = busyPoId === po.id;
              const isEditingThisPo = showForm && editingPoId === po.id;
              return (
                <div key={po.id} className="flex flex-col gap-2">
                  <article className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3">
                    <header className="flex items-start justify-between gap-2">
                      <div>
                        <span className="font-mono text-mono-sm text-light-outline">{po.poNumber}</span>
                        <h2 className="font-title text-title-md text-light-on-surface">{po.supplierName}</h2>
                        <span className="font-label text-label-sm text-light-on-surface-variant">
                          {po.items.length} {po.items.length === 1 ? 'item' : 'items'} • {formatDateTime(po.createdAt)}
                        </span>
                      </div>
                      <StatusBadge tone={STATUS_BADGE_TONE[po.status] ?? 'neutral'}>{po.status}</StatusBadge>
                    </header>

                    <p className="font-body text-body-md text-light-on-surface-variant">
                      {po.items.map((i) => `${i.productName} (${i.quantity} × ${formatInr(i.estimatedUnitCostInr)})`).join(', ')}
                    </p>

                    {po.rejectionReason ? (
                      <p className="font-body text-body-md text-light-error">Rejection reason: {po.rejectionReason}</p>
                    ) : null}
                    {po.approvedBy ? (
                      <p className="font-label text-label-sm text-success">
                        Approved by {po.approvedBy} ({formatDateTime(po.approvedAt)})
                      </p>
                    ) : null}

                    <div className="flex items-center justify-between pt-2 border-t border-light-outline-variant">
                      <span className="font-body text-body-md text-light-on-surface-variant">Estimated Total</span>
                      <span className="font-headline text-headline-md text-light-on-surface tabular-nums">
                        {formatInr(po.estimatedTotalInr)}
                      </span>
                    </div>

                    <footer className="flex flex-wrap gap-2">
                      {po.status === 'DRAFT' ? (
                        <>
                          <button
                            type="button"
                            disabled={isBusy}
                            onClick={() => void handleSubmitOrder(po.id)}
                            className="flex-1 min-h-[44px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
                          >
                            {isBusy ? 'Submitting...' : 'Submit Order'}
                          </button>
                          <button
                            type="button"
                            disabled={isBusy}
                            onClick={() => openEditDraft(po)}
                            className="min-h-[44px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-lg"
                          >
                            Edit Draft
                          </button>
                          <button
                            type="button"
                            disabled={isBusy}
                            onClick={() => void handleCancelOrder(po.id)}
                            className="min-h-[44px] px-4 rounded-full bg-light-surface-container-low text-light-error border border-light-outline-variant font-label text-label-lg"
                          >
                            Cancel
                          </button>
                        </>
                      ) : null}

                      {po.status === 'PENDING_APPROVAL' ? (
                        <>
                          <Link
                            to="/approvals"
                            className="flex-1 min-h-[44px] px-4 rounded-full bg-light-secondary text-light-on-secondary inline-flex items-center justify-center font-label text-label-lg"
                          >
                            Review in Approval Center
                          </Link>
                          <button
                            type="button"
                            disabled={isBusy}
                            onClick={() => void handleCancelOrder(po.id)}
                            className="min-h-[44px] px-4 rounded-full bg-light-surface-container-low text-light-error border border-light-outline-variant font-label text-label-lg"
                          >
                            Cancel
                          </button>
                        </>
                      ) : null}
                    </footer>
                  </article>
                  {isEditingThisPo ? draftFormElement : null}
                </div>
              );
            })}
          </div>
        ) : null}
      </div>
    </AppShell>
  );
}
