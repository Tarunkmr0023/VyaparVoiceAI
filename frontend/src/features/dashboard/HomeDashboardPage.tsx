import { useCallback, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { useStore } from '../../app/StoreContext';
import { ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { useAsyncResource } from '../../hooks/useAsyncResource';
import {
  activityApi,
  approvalApi,
  productApi,
  purchaseOrderApi,
  salesApi,
  udhaarApi,
} from '../../services/vyaparApi';
import { formatDateTime, formatInr, getLocalTodayIsoRange } from '../../utils/format';

export function HomeDashboardPage() {
  const location = useLocation();
  const storeSavedMessage =
    typeof (location.state as { storeSavedMessage?: unknown } | null)?.storeSavedMessage === 'string'
      ? ((location.state as { storeSavedMessage: string }).storeSavedMessage)
      : null;
  const { store, error: storeError, refreshStore } = useStore();
  const [salesScope, setSalesScope] = useState<'TODAY' | 'TOTAL'>('TODAY');

  const loadDashboard = useCallback(async () => {
    const todayRange = salesScope === 'TODAY' ? getLocalTodayIsoRange() : null;
    const [salesPage, salesSummary, customersPage, lowStock, posPage, approvals, activityPage] = await Promise.all([
      salesApi.list({
        from: todayRange?.from,
        to: todayRange?.to,
        page: 0,
        size: 100,
      }),
      salesApi
        .summary(
          todayRange
            ? { scope: 'TODAY', from: todayRange.from, to: todayRange.to, tz: todayRange.timeZone }
            : { scope: 'TOTAL' }
        )
        .catch(() => null),
      udhaarApi.listCustomers(0, 100),
      productApi.listLowStock(),
      purchaseOrderApi.list(undefined, 0, 100),
      approvalApi.list('PENDING'),
      activityApi.list({ page: 0, size: 1 }),
    ]);

    const completedSales = salesPage.content.filter((s) => s.status === 'COMPLETED');
    const hasAuthoritativeSummary =
      salesSummary !== null && typeof salesSummary.completedSalesTotalInr === 'number';
    const salesCount =
      hasAuthoritativeSummary && typeof salesSummary.completedSalesCount === 'number'
        ? salesSummary.completedSalesCount
        : completedSales.length;
    const totalSalesAmount = hasAuthoritativeSummary
      ? Number(salesSummary.completedSalesTotalInr)
      : completedSales.reduce((sum, s) => sum + Number(s.totalAmountInr), 0);

    const customersDue = customersPage.content.filter((c) => Number(c.currentBalanceInr) > 0);
    const totalUdhaarAmount = customersPage.content.reduce((sum, c) => sum + Number(c.currentBalanceInr), 0);

    const draftPos = posPage.content.filter((po) => po.status === 'DRAFT' || po.status === 'PENDING_APPROVAL');
    const draftPosEstimate = draftPos.reduce((sum, po) => sum + Number(po.estimatedTotalInr), 0);

    return {
      salesCount,
      totalSalesAmount,
      customersDueCount: customersDue.length,
      totalUdhaarAmount,
      lowStock,
      draftPosCount: draftPos.length,
      draftPosEstimate,
      pendingApprovals: approvals,
      latestActivity: activityPage.content[0] ?? null,
    };
  }, [salesScope]);

  const { data, loading, error, reload } = useAsyncResource(loadDashboard, [salesScope]);

  return (
    <AppShell>
      <div className="px-4 py-4 flex flex-col gap-5">
        {storeSavedMessage ? <SuccessBanner message={storeSavedMessage} /> : null}
        {storeError ? <ErrorBanner message={storeError} onRetry={refreshStore} /> : null}

        {/* Primary Vyapar Teal Voice Hero Card */}
        <section className="rounded-xl bg-light-primary text-light-on-primary p-5 flex flex-col gap-4">
          <div className="flex items-start justify-between gap-3">
            <div className="flex flex-col gap-1">
              <span className="font-label text-label-sm text-light-inverse-primary">
                VyaparVoice Assistant {store ? `• ${store.name}` : ''}
              </span>
              <h1 className="font-headline text-headline-lg-mobile text-light-on-primary text-balance">
                Bolke bill, udhaar ya stock update karein
              </h1>
            </div>
            <Link
              to="/activity"
              aria-label="Activity and AI Cost"
              className="w-10 h-10 rounded-full bg-light-primary-container text-light-on-primary-container flex items-center justify-center shrink-0 hover:opacity-90 transition-opacity duration-state-change"
            >
              <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                insights
              </span>
            </Link>
          </div>

          <Link
            to="/voice"
            className="w-full inline-flex items-center justify-center gap-2.5 min-h-[52px] px-5 py-3 rounded-full bg-light-surface-container-lowest text-light-primary hover:bg-light-surface-container-low transition-colors duration-state-change font-label text-label-lg"
          >
            <span className="material-symbols-outlined material-symbols-filled text-[24px]" aria-hidden="true">
              mic
            </span>
            <span>Open Voice Assistant (Preview)</span>
          </Link>

          <div className="flex flex-wrap gap-2">
            <Link
              to="/voice/clarify"
              className="min-h-[36px] inline-flex items-center px-3 py-1.5 rounded-full bg-light-primary-container text-light-on-primary-container font-label text-label-sm hover:opacity-90"
            >
              Try Product Clarification (&quot;Maggi&quot;)
            </Link>
            <Link
              to="/sales?new=1"
              className="min-h-[36px] inline-flex items-center px-3 py-1.5 rounded-full bg-light-primary-container text-light-on-primary-container font-label text-label-sm hover:opacity-90"
            >
              + Quick Bill
            </Link>
          </div>
        </section>

        {loading ? <LoadingCard message="Loading live store metrics..." /> : null}
        {error ? <ErrorBanner message={error} onRetry={reload} /> : null}

        {data ? (
          <>
            <div className="flex items-center justify-between gap-2 flex-wrap">
              <h2 className="font-label text-label-lg text-light-on-surface-variant">Store Overview</h2>
              <div
                role="tablist"
                aria-label="Dashboard sales timeframe"
                className="inline-flex p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1"
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={salesScope === 'TODAY'}
                  onClick={() => setSalesScope('TODAY')}
                  className={`min-h-[34px] px-3 rounded-full font-label text-label-sm transition-colors duration-state-change ${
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
                  className={`min-h-[34px] px-3 rounded-full font-label text-label-sm transition-colors duration-state-change ${
                    salesScope === 'TOTAL'
                      ? 'bg-light-primary text-light-on-primary'
                      : 'text-light-on-surface-variant hover:bg-light-surface-container-high'
                  }`}
                >
                  Total Sales
                </button>
              </div>
            </div>

            {/* 2x2 Glanceable Business Metrics (100% live backend aggregates) */}
            <section aria-label="Store Summary" className="grid grid-cols-2 md:grid-cols-4 gap-3 items-stretch">
              <Link
                to="/sales"
                className="h-full rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col justify-between gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-label text-label-lg text-light-on-surface-variant">
                    {salesScope === 'TODAY' ? "Today's Sales" : 'Total Sales'}
                  </span>
                  <span className="material-symbols-outlined text-light-primary text-[20px]" aria-hidden="true">
                    payments
                  </span>
                </div>
                <div className="flex flex-col gap-0.5">
                  <p className="font-headline text-headline-lg-mobile text-light-on-surface tabular-nums">
                    {formatInr(data.totalSalesAmount)}
                  </p>
                  <span className="font-label text-label-sm text-on-success-container">
                    {data.salesCount} {data.salesCount === 1 ? 'bill' : 'bills'} recorded
                  </span>
                </div>
              </Link>

              <Link
                to="/udhaar"
                className="h-full rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col justify-between gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-label text-label-lg text-light-on-surface-variant">Pending Udhaar</span>
                  <span className="material-symbols-outlined text-light-secondary text-[20px]" aria-hidden="true">
                    account_balance_wallet
                  </span>
                </div>
                <div className="flex flex-col gap-0.5">
                  <p className="font-headline text-headline-lg-mobile text-light-secondary tabular-nums">
                    {formatInr(data.totalUdhaarAmount)}
                  </p>
                  <span className="font-label text-label-sm text-light-on-surface-variant">
                    {data.customersDueCount} {data.customersDueCount === 1 ? 'customer' : 'customers'} due
                  </span>
                </div>
              </Link>

              <Link
                to="/inventory?filter=low"
                className="h-full rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col justify-between gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-label text-label-lg text-light-on-surface-variant">Stock Alerts</span>
                  <span className="material-symbols-outlined text-warning text-[20px]" aria-hidden="true">
                    inventory_2
                  </span>
                </div>
                <div className="flex flex-col gap-0.5">
                  <p className="font-headline text-headline-lg-mobile text-light-on-surface tabular-nums">
                    {data.lowStock.length} {data.lowStock.length === 1 ? 'Item' : 'Items'}
                  </p>
                  <span className="font-label text-label-sm text-on-warning-container truncate">
                    {data.lowStock.length > 0
                      ? data.lowStock
                          .slice(0, 2)
                          .map((p) => p.name.split(' ')[0])
                          .join(' & ') + ' low'
                      : 'All stock healthy'}
                  </span>
                </div>
              </Link>

              <Link
                to="/purchase-orders"
                className="h-full rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col justify-between gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-label text-label-lg text-light-on-surface-variant">Purchase Orders</span>
                  <span className="material-symbols-outlined text-light-primary text-[20px]" aria-hidden="true">
                    local_shipping
                  </span>
                </div>
                <div className="flex flex-col gap-0.5">
                  <p className="font-headline text-headline-lg-mobile text-light-on-surface tabular-nums">
                    {data.draftPosCount} Open
                  </p>
                  <span className="font-label text-label-sm text-light-on-surface-variant tabular-nums">
                    Est. {formatInr(data.draftPosEstimate)}
                  </span>
                </div>
              </Link>
            </section>

            {/* Action Needed Section */}
            <section className="flex flex-col gap-3">
              <div className="flex items-center justify-between">
                <h2 className="font-headline text-headline-md text-light-on-surface">Needs Your Attention</h2>
                <Link to="/approvals" className="font-label text-label-lg text-light-primary hover:underline">
                  View all
                </Link>
              </div>

              <Link
                to="/approvals"
                className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex items-center justify-between gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
              >
                <div className="flex items-center gap-3 min-w-0">
                  <div className="w-10 h-10 rounded-full bg-warning-container text-on-warning-container flex items-center justify-center shrink-0">
                    <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                      verified_user
                    </span>
                  </div>
                  <div className="flex flex-col gap-0.5 min-w-0">
                    <h3 className="font-title text-title-md text-light-on-surface">
                      {data.pendingApprovals.length}{' '}
                      {data.pendingApprovals.length === 1 ? 'Approval Pending' : 'Approvals Pending'}
                    </h3>
                    <p className="font-body text-body-md text-light-on-surface-variant truncate">
                      {data.pendingApprovals.length > 0
                        ? data.pendingApprovals.map((a) => a.title).slice(0, 2).join(' & ')
                        : 'No pending owner approvals right now'}
                    </p>
                  </div>
                </div>
                <span className="material-symbols-outlined text-light-outline text-[22px] shrink-0" aria-hidden="true">
                  chevron_right
                </span>
              </Link>

              <Link
                to="/activity"
                className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex items-center justify-between gap-3 hover:bg-light-surface-container-low transition-colors duration-state-change"
              >
                <div className="flex items-center gap-3 min-w-0">
                  <div className="w-10 h-10 rounded-full bg-success-container text-on-success-container flex items-center justify-center shrink-0">
                    <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                      history
                    </span>
                  </div>
                  <div className="flex flex-col gap-0.5 min-w-0">
                    <h3 className="font-title text-title-md text-light-on-surface">Latest Activity</h3>
                    <p className="font-body text-body-md text-light-on-surface-variant truncate">
                      {data.latestActivity
                        ? `${data.latestActivity.summary} • ${formatDateTime(data.latestActivity.createdAt)}`
                        : 'No audit events recorded yet'}
                    </p>
                  </div>
                </div>
                {data.latestActivity ? (
                  <StatusBadge tone={data.latestActivity.status === 'SUCCESS' ? 'success' : 'error'}>
                    {data.latestActivity.status}
                  </StatusBadge>
                ) : (
                  <span className="material-symbols-outlined text-light-outline text-[22px] shrink-0" aria-hidden="true">
                    chevron_right
                  </span>
                )}
              </Link>
            </section>

            {/* Mobile Quick Navigation to Secondary Modules */}
            <section className="md:hidden flex flex-col gap-2">
              <h2 className="font-headline text-headline-md text-light-on-surface">More Modules</h2>
              <div className="grid grid-cols-3 gap-2">
                <Link
                  to="/purchase-orders"
                  className="min-h-[48px] rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-3 flex flex-col items-center justify-center gap-1 text-center hover:bg-light-surface-container-low"
                >
                  <span className="material-symbols-outlined text-light-primary text-[20px]" aria-hidden="true">
                    local_shipping
                  </span>
                  <span className="font-label text-label-sm">Orders</span>
                </Link>
                <Link
                  to="/approvals"
                  className="min-h-[48px] rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-3 flex flex-col items-center justify-center gap-1 text-center hover:bg-light-surface-container-low"
                >
                  <span className="material-symbols-outlined text-light-secondary text-[20px]" aria-hidden="true">
                    verified_user
                  </span>
                  <span className="font-label text-label-sm">Approvals</span>
                </Link>
                <Link
                  to="/activity"
                  className="min-h-[48px] rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-3 flex flex-col items-center justify-center gap-1 text-center hover:bg-light-surface-container-low"
                >
                  <span className="material-symbols-outlined text-light-primary text-[20px]" aria-hidden="true">
                    insights
                  </span>
                  <span className="font-label text-label-sm">Activity</span>
                </Link>
              </div>
            </section>
          </>
        ) : null}
      </div>
    </AppShell>
  );
}
