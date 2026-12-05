import { useCallback, useEffect, useState } from 'react';
import { EmptyStateCard, ErrorBanner, LoadingCard } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { FlowHeader } from '../../components/layout/FlowHeader';
import { getErrorMessage } from '../../services/apiClient';
import { activityApi } from '../../services/vyaparApi';
import type { ActivityLogResponse, AiTelemetrySummaryResponse } from '../../types/api';
import { formatDateTime, formatInr } from '../../utils/format';

function formatTelemetryCostLabel(log: AiTelemetrySummaryResponse['recentLogs'][number]): string {
  if (!log.isAiAction) {
    return 'Deterministic REST event (no LLM usage)';
  }
  if (!log.usageAvailable || log.totalTokens == null) {
    return 'Usage unavailable';
  }
  if (log.costEstimateType === 'EXACT' && log.estimatedCostInr != null) {
    return `${log.totalTokens.toLocaleString('en-IN')} tokens (~${formatInr(log.estimatedCostInr)} exact est.)`;
  }
  if (
    log.costEstimateAvailable &&
    log.costEstimateType === 'RANGE' &&
    log.estimatedCostLowerInr != null &&
    log.estimatedCostUpperInr != null
  ) {
    return `${log.totalTokens.toLocaleString('en-IN')} tokens (~${formatInr(log.estimatedCostLowerInr)}–${formatInr(
      log.estimatedCostUpperInr
    )} est. range)`;
  }
  return `${log.totalTokens.toLocaleString('en-IN')} tokens (cost unavailable)`;
}

