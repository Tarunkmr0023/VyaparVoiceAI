import { useCallback, useEffect, useRef, useState } from 'react';
import { useStore } from '../../app/StoreContext';
import { EmptyStateCard, ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { FlowHeader } from '../../components/layout/FlowHeader';
import { ApiClientError, getErrorMessage } from '../../services/apiClient';
import { approvalApi } from '../../services/vyaparApi';
import type { ApprovalResponse } from '../../types/api';
import { formatDateTime, formatInr } from '../../utils/format';

export function ApprovalCenterPage() {
  const { refreshPendingApprovals } = useStore();

  const [statusFilter, setStatusFilter] = useState<'PENDING' | 'APPROVED' | 'REJECTED' | 'ALL'>('PENDING');
  const [approvals, setApprovals] = useState<ApprovalResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [reasonsById, setReasonsById] = useState<Record<string, string>>({});
  const [busyId, setBusyId] = useState<string | null>(null);
  const [decisionError, setDecisionError] = useState<string | null>(null);
  const [decisionSuccess, setDecisionSuccess] = useState<string | null>(null);

  const inFlightIdsRef = useRef<Set<string>>(new Set());
  const latestLoadSeqRef = useRef(0);

  const loadApprovals = useCallback(async () => {
    const reqSeq = ++latestLoadSeqRef.current;
    setLoading(true);
    setError(null);
    try {
      const list = await approvalApi.list(statusFilter);
      if (reqSeq === latestLoadSeqRef.current) {
        setApprovals(list);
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
    void loadApprovals();
  }, [loadApprovals]);

  async function handleApprove(approval: ApprovalResponse) {
    if (approval.status !== 'PENDING' || inFlightIdsRef.current.has(approval.id)) {
      return;
    }
    inFlightIdsRef.current.add(approval.id);
    setDecisionError(null);
    setDecisionSuccess(null);
    setBusyId(approval.id);
    try {
      const updated = await approvalApi.approve(approval.id, reasonsById[approval.id]?.trim());
      setDecisionSuccess(`Approved ${updated.requestType} (${updated.title}) for ${formatInr(updated.amountInr)}.`);
      await Promise.all([loadApprovals(), refreshPendingApprovals()]);
    } catch (err) {
      if (err instanceof ApiClientError && err.status === 409) {
        await Promise.all([loadApprovals(), refreshPendingApprovals()]);
        setDecisionError(
          `This request was already decided in another session (${getErrorMessage(err)}). Latest status refreshed.`
        );
      } else {
        setDecisionError(getErrorMessage(err));
      }
    } finally {
      inFlightIdsRef.current.delete(approval.id);
      setBusyId(null);
    }
  }

  async function handleReject(approval: ApprovalResponse) {
    if (approval.status !== 'PENDING' || inFlightIdsRef.current.has(approval.id)) {
      return;
    }
    setDecisionError(null);
    setDecisionSuccess(null);
    const reason = reasonsById[approval.id]?.trim() ?? '';
    if (!reason) {
      setDecisionError('Please enter a rejection reason before rejecting.');
      return;
    }

    inFlightIdsRef.current.add(approval.id);
    setBusyId(approval.id);
    try {
      const updated = await approvalApi.reject(approval.id, reason);
      setDecisionSuccess(`Rejected ${updated.requestType} (${updated.title}).`);
      await Promise.all([loadApprovals(), refreshPendingApprovals()]);
    } catch (err) {
      if (err instanceof ApiClientError && err.status === 409) {
        await Promise.all([loadApprovals(), refreshPendingApprovals()]);
        setDecisionError(
          `This request was already decided in another session (${getErrorMessage(err)}). Latest status refreshed.`
        );
      } else {
        setDecisionError(getErrorMessage(err));
      }
    } finally {
      inFlightIdsRef.current.delete(approval.id);
      setBusyId(null);
    }
  }

  const pendingCount = approvals.filter((a) => a.status === 'PENDING').length;

  return (
    <AppShell
      showBottomNav={false}
      customHeader={
        <FlowHeader
          title="Approval Center"
          backTo="/"
          backLabel="Back to Home Dashboard"
          rightSlot={<StatusBadge tone="secondary">{pendingCount} Pending</StatusBadge>}
        />
      }
    >
      <div className="px-4 py-4 flex flex-col gap-4">
        <p className="font-body text-body-md text-light-on-surface-variant">
          High-value purchase orders and Udhaar credit-limit overrides require store owner approval before execution.
        </p>

        {/* Status Filter */}
        <div className="flex flex-wrap gap-2">
          {(['PENDING', 'APPROVED', 'REJECTED', 'ALL'] as const).map((st) => (
            <button
              key={st}
              type="button"
              onClick={() => setStatusFilter(st)}
              className={`min-h-[38px] px-4 rounded-full font-label text-label-sm border transition-colors duration-state-change ${
                statusFilter === st
                  ? 'bg-light-primary text-light-on-primary border-light-primary'
                  : 'bg-light-surface-container-lowest text-light-on-surface-variant border-light-outline-variant'
              }`}
            >
              {st}
            </button>
          ))}
        </div>

        {decisionError ? <ErrorBanner message={decisionError} /> : null}
        {decisionSuccess ? <SuccessBanner message={decisionSuccess} /> : null}

        {loading ? <LoadingCard message="Loading approval requests..." /> : null}
        {error ? <ErrorBanner message={error} onRetry={loadApprovals} /> : null}

        {!loading && !error && approvals.length === 0 ? (
          <EmptyStateCard
            icon="verified_user"
            title={`No ${statusFilter === 'ALL' ? '' : statusFilter.toLowerCase() + ' '}approvals`}
            description="High-value purchase orders or credit-limit overrides will appear here when owner approval is required."
          />
        ) : null}

        {!loading && !error && approvals.length > 0 ? (
          <div className="flex flex-col gap-3">
            {approvals.map((approval) => {
              const isPending = approval.status === 'PENDING';
              const isBusy = busyId === approval.id;
              return (
                <article
                  key={approval.id}
                  className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3"
                >
                  <header className="flex items-start justify-between gap-2">
                    <div className="flex flex-col gap-0.5">
                      <span className="font-label text-label-sm text-on-warning-container">
                        {approval.requestType === 'PURCHASE_ORDER'
                          ? 'High-Value Purchase Order'
                          : 'Udhaar Credit-Limit Override'}
                      </span>
                      <h2 className="font-title text-title-md text-light-on-surface">{approval.title}</h2>
                    </div>
                    <StatusBadge
                      tone={
                        approval.status === 'APPROVED'
                          ? 'success'
                          : approval.status === 'REJECTED'
                            ? 'error'
                            : 'warning'
                      }
                    >
                      {approval.status}
                    </StatusBadge>
                  </header>

                  <div className="rounded-md bg-light-surface-container-low p-3 flex flex-col gap-1">
                    <div className="flex items-center justify-between">
                      <span className="font-body text-body-md text-light-on-surface-variant">
                        Requested Amount (Limit {formatInr(approval.limitInr)})
                      </span>
                      <span className="font-headline text-headline-md text-light-on-surface tabular-nums">
                        {formatInr(approval.amountInr)}
                      </span>
                    </div>
                    {approval.subtitle ? (
                      <p className="font-body text-body-md text-light-on-surface-variant">{approval.subtitle}</p>
                    ) : null}
                  </div>

                  {approval.voiceTranscript ? (
                    <p className="font-body text-body-md text-light-on-surface-variant">
                      Note: &quot;{approval.voiceTranscript}&quot;
                    </p>
                  ) : null}

                  <span className="font-label text-label-sm text-light-outline">
                    Created {formatDateTime(approval.createdAt)}
                    {approval.decidedAt ? ` • Decided by ${approval.decidedBy} (${formatDateTime(approval.decidedAt)})` : ''}
                  </span>

                  {approval.decisionReason && !isPending ? (
                    <p className="font-body text-body-md text-light-on-surface-variant">
                      Decision note: {approval.decisionReason}
                    </p>
                  ) : null}

                  {isPending ? (
                    <div className="flex flex-col gap-2 pt-1">
                      <label className="flex flex-col gap-1">
                        <span className="font-label text-label-sm text-light-on-surface-variant">
                          Decision reason (required for rejection)
                        </span>
                        <input
                          type="text"
                          value={reasonsById[approval.id] ?? ''}
                          onChange={(e) =>
                            setReasonsById((prev) => ({ ...prev, [approval.id]: e.target.value }))
                          }
                          placeholder="e.g., Approved for festival demand / Sufficient stock"
                          className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                        />
                      </label>
                      <footer className="flex items-center gap-2 pt-1">
                        <button
                          type="button"
                          disabled={isBusy}
                          onClick={() => void handleApprove(approval)}
                          className="flex-1 min-h-[48px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
                        >
                          {isBusy
                            ? 'Processing...'
                            : approval.requestType === 'PURCHASE_ORDER'
                              ? 'Approve Order'
                              : 'Approve Override'}
                        </button>
                        <button
                          type="button"
                          disabled={isBusy}
                          onClick={() => void handleReject(approval)}
                          className="min-h-[48px] px-4 rounded-full bg-light-surface-container-low text-light-error border border-light-outline-variant font-label text-label-lg disabled:opacity-60"
                        >
                          Reject
                        </button>
                      </footer>
                    </div>
                  ) : null}
                </article>
              );
            })}
          </div>
        ) : null}
      </div>
    </AppShell>
  );
}
