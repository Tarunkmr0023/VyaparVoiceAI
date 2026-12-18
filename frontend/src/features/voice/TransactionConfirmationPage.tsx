import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { useStore } from '../../app/StoreContext';
import { EmptyStateCard, ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { FlowHeader } from '../../components/layout/FlowHeader';
import { getErrorMessage } from '../../services/apiClient';
import {
  approvalApi,
  productApi,
  purchaseOrderApi,
  salesApi,
  supplierApi,
  udhaarApi,
  voiceApi,
} from '../../services/vyaparApi';
import type {
  ApprovalResponse,
  CancelSaleResponse,
  CreditResponse,
  CustomerResponse,
  PaymentReceiptResponse,
  ProductResponse,
  ProposedTransaction,
  PurchaseOrderResponse,
  SaleResponse,
  SupplierResponse,
} from '../../types/api';
import { createIdempotencyKey, formatInr } from '../../utils/format';

type PersistedResult =
  | { kind: 'SALE'; response: SaleResponse }
  | { kind: 'PAYMENT'; response: PaymentReceiptResponse }
  | { kind: 'CREDIT'; response: CreditResponse }
  | { kind: 'STOCK_ADJUSTMENT'; response: ProductResponse }
  | { kind: 'PURCHASE_ORDER'; response: PurchaseOrderResponse }
  | { kind: 'CREATE_PRODUCT'; response: ProductResponse }
  | { kind: 'UPDATE_PRODUCT'; response: ProductResponse }
  | { kind: 'CREATE_CUSTOMER'; response: CustomerResponse }
  | { kind: 'UPDATE_CUSTOMER'; response: CustomerResponse }
  | { kind: 'CREATE_SUPPLIER'; response: SupplierResponse }
  | { kind: 'CANCEL_SALE'; response: CancelSaleResponse }
  | { kind: 'APPROVAL_DECISION'; response: ApprovalResponse };

const FINALIZED_DRAFT_STATUSES = new Set([
  'COMPLETED',
  'CONFIRMED',
  'PENDING_APPROVAL',
  'APPROVED',
  'CANCELLED',
  'REJECTED',
]);

function normalizeProposal(raw: ProposedTransaction): ProposedTransaction {
  if (
    raw.kind === 'SALE' ||
    raw.kind === 'PAYMENT' ||
    raw.kind === 'CREDIT' ||
    raw.kind === 'PURCHASE_ORDER' ||
    raw.kind === 'CANCEL_SALE'
  ) {
    return raw.idempotencyKey ? raw : { ...raw, idempotencyKey: createIdempotencyKey(raw.kind.toLowerCase()) };
  }
  return raw;
}

export function TransactionConfirmationPage() {
  const location = useLocation();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const draftIdParam = searchParams.get('draftId');
  const { refreshPendingApprovals } = useStore();
  const state = (location.state as { proposal?: ProposedTransaction } | null) ?? null;

  const [proposal, setProposal] = useState<ProposedTransaction | null>(() =>
    state?.proposal ? normalizeProposal(state.proposal) : null
  );
  const [loadingDraft, setLoadingDraft] = useState(!state?.proposal && Boolean(draftIdParam));
  const [finalizedDraftStatus, setFinalizedDraftStatus] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [persisted, setPersisted] = useState<PersistedResult | null>(null);
  const confirmInFlightRef = useRef(false);

  useEffect(() => {
    const targetDraftId = draftIdParam ?? state?.proposal?.draftId ?? null;
    if (state?.proposal) {
      setProposal(normalizeProposal(state.proposal));
      setLoadingDraft(false);
    }
    if (!targetDraftId) {
      return;
    }

    let cancelled = false;
    if (!state?.proposal) {
      setLoadingDraft(true);
      setError(null);
    }

    voiceApi
      .getDraft(targetDraftId)
      .then((draft) => {
        if (cancelled) return;
        const normalizedStatus = (draft.status || '').toUpperCase();
        if (!state?.proposal && normalizedStatus === 'NEEDS_CLARIFICATION') {
          navigate(`/voice/clarify?draftId=${encodeURIComponent(draft.id)}`, { replace: true });
          return;
        }
        if (FINALIZED_DRAFT_STATUSES.has(normalizedStatus)) {
          setFinalizedDraftStatus(normalizedStatus);
        } else {
          setFinalizedDraftStatus(null);
        }

        // Authoritative backend draft payload overrides any potentially stale navigation cache
        const payload = draft.structuredPayload as Record<string, unknown>;
        if (payload && typeof payload.kind === 'string') {
          const reconstructed = normalizeProposal({
            ...(payload as unknown as ProposedTransaction),
            draftId: draft.id,
            returnTo: typeof payload.returnTo === 'string' ? payload.returnTo : '/voice',
          });
          setProposal(reconstructed);
        } else if (!state?.proposal) {
          setError('Draft is incomplete and cannot be confirmed yet.');
        }
      })
      .catch((err) => {
        if (!cancelled && !state?.proposal) {
          setError(getErrorMessage(err));
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoadingDraft(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, [draftIdParam, navigate, state?.proposal]);

  function handleUpdateSaleQuantity(productId: string, delta: number) {
    if (!proposal || proposal.kind !== 'SALE' || persisted || finalizedDraftStatus || submitting) {
      return;
    }
    const updatedItems = proposal.items.map((item) => {
      if (item.productId !== productId) return item;
      const nextQty = Math.max(1, item.quantity + delta);
      return { ...item, quantity: nextQty };
    });
    const estimatedTotalInr = updatedItems.reduce(
      (sum, item) => sum + item.unitPriceInr * item.quantity,
      0
    );
    setProposal({
      ...proposal,
      items: updatedItems,
      estimatedTotalInr,
    });
  }

  async function syncVoiceConfirmResult(draftId: string | undefined, status: string, persistedEntityId?: string, summary?: string) {
    if (!draftId) {
      return;
    }
    try {
      await voiceApi.confirmResult(draftId, {
        status,
        persistedEntityId,
        summary,
      });
    } catch {
      // Non-fatal telemetry sync: primary business write already succeeded
    }
  }

  async function handleConfirm() {
    if (!proposal || submitting || persisted || finalizedDraftStatus || confirmInFlightRef.current) {
      return;
    }

    confirmInFlightRef.current = true;
    setSubmitting(true);
    setError(null);
    try {
      if (proposal.kind === 'SALE') {
        const response = await salesApi.create(
          {
            customerId: proposal.customerId,
            customerLabel: proposal.customerLabel,
            paymentMode: proposal.paymentMode,
            channel: proposal.draftId ? 'VOICE' : 'QUICK_BILL',
            items: proposal.items.map((item) => ({
              productId: item.productId,
              quantity: item.quantity,
            })),
          },
          proposal.idempotencyKey
        );
        setPersisted({ kind: 'SALE', response });
        setFinalizedDraftStatus(response.status || 'COMPLETED');
        if (!response.duplicateReplay) {
          await syncVoiceConfirmResult(
            proposal.draftId,
            response.status,
            response.id,
            `Sale ${response.billNumber} (${formatInr(response.totalAmountInr)})`
          );
        }
      } else if (proposal.kind === 'PAYMENT') {
        const response = await udhaarApi.recordPayment(
          proposal.customerId,
          {
            amountInr: proposal.paymentAmount,
            paymentMode: proposal.paymentMode,
            note: proposal.note,
          },
          proposal.idempotencyKey
        );
        setPersisted({ kind: 'PAYMENT', response });
        setFinalizedDraftStatus('COMPLETED');
        if (!response.duplicateReplay) {
          await syncVoiceConfirmResult(
            proposal.draftId,
            'COMPLETED',
            response.transactionId,
            `Udhaar payment ${formatInr(response.paymentAmount)} recorded`
          );
        }
      } else if (proposal.kind === 'CREDIT') {
        const response = await udhaarApi.recordCredit(
          proposal.customerId,
          {
            amountInr: proposal.creditAmount,
            note: proposal.note,
          },
          proposal.idempotencyKey
        );
        setPersisted({ kind: 'CREDIT', response });
        setFinalizedDraftStatus(response.status || 'COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          response.status,
          response.transactionId ?? response.approvalRequestId ?? undefined,
          `Udhaar credit ${formatInr(response.creditAmount)} (${response.status})`
        );
      } else if (proposal.kind === 'STOCK_ADJUSTMENT') {
        const response = await productApi.adjustStock(proposal.productId, {
          quantityDelta: proposal.quantityDelta,
          reason: proposal.reason,
        });
        setPersisted({ kind: 'STOCK_ADJUSTMENT', response });
        setFinalizedDraftStatus('COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          'COMPLETED',
          response.id,
          `Stock adjusted for ${response.name} -> ${response.stockQty}`
        );
      } else if (proposal.kind === 'CREATE_PRODUCT') {
        const response = await productApi.create({
          sku: proposal.sku,
          name: proposal.name,
          category: proposal.category ?? undefined,
          unitLabel: proposal.unitLabel,
          unitPriceInr: proposal.unitPriceInr,
          stockQty: proposal.stockQty,
          reorderLevel: proposal.reorderLevel,
          aliases: proposal.aliases,
        });
        setPersisted({ kind: 'CREATE_PRODUCT', response });
        setFinalizedDraftStatus('COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          'COMPLETED',
          response.id,
          `Created product ${response.sku} (${response.name})`
        );
      } else if (proposal.kind === 'UPDATE_PRODUCT') {
        const response = await productApi.update(proposal.productId, {
          sku: proposal.sku,
          name: proposal.name,
          category: proposal.category ?? undefined,
          unitLabel: proposal.unitLabel,
          unitPriceInr: proposal.unitPriceInr,
          reorderLevel: proposal.reorderLevel,
          aliases: proposal.aliases,
        });
        setPersisted({ kind: 'UPDATE_PRODUCT', response });
        setFinalizedDraftStatus('COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          'COMPLETED',
          response.id,
          `Updated product ${response.name} (${formatInr(response.unitPriceInr)})`
        );
      } else if (proposal.kind === 'CREATE_CUSTOMER') {
        const response = await udhaarApi.createCustomer({
          name: proposal.name,
          shopName: proposal.shopName ?? undefined,
          phone: proposal.phone ?? undefined,
          creditLimitInr: proposal.creditLimitInr,
        });
        setPersisted({ kind: 'CREATE_CUSTOMER', response });
        setFinalizedDraftStatus('COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          'COMPLETED',
          response.id,
          `Created customer ${response.name}`
        );
      } else if (proposal.kind === 'UPDATE_CUSTOMER') {
        const response = await udhaarApi.updateCustomer(proposal.customerId, {
          name: proposal.name,
          shopName: proposal.shopName ?? undefined,
          phone: proposal.phone ?? undefined,
          creditLimitInr: proposal.creditLimitInr,
        });
        setPersisted({ kind: 'UPDATE_CUSTOMER', response });
        setFinalizedDraftStatus('COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          'COMPLETED',
          response.id,
          `Updated customer ${response.name}`
        );
      } else if (proposal.kind === 'CREATE_SUPPLIER') {
        const response = await supplierApi.create({
          name: proposal.name,
          contactName: proposal.contactName ?? undefined,
          phone: proposal.phone ?? undefined,
          gstin: proposal.gstin ?? undefined,
          address: proposal.address ?? undefined,
        });
        setPersisted({ kind: 'CREATE_SUPPLIER', response });
        setFinalizedDraftStatus('COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          'COMPLETED',
          response.id,
          `Created supplier ${response.name}`
        );
      } else if (proposal.kind === 'CANCEL_SALE') {
        const response = await salesApi.cancel(
          proposal.saleId,
          { reason: proposal.reason },
          proposal.idempotencyKey
        );
        setPersisted({ kind: 'CANCEL_SALE', response });
        setFinalizedDraftStatus('COMPLETED');
        if (!response.duplicateReplay) {
          await syncVoiceConfirmResult(
            proposal.draftId,
            'COMPLETED',
            response.sale.id,
            `Cancelled sale ${response.sale.billNumber}`
          );
        }
      } else if (proposal.kind === 'APPROVAL_DECISION') {
        const response =
          proposal.decision === 'APPROVE'
            ? await approvalApi.approve(proposal.approvalId, proposal.reason ?? undefined)
            : await approvalApi.reject(
                proposal.approvalId,
                proposal.reason?.trim() || 'Rejected by store owner'
              );
        setPersisted({ kind: 'APPROVAL_DECISION', response });
        setFinalizedDraftStatus(response.status || 'COMPLETED');
        await syncVoiceConfirmResult(
          proposal.draftId,
          response.status || 'COMPLETED',
          response.id,
          `Approval ${response.status} for ${response.title}`
        );
      } else {
        const created = await purchaseOrderApi.create(
          {
            supplierId: proposal.supplierId,
            sourceTranscript: proposal.sourceTranscript,
            items: proposal.items.map((item) => ({
              productId: item.productId,
              quantity: item.quantity,
              estimatedUnitCostInr: item.estimatedUnitCostInr,
            })),
          },
          proposal.idempotencyKey
        );
        const response =
          created.status === 'DRAFT' ? await purchaseOrderApi.submit(created.id) : created;
        setPersisted({ kind: 'PURCHASE_ORDER', response });
        setFinalizedDraftStatus(response.status || 'CONFIRMED');
        if (!created.duplicateReplay) {
          await syncVoiceConfirmResult(
            proposal.draftId,
            response.status || 'CONFIRMED',
            response.id,
            `Purchase order ${response.poNumber} (${response.status})`
          );
        }
      }
      await refreshPendingApprovals();
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      confirmInFlightRef.current = false;
      setSubmitting(false);
    }
  }

  async function handleCancel() {
    if (!proposal || cancelling || finalizedDraftStatus) {
      return;
    }
    if (proposal.draftId) {
      setCancelling(true);
      try {
        await voiceApi.cancelDraft(proposal.draftId, 'Cancelled by shopkeeper');
      } catch {
        // Proceed back gracefully even if draft cancellation telemetry fails
      } finally {
        setCancelling(false);
      }
    }
    navigate(proposal.returnTo);
  }

  const isPendingApproval =
    (persisted?.kind === 'SALE' && persisted.response.status === 'PENDING_APPROVAL') ||
    (persisted?.kind === 'CREDIT' && persisted.response.status === 'PENDING_APPROVAL') ||
    (persisted?.kind === 'PURCHASE_ORDER' && persisted.response.status === 'PENDING_APPROVAL');

  const idempotencyKeyDisplay =
    proposal &&
    (proposal.kind === 'SALE' ||
      proposal.kind === 'PAYMENT' ||
      proposal.kind === 'CREDIT' ||
      proposal.kind === 'CANCEL_SALE')
      ? proposal.idempotencyKey
      : null;

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface">
      <div className="min-h-screen max-w-md md:max-w-2xl mx-auto flex flex-col">
        <FlowHeader
          title="Confirm Transaction"
          backTo={proposal?.returnTo ?? '/'}
          backLabel="Back"
        />

        <main className="flex-1 px-4 py-5 flex flex-col justify-between gap-6">
          {loadingDraft ? (
            <LoadingCard message="Loading staged transaction draft..." />
          ) : !proposal ? (
            <EmptyStateCard
              icon="fact_check"
              title="No Proposed Transaction Staged"
              description="Transactions appear here for review before persistence when initiated from Voice Assistant, Product Clarification, Sales, or Udhaar Ledger."
              action={
                <div className="flex flex-wrap justify-center gap-2 pt-2">
                  <Link
                    to="/voice"
                    className="min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary inline-flex items-center font-label text-label-lg"
                  >
                    Open Voice Assistant
                  </Link>
                  <Link
                    to="/sales?new=1"
                    className="min-h-[48px] px-5 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface inline-flex items-center font-label text-label-lg"
                  >
                    New Sale
                  </Link>
                </div>
              }
            />
          ) : (
            <>
              <div className="flex flex-col gap-4">
                <section className="rounded-lg bg-light-surface-container-low border border-light-outline-variant p-4 flex items-start gap-3">
                  <span className="material-symbols-outlined text-light-primary text-[22px] mt-0.5 shrink-0" aria-hidden="true">
                    receipt_long
                  </span>
                  <div className="flex flex-col gap-1 min-w-0">
                    <span className="font-label text-label-sm text-light-on-surface-variant">Source</span>
                    <p className="font-body text-body-lg text-light-on-surface">{proposal.sourceLabel}</p>
                    {idempotencyKeyDisplay ? (
                      <span className="font-mono text-mono-sm text-light-outline truncate">
                        Idempotency-Key: {idempotencyKeyDisplay}
                      </span>
                    ) : null}
                  </div>
                </section>

                <section className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-5 flex flex-col gap-4">
                  <div className="flex items-center justify-between gap-2 pb-3 border-b border-light-outline-variant">
                    <div className="flex flex-col gap-0.5">
                      <span className="font-label text-label-sm text-light-on-surface-variant">Action Type</span>
                      <h2 className="font-title text-title-md text-light-on-surface">
                        {proposal.kind === 'SALE'
                          ? 'Sale Bill'
                          : proposal.kind === 'PAYMENT'
                            ? 'Udhaar Payment Received'
                            : proposal.kind === 'CREDIT'
                              ? 'Udhaar Credit Entry'
                              : proposal.kind === 'STOCK_ADJUSTMENT'
                                ? 'Inventory Stock Adjustment'
                                : 'Purchase Order'}
                      </h2>
                    </div>
                    {persisted ? (
                      <StatusBadge
                        tone={isPendingApproval ? 'warning' : 'success'}
                        icon={isPendingApproval ? 'hourglass_top' : 'check_circle'}
                      >
                        {isPendingApproval ? 'Pending Approval' : 'Persisted'}
                      </StatusBadge>
                    ) : finalizedDraftStatus ? (
                      <StatusBadge
                        tone={
                          finalizedDraftStatus === 'CANCELLED' || finalizedDraftStatus === 'REJECTED'
                            ? 'neutral'
                            : finalizedDraftStatus === 'PENDING_APPROVAL'
                              ? 'warning'
                              : 'success'
                        }
                        icon={
                          finalizedDraftStatus === 'CANCELLED' || finalizedDraftStatus === 'REJECTED'
                            ? 'cancel'
                            : finalizedDraftStatus === 'PENDING_APPROVAL'
                              ? 'hourglass_top'
                              : 'check_circle'
                        }
                      >
                        {finalizedDraftStatus === 'CANCELLED'
                          ? 'Cancelled'
                          : finalizedDraftStatus === 'REJECTED'
                            ? 'Rejected'
                            : finalizedDraftStatus === 'PENDING_APPROVAL'
                              ? 'Pending Approval'
                              : 'Already Confirmed'}
                      </StatusBadge>
                    ) : (
                      <StatusBadge tone="warning" icon="edit_note">
                        Proposed • Not Saved
                      </StatusBadge>
                    )}
                  </div>

                  {proposal.kind === 'SALE' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">
                          {persisted?.kind === 'SALE' ? 'Authoritative Total' : 'Estimated Total'}
                        </span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {formatInr(
                            persisted?.kind === 'SALE'
                              ? persisted.response.totalAmountInr
                              : proposal.estimatedTotalInr
                          )}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Customer</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.customerLabel}</dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Payment Mode</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.paymentMode}</dd>
                        </div>
                        {proposal.items.map((item) => (
                          <div key={item.productId} className="flex items-center justify-between gap-2">
                            <dt className="font-body text-body-md text-light-on-surface-variant">
                              {item.productName} × {item.quantity} {item.unitLabel}
                            </dt>
                            <dd className="flex items-center gap-2">
                              {!persisted && !finalizedDraftStatus ? (
                                <div className="inline-flex items-center gap-1">
                                  <button
                                    type="button"
                                    aria-label={`Decrease ${item.productName} quantity`}
                                    onClick={() => handleUpdateSaleQuantity(item.productId, -1)}
                                    disabled={item.quantity <= 1}
                                    className="w-7 h-7 rounded-full border border-light-outline-variant text-light-on-surface disabled:opacity-40"
                                  >
                                    -
                                  </button>
                                  <button
                                    type="button"
                                    aria-label={`Increase ${item.productName} quantity`}
                                    onClick={() => handleUpdateSaleQuantity(item.productId, 1)}
                                    className="w-7 h-7 rounded-full border border-light-outline-variant text-light-on-surface"
                                  >
                                    +
                                  </button>
                                </div>
                              ) : null}
                              <span className="font-label text-label-lg text-light-on-surface tabular-nums">
                                {formatInr(item.unitPriceInr * item.quantity)}
                              </span>
                            </dd>
                          </div>
                        ))}
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'PAYMENT' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">Payment Amount</span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {formatInr(proposal.paymentAmount)}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Customer</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">
                            {proposal.shopName ? `${proposal.shopName} (${proposal.customerName})` : proposal.customerName}
                          </dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Previous Balance</dt>
                          <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                            {formatInr(
                              persisted?.kind === 'PAYMENT'
                                ? persisted.response.previousOutstanding
                                : proposal.previousOutstanding
                            )}
                          </dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">
                            {persisted ? 'Remaining Outstanding' : 'Projected Remaining'}
                          </dt>
                          <dd className="font-title text-title-md text-light-secondary tabular-nums">
                            {formatInr(
                              persisted?.kind === 'PAYMENT'
                                ? persisted.response.remainingOutstanding
                                : Math.max(0, proposal.previousOutstanding - proposal.paymentAmount)
                            )}
                          </dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Payment Mode</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.paymentMode}</dd>
                        </div>
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'CREDIT' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">Credit Amount</span>
                        <span className="font-display text-display-lg-mobile text-light-secondary tabular-nums">
                          {formatInr(proposal.creditAmount)}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Customer</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">
                            {proposal.shopName ?? proposal.customerName}
                          </dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Current / Limit</dt>
                          <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                            {formatInr(proposal.previousOutstanding)} / {formatInr(proposal.creditLimitInr)}
                          </dd>
                        </div>
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'STOCK_ADJUSTMENT' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">Quantity Change</span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {proposal.quantityDelta >= 0 ? `+${proposal.quantityDelta}` : proposal.quantityDelta} {proposal.unitLabel}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Product</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.productName}</dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Stock Change</dt>
                          <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                            {proposal.currentStockQty} →{' '}
                            {persisted?.kind === 'STOCK_ADJUSTMENT'
                              ? persisted.response.stockQty
                              : proposal.projectedStockQty}
                          </dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Reason</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.reason}</dd>
                        </div>
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'PURCHASE_ORDER' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">Estimated PO Total</span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {formatInr(
                            persisted?.kind === 'PURCHASE_ORDER'
                              ? persisted.response.estimatedTotalInr
                              : proposal.estimatedTotalInr
                          )}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Supplier</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.supplierName}</dd>
                        </div>
                        {proposal.items.map((item) => (
                          <div key={item.productId} className="flex items-center justify-between gap-2">
                            <dt className="font-body text-body-md text-light-on-surface-variant">
                              {item.productName} × {item.quantity}
                            </dt>
                            <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                              {formatInr(item.estimatedUnitCostInr * item.quantity)}
                            </dd>
                          </div>
                        ))}
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'CREATE_PRODUCT' || proposal.kind === 'UPDATE_PRODUCT' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">
                          {proposal.kind === 'CREATE_PRODUCT' ? 'New Product Price' : 'Updated Product Price'}
                        </span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {formatInr(proposal.unitPriceInr)}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Name</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.name}</dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">SKU • Unit</dt>
                          <dd className="font-mono text-mono-sm text-light-on-surface">
                            {proposal.sku} • {proposal.unitLabel}
                          </dd>
                        </div>
                        {proposal.kind === 'CREATE_PRODUCT' ? (
                          <div className="flex items-center justify-between gap-2">
                            <dt className="font-body text-body-md text-light-on-surface-variant">Opening Stock</dt>
                            <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                              {proposal.stockQty} {proposal.unitLabel}
                            </dd>
                          </div>
                        ) : null}
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Reorder Level</dt>
                          <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                            {proposal.reorderLevel}
                          </dd>
                        </div>
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'CREATE_CUSTOMER' || proposal.kind === 'UPDATE_CUSTOMER' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">Credit Limit</span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {formatInr(proposal.creditLimitInr)}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Customer</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.name}</dd>
                        </div>
                        {proposal.shopName ? (
                          <div className="flex items-center justify-between gap-2">
                            <dt className="font-body text-body-md text-light-on-surface-variant">Shop Name</dt>
                            <dd className="font-label text-label-lg text-light-on-surface">{proposal.shopName}</dd>
                          </div>
                        ) : null}
                        {proposal.phone ? (
                          <div className="flex items-center justify-between gap-2">
                            <dt className="font-body text-body-md text-light-on-surface-variant">Phone</dt>
                            <dd className="font-mono text-mono-sm text-light-on-surface">{proposal.phone}</dd>
                          </div>
                        ) : null}
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'CREATE_SUPPLIER' ? (
                    <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                      <div className="flex items-center justify-between gap-2">
                        <dt className="font-body text-body-md text-light-on-surface-variant">Supplier</dt>
                        <dd className="font-label text-label-lg text-light-on-surface">{proposal.name}</dd>
                      </div>
                      {proposal.contactName ? (
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Contact</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.contactName}</dd>
                        </div>
                      ) : null}
                      {proposal.phone ? (
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Phone</dt>
                          <dd className="font-mono text-mono-sm text-light-on-surface">{proposal.phone}</dd>
                        </div>
                      ) : null}
                    </dl>
                  ) : null}

                  {proposal.kind === 'CANCEL_SALE' ? (
                    <>
                      <div className="flex items-center justify-between py-1">
                        <span className="font-body text-body-md text-light-on-surface-variant">Sale to Reverse</span>
                        <span className="font-display text-display-lg-mobile text-light-primary tabular-nums">
                          {formatInr(proposal.totalAmountInr)}
                        </span>
                      </div>
                      <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Bill Number</dt>
                          <dd className="font-mono text-mono-sm text-light-on-surface">{proposal.billNumber}</dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Customer</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.customerLabel}</dd>
                        </div>
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Reason</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.reason}</dd>
                        </div>
                      </dl>
                    </>
                  ) : null}

                  {proposal.kind === 'APPROVAL_DECISION' ? (
                    <dl className="flex flex-col gap-2.5 pt-2 border-t border-light-outline-variant">
                      <div className="flex items-center justify-between gap-2">
                        <dt className="font-body text-body-md text-light-on-surface-variant">Request</dt>
                        <dd className="font-label text-label-lg text-light-on-surface">{proposal.title}</dd>
                      </div>
                      <div className="flex items-center justify-between gap-2">
                        <dt className="font-body text-body-md text-light-on-surface-variant">Decision</dt>
                        <dd className="font-label text-label-lg text-light-primary">{proposal.decision}</dd>
                      </div>
                      {proposal.amountInr != null ? (
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Amount</dt>
                          <dd className="font-label text-label-lg text-light-on-surface tabular-nums">
                            {formatInr(proposal.amountInr)}
                          </dd>
                        </div>
                      ) : null}
                      {proposal.reason ? (
                        <div className="flex items-center justify-between gap-2">
                          <dt className="font-body text-body-md text-light-on-surface-variant">Reason</dt>
                          <dd className="font-label text-label-lg text-light-on-surface">{proposal.reason}</dd>
                        </div>
                      ) : null}
                    </dl>
                  ) : null}
                </section>

                {error ? <ErrorBanner message={error} onRetry={handleConfirm} /> : null}

                {persisted?.kind === 'SALE' && persisted.response.status === 'COMPLETED' ? (
                  <SuccessBanner
                    message={`Sale ${persisted.response.billNumber} persisted (${formatInr(persisted.response.totalAmountInr)}).`}
                    action={
                      <Link to="/sales" className="font-label text-label-lg underline shrink-0">
                        View Sales
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'PAYMENT' ? (
                  <SuccessBanner
                    message={`Payment recorded (TX ${persisted.response.transactionId.slice(0, 8)}). Remaining outstanding: ${formatInr(persisted.response.remainingOutstanding)}.`}
                    action={
                      <Link to="/udhaar" className="font-label text-label-lg underline shrink-0">
                        View Udhaar
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'STOCK_ADJUSTMENT' ? (
                  <SuccessBanner
                    message={`Updated stock for ${persisted.response.name}: ${persisted.response.stockQty} ${persisted.response.unitLabel}.`}
                    action={
                      <Link to="/inventory" className="font-label text-label-lg underline shrink-0">
                        View Inventory
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'PURCHASE_ORDER' && !isPendingApproval ? (
                  <SuccessBanner
                    message={`Purchase order ${persisted.response.poNumber} confirmed (${formatInr(persisted.response.estimatedTotalInr)}).`}
                    action={
                      <Link to="/purchase-orders" className="font-label text-label-lg underline shrink-0">
                        View POs
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'CREATE_PRODUCT' || persisted?.kind === 'UPDATE_PRODUCT' ? (
                  <SuccessBanner
                    message={`Saved product ${persisted.response.name} (${formatInr(persisted.response.unitPriceInr)}).`}
                    action={
                      <Link to="/inventory" className="font-label text-label-lg underline shrink-0">
                        View Inventory
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'CREATE_CUSTOMER' || persisted?.kind === 'UPDATE_CUSTOMER' ? (
                  <SuccessBanner
                    message={`Saved customer ${persisted.response.name} (Limit ${formatInr(persisted.response.creditLimitInr)}).`}
                    action={
                      <Link to="/udhaar" className="font-label text-label-lg underline shrink-0">
                        View Udhaar
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'CREATE_SUPPLIER' ? (
                  <SuccessBanner
                    message={`Saved supplier ${persisted.response.name}.`}
                    action={
                      <Link to="/purchase-orders" className="font-label text-label-lg underline shrink-0">
                        View POs
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'CANCEL_SALE' ? (
                  <SuccessBanner
                    message={`Cancelled sale ${persisted.response.sale.billNumber}. Restored ${persisted.response.restoredUnitsCount} item units.`}
                    action={
                      <Link to="/sales" className="font-label text-label-lg underline shrink-0">
                        View Sales
                      </Link>
                    }
                  />
                ) : null}

                {persisted?.kind === 'APPROVAL_DECISION' ? (
                  <SuccessBanner
                    message={`Approval ${persisted.response.status}: ${persisted.response.title}.`}
                    action={
                      <Link to="/approvals" className="font-label text-label-lg underline shrink-0">
                        View Approvals
                      </Link>
                    }
                  />
                ) : null}

                {isPendingApproval ? (
                  <div className="rounded-lg bg-warning-container text-on-warning-container p-4 flex items-center justify-between gap-3">
                    <div className="flex items-center gap-2.5">
                      <span className="material-symbols-outlined text-[22px]" aria-hidden="true">
                        verified_user
                      </span>
                      <p className="font-label text-label-lg">
                        Threshold exceeded. Escalated to Approval Center for owner decision.
                      </p>
                    </div>
                    <Link to="/approvals" className="font-label text-label-lg underline shrink-0">
                      Open Approvals
                    </Link>
                  </div>
                ) : null}
                {!persisted && finalizedDraftStatus ? (
                  <div
                    role="status"
                    aria-live="polite"
                    className="rounded-lg bg-light-surface-container-low border border-light-outline-variant p-4 flex items-center justify-between gap-3"
                  >
                    <p className="font-body text-body-md text-light-on-surface">
                      This draft is finalized ({finalizedDraftStatus}) and opened in read-only mode. No duplicate
                      transaction will be created.
                    </p>
                  </div>
                ) : null}
              </div>

              <footer className="flex flex-col gap-3 pb-4">
                {!persisted && !finalizedDraftStatus ? (
                  <>
                    <button
                      type="button"
                      disabled={submitting || cancelling}
                      onClick={() => void handleConfirm()}
                      className="w-full min-h-[52px] px-6 py-3.5 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:opacity-60 font-label text-label-lg transition-colors duration-state-change"
                    >
                      {submitting
                        ? 'Persisting to Backend...'
                        : proposal.kind === 'SALE'
                          ? `Confirm ${formatInr(proposal.estimatedTotalInr)} Sale`
                          : proposal.kind === 'PAYMENT'
                            ? `Confirm ${formatInr(proposal.paymentAmount)} Payment`
                            : proposal.kind === 'CREDIT'
                              ? `Confirm ${formatInr(proposal.creditAmount)} Credit`
                              : proposal.kind === 'STOCK_ADJUSTMENT'
                                ? 'Confirm Stock Adjustment'
                                : proposal.kind === 'CREATE_PRODUCT'
                                  ? `Confirm Add ${proposal.name}`
                                  : proposal.kind === 'UPDATE_PRODUCT'
                                    ? `Confirm Update ${proposal.name}`
                                    : proposal.kind === 'CREATE_CUSTOMER'
                                      ? `Confirm Add ${proposal.name}`
                                      : proposal.kind === 'UPDATE_CUSTOMER'
                                        ? `Confirm Update ${proposal.name}`
                                        : proposal.kind === 'CREATE_SUPPLIER'
                                          ? `Confirm Add ${proposal.name}`
                                          : proposal.kind === 'CANCEL_SALE'
                                            ? `Confirm Cancel ${proposal.billNumber}`
                                            : proposal.kind === 'APPROVAL_DECISION'
                                              ? `Confirm ${proposal.decision === 'APPROVE' ? 'Approve' : 'Reject'}`
                                              : `Confirm ${formatInr(proposal.estimatedTotalInr)} Purchase Order`}
                    </button>
                    <button
                      type="button"
                      disabled={submitting || cancelling}
                      onClick={() => void handleCancel()}
                      className="w-full min-h-[48px] px-6 py-3 rounded-full bg-light-surface-container-lowest text-light-on-surface border border-light-outline-variant hover:bg-light-surface-container-low inline-flex items-center justify-center font-label text-label-lg"
                    >
                      {cancelling ? 'Cancelling...' : 'Cancel'}
                    </button>
                  </>
                ) : (
                  <Link
                    to={
                      !persisted && (finalizedDraftStatus === 'CANCELLED' || finalizedDraftStatus === 'REJECTED')
                        ? '/voice'
                        : proposal.kind === 'SALE' || proposal.kind === 'CANCEL_SALE'
                          ? '/sales'
                          : proposal.kind === 'STOCK_ADJUSTMENT' ||
                              proposal.kind === 'CREATE_PRODUCT' ||
                              proposal.kind === 'UPDATE_PRODUCT'
                            ? '/inventory'
                            : proposal.kind === 'PURCHASE_ORDER' || proposal.kind === 'CREATE_SUPPLIER'
                              ? '/purchase-orders'
                              : proposal.kind === 'APPROVAL_DECISION'
                                ? '/approvals'
                                : '/udhaar'
                    }
                    className="w-full min-h-[48px] px-6 py-3 rounded-full bg-light-primary text-light-on-primary inline-flex items-center justify-center font-label text-label-lg"
                  >
                    Done
                  </Link>
                )}
              </footer>
            </>
          )}
        </main>
      </div>
    </div>
  );
}