export function ActivityAnalyticsPage() {
  const [events, setEvents] = useState<ActivityLogResponse[]>([]);
  const [telemetry, setTelemetry] = useState<AiTelemetrySummaryResponse | null>(null);
  const [entityFilter, setEntityFilter] = useState<string>('ALL');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadActivity = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [page, aiSummary] = await Promise.all([
        activityApi.list({
          entityType: entityFilter === 'ALL' ? undefined : entityFilter,
          page: 0,
          size: 30,
        }),
        activityApi.getAiTelemetry(),
      ]);
      setEvents(page.content);
      setTelemetry(aiSummary);
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [entityFilter]);

  useEffect(() => {
    void loadActivity();
  }, [loadActivity]);

  return (
    <AppShell
      showBottomNav={false}
      customHeader={<FlowHeader title="Activity & AI Cost" backTo="/" backLabel="Back to Home Dashboard" />}
    >
      <div className="px-4 py-4 flex flex-col gap-5">
        {/* Live Gemini AI Telemetry & Cost Analytics */}
        <section
          aria-label="AI Cost & Latency Analytics"
          className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3"
        >
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <h2 className="font-headline text-headline-md text-light-on-surface">
              AI Cost &amp; Latency Analytics
            </h2>
            <div className="flex items-center gap-2 flex-wrap">
              {telemetry ? (
                <StatusBadge
                  tone={telemetry.pricingRates.billingTier === 'FREE_TIER' ? 'neutral' : 'warning'}
                  icon="payments"
                >
                  {telemetry.pricingRates.billingTier === 'FREE_TIER' ? 'Free Tier' : 'Standard Paid Tier Est.'}
                </StatusBadge>
              ) : null}
              {telemetry ? (
                <StatusBadge tone={telemetry.geminiConfigured ? 'success' : 'warning'} icon="graphic_eq">
                  {telemetry.geminiConfigured ? telemetry.configuredModelId : 'Gemini Key Not Configured'}
                </StatusBadge>
              ) : null}
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-4 gap-2 pt-1">
            <div className="rounded-md bg-light-surface-container-low border border-light-outline-variant p-3 flex flex-col gap-1">
              <span className="font-label text-label-sm text-light-on-surface-variant">AI Actions</span>
              <span className="font-title text-title-md text-light-on-surface tabular-nums">
                {telemetry ? telemetry.totalActions : '—'}
              </span>
              {telemetry ? (
                <span className="font-mono text-mono-sm text-light-outline">
                  {telemetry.successCount} ok / {telemetry.failedCount} failed
                  {telemetry.nonAiEventCount > 0 ? ` • ${telemetry.nonAiEventCount} non-AI` : ''}
                </span>
              ) : null}
            </div>

            <div className="rounded-md bg-light-surface-container-low border border-light-outline-variant p-3 flex flex-col gap-1">
              <span className="font-label text-label-sm text-light-on-surface-variant">Avg First Response</span>
              <span className="font-title text-title-md text-light-on-surface tabular-nums">
                {telemetry?.measuredAvgFirstResponseLatencyMs != null
                  ? `${telemetry.measuredAvgFirstResponseLatencyMs} ms`
                  : 'Not measured yet'}
              </span>
              {telemetry?.measuredAvgToolLatencyMs != null ? (
                <span className="font-mono text-mono-sm text-light-outline">
                  Tool avg: {telemetry.measuredAvgToolLatencyMs} ms
                </span>
              ) : null}
            </div>

            <div className="rounded-md bg-light-surface-container-low border border-light-outline-variant p-3 flex flex-col gap-1">
              <span className="font-label text-label-sm text-light-on-surface-variant">Token Usage</span>
              <span className="font-title text-title-md text-light-on-surface tabular-nums">
                {telemetry?.totalTokens != null ? telemetry.totalTokens.toLocaleString('en-IN') : 'Unavailable'}
              </span>
              {telemetry?.totalInputTokens != null || telemetry?.totalOutputTokens != null ? (
                <span className="font-mono text-mono-sm text-light-outline">
                  In {(telemetry.totalInputTokens ?? 0).toLocaleString('en-IN')} / Out{' '}
                  {(telemetry.totalOutputTokens ?? 0).toLocaleString('en-IN')}
                </span>
              ) : null}
              {telemetry && telemetry.usageAvailableCount > 0 ? (
                <span className="font-mono text-mono-sm text-light-outline">
                  {telemetry.modalityBreakdownAvailableCount === telemetry.usageAvailableCount
                    ? `Modality complete (${telemetry.modalityBreakdownAvailableCount}/${telemetry.usageAvailableCount})`
                    : `Modality incomplete (${telemetry.modalityBreakdownAvailableCount}/${telemetry.usageAvailableCount})`}
                </span>
              ) : null}
            </div>

            <div className="rounded-md bg-light-surface-container-low border border-light-outline-variant p-3 flex flex-col gap-1">
              <div className="flex items-center justify-between gap-1">
                <span className="font-label text-label-sm text-light-on-surface-variant">Estimated AI Cost</span>
                {telemetry?.costEstimateAvailable ? (
                  <span className="font-mono text-[11px] text-light-outline">
                    {telemetry.costEstimateType === 'EXACT' ? 'Exact Est.' : 'Est. Range'}
                  </span>
                ) : null}
              </div>
              <span className="font-title text-title-md text-light-primary tabular-nums">
                {!telemetry || !telemetry.costEstimateAvailable
                  ? 'Unavailable'
                  : telemetry.costEstimateType === 'EXACT' && telemetry.estimatedTotalCostInr != null
                    ? `${formatInr(telemetry.estimatedTotalCostInr)} (est.)`
                    : telemetry.estimatedCostLowerInr != null && telemetry.estimatedCostUpperInr != null
                      ? `${formatInr(telemetry.estimatedCostLowerInr)} – ${formatInr(telemetry.estimatedCostUpperInr)}`
                      : 'Unavailable'}
              </span>
              {telemetry ? (
                <span className="font-mono text-mono-sm text-light-outline">
                  FX: {formatInr(telemetry.pricingRates.usdToInr)}/USD • In $
                  {telemetry.pricingRates.textInputUsdPer1mTokens}/${telemetry.pricingRates.audioInputUsdPer1mTokens}
                </span>
              ) : null}
            </div>
          </div>

          {telemetry?.costEstimateType === 'RANGE' ? (
            <div className="rounded-md bg-warning-container/40 border border-light-outline-variant px-3 py-2 text-body-sm text-light-on-surface">
              Modality details are incomplete. Cost is shown as an estimated range (text-only lower bound vs audio
              upper bound), not exact billing.
            </div>
          ) : null}

          {telemetry ? (
            <p className="font-body text-body-sm text-light-on-surface-variant">
              {telemetry.pricingRates.pricingSourceNote} Exchange rate assumption: 1 USD ={' '}
              {formatInr(telemetry.pricingRates.usdToInr)} (configurable).
            </p>
          ) : null}

          {telemetry && telemetry.recentLogs.length > 0 ? (
            <div className="flex flex-col gap-2 pt-2 border-t border-light-outline-variant">
              <span className="font-label text-label-sm text-light-on-surface-variant">
                Recent AI Voice &amp; Tool Telemetry ({telemetry.recentLogs.length})
              </span>
              {telemetry.recentLogs.slice(0, 6).map((log) => (
                <div
                  key={log.id}
                  className="rounded-md bg-light-surface-container-low border border-light-outline-variant p-3 flex items-start justify-between gap-2"
                >
                  <div className="flex flex-col gap-0.5 min-w-0">
                    <span className="font-label text-label-lg text-light-on-surface">{log.summaryTitle}</span>
                    <span className="font-mono text-mono-sm text-light-outline">
                      {formatDateTime(log.createdAt)} • {log.modelId ?? 'gateway'} • {formatTelemetryCostLabel(log)}
                    </span>
                  </div>
                  <StatusBadge tone={log.status === 'FAILED' ? 'error' : !log.isAiAction ? 'neutral' : 'success'}>
                    {!log.isAiAction ? 'REST' : log.status}
                  </StatusBadge>
                </div>
              ))}
            </div>
          ) : null}
        </section>

        {/* Live Business Audit Log */}
        <section aria-label="Business Audit Activity" className="flex flex-col gap-3">
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <h2 className="font-headline text-headline-md text-light-on-surface">
              Persisted Business Activity ({events.length})
            </h2>
          </div>

          <div className="flex flex-wrap gap-2">
            {['ALL', 'SALE', 'PRODUCT', 'UDHAAR_LEDGER', 'PURCHASE_ORDER', 'APPROVAL_REQUEST', 'VOICE_DRAFT', 'STORE'].map((ent) => (
              <button
                key={ent}
                type="button"
                onClick={() => setEntityFilter(ent)}
                className={`min-h-[36px] px-3 rounded-full font-label text-label-sm border transition-colors duration-state-change ${
                  entityFilter === ent
                    ? 'bg-light-primary text-light-on-primary border-light-primary'
                    : 'bg-light-surface-container-lowest text-light-on-surface-variant border-light-outline-variant'
                }`}
              >
                {ent}
              </button>
            ))}
          </div>

          {loading ? <LoadingCard message="Loading business audit events..." /> : null}
          {error ? <ErrorBanner message={error} onRetry={loadActivity} /> : null}

          {!loading && !error && events.length === 0 ? (
            <EmptyStateCard
              icon="history"
              title="No activity events recorded"
              description="Sales, stock adjustments, Udhaar payments, purchase orders, and approval decisions will appear here."
            />
          ) : null}

          {!loading && !error && events.length > 0 ? (
            <div className="flex flex-col gap-3">
              {events.map((ev) => (
                <article
                  key={ev.id}
                  className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-2"
                >
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex flex-col gap-0.5 min-w-0">
                      <h3 className="font-title text-title-md text-light-on-surface">
                        {ev.actionType} • {ev.entityType}
                      </h3>
                      <span className="font-label text-label-sm text-light-outline">
                        {formatDateTime(ev.createdAt)} • {ev.actor} ({ev.source})
                      </span>
                    </div>
                    <StatusBadge tone={ev.status === 'SUCCESS' ? 'success' : 'error'}>{ev.status}</StatusBadge>
                  </div>

                  <p className="font-body text-body-md text-light-on-surface-variant">{ev.summary}</p>

                  {ev.correlationId ? (
                    <span className="font-mono text-mono-sm text-light-outline truncate">
                      Correlation ID: {ev.correlationId}
                    </span>
                  ) : null}
                </article>
              ))}
            </div>
          ) : null}
        </section>
      </div>
    </AppShell>
  );
}
