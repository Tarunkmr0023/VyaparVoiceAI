import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useStore } from '../../app/StoreContext';
import { EmptyStateCard, ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { ApiClientError, getErrorMessage } from '../../services/apiClient';
import { productApi, salesApi, udhaarApi } from '../../services/vyaparApi';
import type {
  CancelSaleResponse,
  CustomerResponse,
  ProductResponse,
  ProposedTransaction,
  SaleResponse,
  SaleSummaryResponse,
} from '../../types/api';
import { createIdempotencyKey, formatDateTime, formatInr, getLocalTodayIsoRange } from '../../utils/format';

interface DraftLine {
  productId: string;
  quantity: number;
}

export function SalesPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { refreshPendingApprovals } = useStore();

  const [sales, setSales] = useState<SaleResponse[]>([]);
  const [summary, setSummary] = useState<SaleSummaryResponse | null>(null);
  const [products, setProducts] = useState<ProductResponse[]>([]);
  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [salesScope, setSalesScope] = useState<'TODAY' | 'TOTAL'>('TODAY');
  const [paymentFilter, setPaymentFilter] = useState<string>('ALL');

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [selectedSale, setSelectedSale] = useState<SaleResponse | null>(null);

  // New Sale Entry state with stable Idempotency-Key per logical submission
  const [showNewForm, setShowNewForm] = useState(searchParams.get('new') === '1');
  const [lines, setLines] = useState<DraftLine[]>([{ productId: '', quantity: 1 }]);
  const [paymentMode, setPaymentMode] = useState<'CASH' | 'UPI' | 'UDHAAR'>('UPI');
  const [customerId, setCustomerId] = useState('');
  const [customerLabel, setCustomerLabel] = useState('Walk-in Customer');
  const [idempotencyKey, setIdempotencyKey] = useState(() => createIdempotencyKey('sale'));

  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [submitOutcome, setSubmitOutcome] = useState<SaleResponse | null>(null);

  // Sale Cancellation / Reversal state with stable idempotency key & concurrency guard
  const [cancelTarget, setCancelTarget] = useState<SaleResponse | null>(null);
  const [cancelReason, setCancelReason] = useState('');
  const [cancelIdempotencyKey, setCancelIdempotencyKey] = useState(() => createIdempotencyKey('sale-cancel'));
  const [cancellingSale, setCancellingSale] = useState(false);
  const [cancelError, setCancelError] = useState<string | null>(null);
  const [cancelOutcome, setCancelOutcome] = useState<CancelSaleResponse | null>(null);
  const submitInFlightRef = useRef(false);
  const cancelInFlightRef = useRef(false);

  const loadSalesData = useCallback(async () => {
    setLoading(true);
    setError(null);
    const todayRange = salesScope === 'TODAY' ? getLocalTodayIsoRange() : null;
    try {
      const [salesPage, summaryRes, productPage, customerPage] = await Promise.all([
        salesApi.list({
          paymentMode: paymentFilter === 'ALL' ? undefined : paymentFilter,
          from: todayRange?.from,
          to: todayRange?.to,
          page: 0,
          size: 50,
        }),
        salesApi
          .summary(
            todayRange
              ? { scope: 'TODAY', from: todayRange.from, to: todayRange.to, tz: todayRange.timeZone }
              : { scope: 'TOTAL' }
          )
          .catch(() => null),
        productApi.list(0, 100),
        udhaarApi.listCustomers(0, 100),
      ]);
      setSales(salesPage.content);
      setSummary(summaryRes);
      setProducts(productPage.content);
      setCustomers(customerPage.content);
      setLines((prev) =>
        prev.map((line) =>
          line.productId || productPage.content.length === 0
            ? line
            : { ...line, productId: productPage.content[0].id }
        )
      );
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [paymentFilter, salesScope]);

  useEffect(() => {
    void loadSalesData();
  }, [loadSalesData]);

  function resetLogicalKey() {
    setIdempotencyKey(createIdempotencyKey('sale'));
    setSubmitOutcome(null);
    setSubmitError(null);
  }

  function updateLine(index: number, patch: Partial<DraftLine>) {
    setLines((prev) => prev.map((l, i) => (i === index ? { ...l, ...patch } : l)));
    resetLogicalKey();
  }

  function addLine() {
    const defaultProduct = products[0]?.id ?? '';
    setLines((prev) => [...prev, { productId: defaultProduct, quantity: 1 }]);
    resetLogicalKey();
  }

  function removeLine(index: number) {
    setLines((prev) => prev.filter((_, i) => i !== index));
    resetLogicalKey();
  }

  const productById = new Map(products.map((p) => [p.id, p]));
  const previewTotal = lines.reduce((sum, l) => {
    const prod = productById.get(l.productId);
    return sum + (prod ? prod.unitPriceInr * Math.max(0, l.quantity) : 0);
  }, 0);

  async function handleSubmitSale(e: FormEvent) {
    e.preventDefault();
    if (submitInFlightRef.current || submitting) {
      return;
    }
    setSubmitError(null);

    if (lines.length === 0 || lines.some((l) => !l.productId || l.quantity < 1)) {
      setSubmitError('Select at least one valid product with quantity >= 1.');
      return;
    }
    if (paymentMode === 'UDHAAR' && !customerId) {
      setSubmitError('Select a customer account for Udhaar credit sales.');
      return;
    }

    submitInFlightRef.current = true;
    setSubmitting(true);
    try {
      // Preserves exact idempotencyKey across retries of this same logical submission
      const created = await salesApi.create(
        {
          customerId: customerId || undefined,
          customerLabel: customerId ? undefined : customerLabel.trim() || 'Walk-in Customer',
          paymentMode,
          channel: 'QUICK_BILL',
          items: lines.map((l) => ({ productId: l.productId, quantity: l.quantity })),
        },
        idempotencyKey
      );
      setSubmitOutcome(created);
      setShowNewForm(false);
      setLines([{ productId: products[0]?.id ?? '', quantity: 1 }]);
      setPaymentMode('UPI');
      setCustomerId('');
      setCustomerLabel('Walk-in Customer');
      // Generate a fresh key only after this logical submission succeeded so next sale is distinct
      setIdempotencyKey(createIdempotencyKey('sale'));
      await Promise.all([loadSalesData(), refreshPendingApprovals()]);
    } catch (err) {
      // Do NOT rotate idempotencyKey on failure so retry reuses the same key
      setSubmitError(getErrorMessage(err));
    } finally {
      submitInFlightRef.current = false;
      setSubmitting(false);
    }
  }

  function handleReviewInConfirmation() {
    if (lines.length === 0 || lines.some((l) => !l.productId || l.quantity < 1)) {
      setSubmitError('Select at least one valid product with quantity >= 1.');
      return;
    }
    if (paymentMode === 'UDHAAR' && !customerId) {
      setSubmitError('Select a customer account for Udhaar credit sales.');
      return;
    }

    const selectedCustomer = customers.find((c) => c.id === customerId);
    const proposal: ProposedTransaction = {
      kind: 'SALE',
      idempotencyKey,
      sourceLabel: 'Quick Bill Entry',
      customerId: customerId || undefined,
      customerLabel: selectedCustomer
        ? selectedCustomer.shopName ?? selectedCustomer.name
        : customerLabel.trim() || 'Walk-in Customer',
      paymentMode,
      items: lines.map((l) => {
        const prod = productById.get(l.productId)!;
        return {
          productId: prod.id,
          sku: prod.sku,
          productName: prod.name,
          unitLabel: prod.unitLabel,
          quantity: l.quantity,
          unitPriceInr: prod.unitPriceInr,
        };
      }),
      estimatedTotalInr: previewTotal,
      returnTo: '/sales',
    };
    navigate('/voice/confirm', { state: { proposal } });
  }

  async function handleInspectSale(saleId: string) {
    if (selectedSale?.id === saleId) {
      setSelectedSale(null);
      return;
    }
    setCancelTarget(null);
    setCancelError(null);
    try {
      const detail = await salesApi.getById(saleId);
      setSelectedSale(detail);
    } catch (err) {
      setError(getErrorMessage(err));
    }
  }

  function openCancelDialog(sale: SaleResponse) {
    if (sale.status !== 'COMPLETED') return;
    setSelectedSale(null);
    setCancelTarget(sale);
    setCancelReason('');
    setCancelIdempotencyKey(createIdempotencyKey('sale-cancel'));
    setCancelError(null);
    setCancelOutcome(null);
  }

  async function handleConfirmCancelSale(e: FormEvent) {
    e.preventDefault();
    if (!cancelTarget || cancellingSale || cancelInFlightRef.current) {
      return;
    }
    const trimmedReason = cancelReason.trim();
    if (!trimmedReason) {
      setCancelError('Cancellation reason is required.');
      return;
    }

    cancelInFlightRef.current = true;
    setCancellingSale(true);
    setCancelError(null);
    try {
      const res = await salesApi.cancel(
        cancelTarget.id,
        { reason: trimmedReason },
        cancelIdempotencyKey
      );
      setCancelOutcome(res);
      setCancelTarget(null);
      setCancelReason('');
      setCancelIdempotencyKey(createIdempotencyKey('sale-cancel'));
      if (selectedSale?.id === res.sale.id) {
        setSelectedSale(res.sale);
      }
      await Promise.all([loadSalesData(), refreshPendingApprovals()]);
    } catch (err) {
      if (err instanceof ApiClientError && err.status === 409) {
        await Promise.all([loadSalesData(), refreshPendingApprovals()]);
        setCancelTarget(null);
      }
      setCancelError(getErrorMessage(err));
    } finally {
      cancelInFlightRef.current = false;
      setCancellingSale(false);
    }
  }

  const completedSales = sales.filter((s) => s.status === 'COMPLETED');
  const completedCount =
    summary && typeof summary.completedSalesCount === 'number'
      ? summary.completedSalesCount
      : completedSales.length;
  const upiTotal =
    summary && typeof summary.upiCompletedTotalInr === 'number'
      ? Number(summary.upiCompletedTotalInr)
      : completedSales
          .filter((s) => s.paymentMode === 'UPI')
          .reduce((s, x) => s + Number(x.totalAmountInr), 0);
  const cashTotal =
    summary && typeof summary.cashCompletedTotalInr === 'number'
      ? Number(summary.cashCompletedTotalInr)
      : completedSales
          .filter((s) => s.paymentMode === 'CASH')
          .reduce((s, x) => s + Number(x.totalAmountInr), 0);
  const udhaarTotal =
    summary && typeof summary.udhaarCompletedTotalInr === 'number'
      ? Number(summary.udhaarCompletedTotalInr)
      : completedSales
          .filter((s) => s.paymentMode === 'UDHAAR')
          .reduce((s, x) => s + Number(x.totalAmountInr), 0);
  const totalSalesAmount =
    summary && typeof summary.completedSalesTotalInr === 'number'
      ? Number(summary.completedSalesTotalInr)
      : upiTotal + cashTotal + udhaarTotal;

  const pendingCreditTotal =
    summary && typeof summary.pendingApprovalCreditTotalInr === 'number'
      ? Number(summary.pendingApprovalCreditTotalInr)
      : sales
          .filter((s) => s.status === 'PENDING_APPROVAL' && s.paymentMode === 'UDHAAR')
          .reduce((s, x) => s + Number(x.totalAmountInr), 0);
  const udhaarCollected =
    summary && typeof summary.udhaarPaymentsCollectedInr === 'number'
      ? Number(summary.udhaarPaymentsCollectedInr)
      : null;
  const outstandingUdhaar =
    summary && typeof summary.outstandingUdhaarTotalInr === 'number'
      ? Number(summary.outstandingUdhaarTotalInr)
      : null;
  const moneyCollectedTotal =
    summary && typeof summary.moneyCollectedTotalInr === 'number'
      ? Number(summary.moneyCollectedTotalInr)
      : upiTotal + cashTotal;

  return (
    <AppShell subtitle="Sales">
      <div className="px-4 py-4 flex flex-col gap-4">
        <div className="flex items-center justify-between gap-2 flex-wrap">
          <h1 className="font-headline text-headline-lg-mobile text-light-on-surface">
            {salesScope === 'TODAY' ? "Today's Sales" : 'Total Sales'}
          </h1>
          <div className="flex items-center gap-2">
            <div
              role="tablist"
              aria-label="Sales timeframe"
              className="inline-flex p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1"
            >
              <button
                type="button"
                role="tab"
                aria-selected={salesScope === 'TODAY'}
                onClick={() => setSalesScope('TODAY')}
                className={`min-h-[36px] px-3.5 rounded-full font-label text-label-sm transition-colors duration-state-change ${
                  salesScope === 'TODAY'
                    ? 'bg-light-primary text-light-on-primary'
                    : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
                }`}
              >
                Today&apos;s Sales
              </button>
              <button
                type="button"
                role="tab"
                aria-selected={salesScope === 'TOTAL'}
                onClick={() => setSalesScope('TOTAL')}
                className={`min-h-[36px] px-3.5 rounded-full font-label text-label-sm transition-colors duration-state-change ${
                  salesScope === 'TOTAL'
                    ? 'bg-light-primary text-light-on-primary'
                    : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
                }`}
              >
                Total Sales
              </button>
            </div>
            <button
              type="button"
              onClick={() => {
                setShowNewForm((v) => !v);
                setSubmitOutcome(null);
                setSubmitError(null);
              }}
              className="inline-flex items-center gap-1.5 min-h-[44px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg hover:bg-light-primary-container transition-colors duration-state-change"
            >
              <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
                {showNewForm ? 'close' : 'add'}
              </span>
              <span>{showNewForm ? 'Close Form' : 'New Bill'}</span>
            </button>
          </div>
        </div>

        {/* Summary Card */}
        <section className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3">
          <div className="flex items-center justify-between gap-2">
            <span className="font-label text-label-lg text-light-on-surface-variant">
              {salesScope === 'TODAY' ? "Today's Completed Sales" : 'Total Completed Sales'} ({completedCount}{' '}
              {completedCount === 1 ? 'bill' : 'bills'})
            </span>
            <span className="material-symbols-outlined text-light-primary text-[22px]" aria-hidden="true">
              payments
            </span>
          </div>
          <p className="font-display text-display-lg-mobile text-light-on-surface tabular-nums">
            {formatInr(totalSalesAmount)}
          </p>
          <div className="flex flex-wrap gap-2 pt-1">
            <StatusBadge tone="success">UPI {formatInr(upiTotal)}</StatusBadge>
            <StatusBadge tone="neutral">Cash {formatInr(cashTotal)}</StatusBadge>
            <StatusBadge tone="secondary">Udhaar {formatInr(udhaarTotal)}</StatusBadge>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2 pt-2 border-t border-light-outline-variant text-label-sm font-label">
            <div className="flex flex-col">
              <span className="text-light-on-surface-variant">Money Collected</span>
              <span className="font-mono text-mono-sm text-light-on-surface tabular-nums">
                {formatInr(moneyCollectedTotal)}
              </span>
            </div>
            {udhaarCollected !== null ? (
              <div className="flex flex-col">
                <span className="text-light-on-surface-variant">Udhaar Payments Recd.</span>
                <span className="font-mono text-mono-sm text-success tabular-nums">
                  {formatInr(udhaarCollected)}
                </span>
              </div>
            ) : null}
            {(outstandingUdhaar !== null || pendingCreditTotal > 0) ? (
              <div className="flex flex-col">
                <span className="text-light-on-surface-variant">
                  {pendingCreditTotal > 0 ? 'Pending Credit Approval' : 'Outstanding Udhaar'}
                </span>
                <span className="font-mono text-mono-sm text-on-warning-container tabular-nums">
                  {pendingCreditTotal > 0
                    ? formatInr(pendingCreditTotal)
                    : formatInr(outstandingUdhaar ?? 0)}
                </span>
              </div>
            ) : null}
          </div>
        </section>

        {/* Sale Entry Form */}
        {showNewForm ? (
          <form
            onSubmit={handleSubmitSale}
            className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-4"
          >
            <div className="flex items-center justify-between gap-2">
              <h2 className="font-headline text-headline-md text-light-on-surface">Create Sale Bill</h2>
              <span className="font-mono text-mono-sm text-light-outline">Key: {idempotencyKey.slice(0, 14)}…</span>
            </div>

            {submitError ? <ErrorBanner message={submitError} /> : null}

            <div className="flex flex-col gap-3">
              {lines.map((line, index) => (
                <div key={index} className="grid grid-cols-[1fr_92px_auto] gap-2 items-end">
                  <label className="flex flex-col gap-1">
                    <span className="font-label text-label-sm">Product</span>
                    <select
                      aria-label={`Product line ${index + 1}`}
                      value={line.productId}
                      onChange={(e) => updateLine(index, { productId: e.target.value })}
                      className="min-h-[48px] px-3 rounded-md border border-light-outline-variant bg-light-surface-container-lowest"
                    >
                      {products.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name} ({formatInr(p.unitPriceInr)} • {p.stockQty} left)
                        </option>
                      ))}
                    </select>
                  </label>
                  <label className="flex flex-col gap-1">
                    <span className="font-label text-label-sm">Qty</span>
                    <input
                      type="number"
                      min={1}
                      aria-label={`Quantity line ${index + 1}`}
                      value={line.quantity}
                      onChange={(e) => updateLine(index, { quantity: Math.max(1, Number(e.target.value) || 1) })}
                      className="min-h-[48px] px-3 rounded-md border border-light-outline-variant text-center tabular-nums"
                    />
                  </label>
                  {lines.length > 1 ? (
                    <button
                      type="button"
                      aria-label={`Remove line ${index + 1}`}
                      onClick={() => removeLine(index)}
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
                  + Add Another Item
                </button>
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <label className="flex flex-col gap-1">
                <span className="font-label text-label-sm">Payment Mode</span>
                <select
                  aria-label="Payment Mode"
                  value={paymentMode}
                  onChange={(e) => {
                    setPaymentMode(e.target.value as 'CASH' | 'UPI' | 'UDHAAR');
                    resetLogicalKey();
                  }}
                  className="min-h-[48px] px-3 rounded-md border border-light-outline-variant bg-light-surface-container-lowest"
                >
                  <option value="UPI">UPI</option>
                  <option value="CASH">CASH</option>
                  <option value="UDHAAR">UDHAAR (Credit)</option>
                </select>
              </label>

              {paymentMode === 'UDHAAR' ? (
                <label className="flex flex-col gap-1">
                  <span className="font-label text-label-sm">Udhaar Customer</span>
                  <select
                    aria-label="Udhaar Customer"
                    value={customerId}
                    onChange={(e) => {
                      setCustomerId(e.target.value);
                      resetLogicalKey();
                    }}
                    className="min-h-[48px] px-3 rounded-md border border-light-outline-variant bg-light-surface-container-lowest"
                  >
                    <option value="">Select customer...</option>
                    {customers.map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.shopName ?? c.name} (Due {formatInr(c.currentBalanceInr)} / {formatInr(c.creditLimitInr)})
                      </option>
                    ))}
                  </select>
                </label>
              ) : (
                <label className="flex flex-col gap-1">
                  <span className="font-label text-label-sm">Customer Label</span>
                  <input
                    type="text"
                    value={customerLabel}
                    onChange={(e) => {
                      setCustomerLabel(e.target.value);
                      resetLogicalKey();
                    }}
                    className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                  />
                </label>
              )}
            </div>

            <div className="flex items-center justify-between pt-2 border-t border-light-outline-variant">
              <span className="font-body text-body-md text-light-on-surface-variant">
                Estimated Total (backend recalculates):
              </span>
              <span className="font-headline text-headline-md text-light-primary tabular-nums">
                {formatInr(previewTotal)}
              </span>
            </div>

            <div className="flex flex-col sm:flex-row gap-2">
              <button
                type="submit"
                disabled={submitting}
                className="flex-1 min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
              >
                {submitting ? 'Submitting Sale...' : 'Confirm & Create Sale'}
              </button>
              <button
                type="button"
                onClick={handleReviewInConfirmation}
                className="min-h-[48px] px-5 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-light-primary font-label text-label-lg"
              >
                Review Summary
              </button>
            </div>
          </form>
        ) : null}

        {/* Filter Chips */}
        <div className="flex flex-wrap gap-2">
          {['ALL', 'UPI', 'CASH', 'UDHAAR'].map((mode) => (
            <button
              key={mode}
              type="button"
              onClick={() => setPaymentFilter(mode)}
              className={`min-h-[38px] px-4 rounded-full font-label text-label-sm border transition-colors duration-state-change ${
                paymentFilter === mode
                  ? 'bg-light-primary text-light-on-primary border-light-primary'
                  : 'bg-light-surface-container-lowest text-light-on-surface-variant border-light-outline-variant'
              }`}
            >
              {mode}
            </button>
          ))}
        </div>

        {loading ? <LoadingCard message="Loading sales history..." /> : null}
        {error ? <ErrorBanner message={error} onRetry={loadSalesData} /> : null}
        {submitOutcome ? (
          submitOutcome.status === 'PENDING_APPROVAL' ? (
            <div className="rounded-lg bg-warning-container text-on-warning-container p-4 flex items-center justify-between gap-3">
              <p className="font-label text-label-lg">
                Sale {submitOutcome.billNumber} ({formatInr(submitOutcome.totalAmountInr)}) exceeds credit limit —
                pending owner approval.
              </p>
              <Link to="/approvals" className="font-label text-label-lg underline shrink-0">
                Open Approvals
              </Link>
            </div>
          ) : (
            <SuccessBanner
              message={`Recorded sale ${submitOutcome.billNumber} for ${formatInr(submitOutcome.totalAmountInr)} (${submitOutcome.paymentMode}).`}
            />
          )
        ) : null}
        {cancelError && !cancelTarget ? <ErrorBanner message={cancelError} /> : null}
        {cancelOutcome ? (
          <SuccessBanner
            message={`Cancelled ${cancelOutcome.sale.billNumber} (${formatInr(cancelOutcome.sale.totalAmountInr)}) — ${cancelOutcome.settlementNote}`}
          />
        ) : null}

        {!loading && !error && sales.length === 0 ? (
          <EmptyStateCard
            icon="receipt_long"
            title={salesScope === 'TODAY' ? 'No sales recorded today' : 'No sales recorded yet'}
            description={
              salesScope === 'TODAY'
                ? 'Create a bill above for today or switch to Total Sales to view earlier bills.'
                : 'Create a bill above or confirm one from Product Clarification to record your first sale.'
            }
          />
        ) : null}

        {!loading && !error && sales.length > 0 ? (
          <div className="flex flex-col gap-3">
            {sales.map((sale) => {
              const isSelectedSale = selectedSale?.id === sale.id;
              const isCancellingThisSale = cancelTarget?.id === sale.id;
              return (
                <div key={sale.id} className="flex flex-col gap-2">
                  <article
                    className={`rounded-lg bg-light-surface-container-lowest p-4 flex flex-col gap-2 ${
                      isSelectedSale
                        ? 'border-2 border-light-primary'
                        : isCancellingThisSale
                          ? 'border-2 border-light-error'
                          : 'border border-light-outline-variant'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div>
                        <h2 className="font-title text-title-md text-light-on-surface">
                          {sale.billNumber} • {sale.customerLabel}
                        </h2>
                        <span className="font-label text-label-sm text-light-outline">
                          {formatDateTime(sale.createdAt)} • {sale.channel}
                        </span>
                      </div>
                      <p className="font-headline text-headline-md text-light-on-surface tabular-nums">
                        {formatInr(sale.totalAmountInr)}
                      </p>
                    </div>

                    <p className="font-body text-body-md text-light-on-surface-variant">
                      {sale.items.map((i) => `${i.productName} (${i.quantity})`).join(', ')}
                    </p>

                    {sale.status === 'CANCELLED' && sale.cancellationReason ? (
                      <p className="font-label text-label-sm text-light-error">
                        Cancelled{sale.cancelledBy ? ` by ${sale.cancelledBy}` : ''}: {sale.cancellationReason}
                      </p>
                    ) : null}

                    <div className="flex items-center justify-between gap-2 pt-1">
                      <div className="flex items-center gap-2">
                        <StatusBadge
                          tone={
                            sale.status === 'COMPLETED'
                              ? 'success'
                              : sale.status === 'PENDING_APPROVAL'
                                ? 'warning'
                                : 'error'
                          }
                        >
                          {sale.paymentMode} • {sale.status}
                        </StatusBadge>
                      </div>
                      <div className="flex items-center gap-3">
                        {sale.status === 'COMPLETED' ? (
                          <button
                            type="button"
                            onClick={() => openCancelDialog(sale)}
                            className="font-label text-label-sm text-light-error underline min-h-[36px]"
                          >
                            Cancel / Reverse
                          </button>
                        ) : null}
                        <button
                          type="button"
                          onClick={() => void handleInspectSale(sale.id)}
                          aria-expanded={isSelectedSale}
                          className="font-label text-label-sm text-light-primary underline min-h-[36px]"
                        >
                          {isSelectedSale ? 'Hide Details' : 'Details'}
                        </button>
                      </div>
                    </div>
                  </article>

                  {isCancellingThisSale && cancelTarget ? (
                    <section
                      aria-label="Confirm sale cancellation"
                      className="rounded-lg bg-light-surface-container-lowest border-2 border-light-error p-4 flex flex-col gap-3"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div>
                          <h3 className="font-headline text-headline-md text-light-error">
                            Cancel &amp; Reverse Sale {cancelTarget.billNumber}
                          </h3>
                          <p className="font-body text-body-md text-light-on-surface-variant">
                            Customer: {cancelTarget.customerLabel} • Mode: {cancelTarget.paymentMode} •{' '}
                            {formatDateTime(cancelTarget.createdAt)}
                          </p>
                        </div>
                        <span className="font-headline text-headline-md text-light-on-surface tabular-nums">
                          {formatInr(cancelTarget.totalAmountInr)}
                        </span>
                      </div>

                      <div className="rounded-md bg-light-surface-container-low p-3 flex flex-col gap-1 text-body-md">
                        {cancelTarget.items.map((item) => (
                          <div key={item.id} className="flex justify-between">
                            <span>
                              {item.productName} × {item.quantity}
                            </span>
                            <span className="tabular-nums">{formatInr(item.lineTotalInr)}</span>
                          </div>
                        ))}
                        <p className="font-label text-label-sm text-light-on-surface-variant pt-2 border-t border-light-outline-variant">
                          {cancelTarget.paymentMode === 'UDHAAR'
                            ? 'Stock will be restored and customer Udhaar credit reversed via an auditable compensating ledger entry (payment history preserved).'
                            : 'Stock will be restored and the sale marked CANCELLED. Handle any customer cash/UPI refund manually offline.'}
                        </p>
                      </div>

                      {cancelError ? <ErrorBanner message={cancelError} /> : null}

                      <form onSubmit={handleConfirmCancelSale} className="flex flex-col gap-3">
                        <label className="flex flex-col gap-1">
                          <span className="font-label text-label-sm text-light-on-surface">
                            Cancellation reason (required)
                          </span>
                          <input
                            type="text"
                            aria-label="Cancellation reason"
                            value={cancelReason}
                            onChange={(e) => setCancelReason(e.target.value)}
                            placeholder="e.g., Customer returned items / wrong bill entry"
                            className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                          />
                        </label>
                        <div className="flex flex-wrap gap-2">
                          <button
                            type="submit"
                            disabled={cancellingSale}
                            className="flex-1 min-h-[48px] px-5 rounded-full bg-light-error text-white font-label text-label-lg disabled:opacity-60"
                          >
                            {cancellingSale ? 'Reversing Sale...' : 'Confirm Sale Cancellation'}
                          </button>
                          <button
                            type="button"
                            disabled={cancellingSale}
                            onClick={() => {
                              setCancelTarget(null);
                              setCancelError(null);
                            }}
                            className="min-h-[48px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface font-label text-label-lg"
                          >
                            Keep Sale
                          </button>
                        </div>
                      </form>
                    </section>
                  ) : null}

                  {isSelectedSale && selectedSale ? (
                    <section
                      aria-label={`Bill Details: ${selectedSale.billNumber}`}
                      className="rounded-lg bg-light-surface-container-lowest border-2 border-light-primary p-4 flex flex-col gap-3"
                    >
                      <div className="flex items-center justify-between">
                        <h3 className="font-headline text-headline-md">Bill Details: {selectedSale.billNumber}</h3>
                        <button
                          type="button"
                          aria-label="Close bill details"
                          onClick={() => setSelectedSale(null)}
                          className="w-9 h-9 rounded-full bg-light-surface-container-low flex items-center justify-center"
                        >
                          <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
                            close
                          </span>
                        </button>
                      </div>
                      <div className="flex flex-col gap-1.5 text-body-md">
                        {selectedSale.items.map((item) => (
                          <div key={item.id} className="flex justify-between">
                            <span>
                              {item.productName} × {item.quantity} ({formatInr(item.unitPriceInr)})
                            </span>
                            <span className="font-label tabular-nums">{formatInr(item.lineTotalInr)}</span>
                          </div>
                        ))}
                        <div className="flex justify-between pt-2 border-t border-light-outline-variant font-title">
                          <span>Total ({selectedSale.paymentMode})</span>
                          <span className="tabular-nums">{formatInr(selectedSale.totalAmountInr)}</span>
                        </div>
                      </div>
                    </section>
                  ) : null}
                </div>
              );
            })}
          </div>
        ) : null}
      </div>
    </AppShell>
  );
}
