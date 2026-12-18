import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useStore } from '../../app/StoreContext';
import { EmptyStateCard, ErrorBanner, LoadingCard, SuccessBanner } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { AppShell } from '../../components/layout/AppShell';
import { getErrorMessage } from '../../services/apiClient';
import { salesApi, udhaarApi } from '../../services/vyaparApi';
import type {
  BalanceResponse,
  CreditResponse,
  CustomerResponse,
  LedgerEntryResponse,
  PaymentReceiptResponse,
  ProposedTransaction,
} from '../../types/api';
import { createIdempotencyKey, formatDateTime, formatInr, parseOptionalTenDigitPhone } from '../../utils/format';

export function UdhaarLedgerPage() {
  const navigate = useNavigate();
  const { refreshPendingApprovals } = useStore();

  const [customers, setCustomers] = useState<CustomerResponse[]>([]);
  const [recentPayments, setRecentPayments] = useState<LedgerEntryResponse[]>([]);
  const [searchQuery, setSearchQuery] = useState('');
  const [activeSearchTerm, setActiveSearchTerm] = useState('');
  const [currentPage, setCurrentPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [totalAccounts, setTotalAccounts] = useState(0);
  const [storeTotalPending, setStoreTotalPending] = useState<number | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  // Selected customer khata details
  const [selectedCustomer, setSelectedCustomer] = useState<CustomerResponse | null>(null);
  const [balance, setBalance] = useState<BalanceResponse | null>(null);
  const [ledger, setLedger] = useState<LedgerEntryResponse[]>([]);
  const [ledgerPage, setLedgerPage] = useState(0);
  const [ledgerHasMore, setLedgerHasMore] = useState(false);
  const [detailLoading, setDetailLoading] = useState(false);

  // Payment / Credit Entry state
  const [entryTab, setEntryTab] = useState<'payment' | 'credit'>('payment');
  const [amountInput, setAmountInput] = useState('');
  const [paymentMode, setPaymentMode] = useState<'CASH' | 'UPI' | 'BANK_TRANSFER'>('CASH');
  const [noteInput, setNoteInput] = useState('');
  const [idempotencyKey, setIdempotencyKey] = useState(() => createIdempotencyKey('udhaar'));

  const [submitting, setSubmitting] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);
  const [paymentReceipt, setPaymentReceipt] = useState<PaymentReceiptResponse | null>(null);
  const [creditOutcome, setCreditOutcome] = useState<CreditResponse | null>(null);

  // Add / Edit Customer form
  const [customerFormMode, setCustomerFormMode] = useState<'create' | 'edit' | null>(null);
  const [editingCustomerId, setEditingCustomerId] = useState<string | null>(null);
  const [custName, setCustName] = useState('');
  const [custShopName, setCustShopName] = useState('');
  const [custPhone, setCustPhone] = useState('');
  const [custCreditLimit, setCustCreditLimit] = useState('3500');
  const [savingCustomer, setSavingCustomer] = useState(false);
  const [customerFormError, setCustomerFormError] = useState<string | null>(null);
  const [customerBannerSuccess, setCustomerBannerSuccess] = useState<string | null>(null);
  const loadRequestSeqRef = useRef(0);

  const loadCustomers = useCallback(async (query: string, targetPage = 0) => {
    const reqSeq = ++loadRequestSeqRef.current;
    setLoading(true);
    setError(null);
    const trimmed = query.trim();
    try {
      if (trimmed) {
        const [customerList, recent] = await Promise.all([
          udhaarApi.searchCustomers(trimmed),
          udhaarApi.recentPayments(5),
        ]);
        if (reqSeq !== loadRequestSeqRef.current) return;
        setCustomers(customerList);
        setTotalAccounts(customerList.length);
        setTotalPages(1);
        setCurrentPage(0);
        setStoreTotalPending(null);
        setRecentPayments(recent);
      } else {
        const [pageRes, summaryRes, recent] = await Promise.all([
          udhaarApi.listCustomers(targetPage, 50),
          salesApi.summary().catch(() => null),
          udhaarApi.recentPayments(5),
        ]);
        if (reqSeq !== loadRequestSeqRef.current) return;
        setCustomers(pageRes.content);
        setTotalAccounts(
          typeof pageRes.totalElements === 'number' ? pageRes.totalElements : pageRes.content.length
        );
        setTotalPages(Math.max(1, typeof pageRes.totalPages === 'number' ? pageRes.totalPages : 1));
        setCurrentPage(typeof pageRes.number === 'number' ? pageRes.number : targetPage);
        setStoreTotalPending(
          summaryRes && typeof summaryRes.outstandingUdhaarTotalInr === 'number'
            ? Number(summaryRes.outstandingUdhaarTotalInr)
            : null
        );
        setRecentPayments(recent);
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
    const trimmed = searchQuery.trim();
    if (trimmed === activeSearchTerm) {
      return;
    }
    const timer = window.setTimeout(() => {
      setCurrentPage(0);
      setActiveSearchTerm(trimmed);
    }, 250);
    return () => window.clearTimeout(timer);
  }, [searchQuery, activeSearchTerm]);

  useEffect(() => {
    void loadCustomers(activeSearchTerm, currentPage);
  }, [activeSearchTerm, currentPage, loadCustomers]);

  async function selectCustomer(customer: CustomerResponse) {
    setSelectedCustomer(customer);
    setActionError(null);
    setPaymentReceipt(null);
    setCreditOutcome(null);
    setIdempotencyKey(createIdempotencyKey('udhaar'));
    setDetailLoading(true);
    try {
      const [bal, ledgerPageRes] = await Promise.all([
        udhaarApi.getBalance(customer.id),
        udhaarApi.getLedger(customer.id, 0, 50),
      ]);
      setBalance(bal);
      setLedger(ledgerPageRes.content);
      setLedgerPage(ledgerPageRes.number ?? 0);
      setLedgerHasMore((ledgerPageRes.number ?? 0) + 1 < (ledgerPageRes.totalPages ?? 1));
    } catch (err) {
      setActionError(getErrorMessage(err));
    } finally {
      setDetailLoading(false);
    }
  }

  async function handleLoadMoreLedger() {
    if (!selectedCustomer || !ledgerHasMore || detailLoading) return;
    const nextPage = ledgerPage + 1;
    setDetailLoading(true);
    try {
      const nextRes = await udhaarApi.getLedger(selectedCustomer.id, nextPage, 50);
      setLedger((prev) => [...prev, ...nextRes.content]);
      setLedgerPage(nextRes.number ?? nextPage);
      setLedgerHasMore((nextRes.number ?? nextPage) + 1 < (nextRes.totalPages ?? 1));
    } catch (err) {
      setActionError(getErrorMessage(err));
    } finally {
      setDetailLoading(false);
    }
  }

  function handleSearchSubmit(e: FormEvent) {
    e.preventDefault();
    setCurrentPage(0);
    setActiveSearchTerm(searchQuery.trim());
  }

  function rotateIdempotencyKey() {
    setIdempotencyKey(createIdempotencyKey('udhaar'));
    setActionError(null);
  }

  async function handleSubmitEntry(e: FormEvent) {
    e.preventDefault();
    if (!selectedCustomer) return;

    setActionError(null);
    setPaymentReceipt(null);
    setCreditOutcome(null);

    const amount = Number(amountInput);
    if (Number.isNaN(amount) || amount <= 0) {
      setActionError('Amount must be greater than zero.');
      return;
    }

    setSubmitting(true);
    try {
      if (entryTab === 'payment') {
        const receipt = await udhaarApi.recordPayment(
          selectedCustomer.id,
          {
            amountInr: amount,
            paymentMode,
            note: noteInput.trim() || undefined,
          },
          idempotencyKey
        );
        setPaymentReceipt(receipt);
      } else {
        const creditRes = await udhaarApi.recordCredit(
          selectedCustomer.id,
          {
            amountInr: amount,
            note: noteInput.trim() || undefined,
          },
          idempotencyKey
        );
        setCreditOutcome(creditRes);
      }
      setIdempotencyKey(createIdempotencyKey('udhaar'));
      setAmountInput('');
      setNoteInput('');
      await Promise.all([
        loadCustomers(activeSearchTerm, currentPage),
        selectCustomerAfterMutation(selectedCustomer.id),
        refreshPendingApprovals(),
      ]);
    } catch (err) {
      // Keep the same idempotencyKey so retrying the same operation is safe
      setActionError(getErrorMessage(err));
    } finally {
      setSubmitting(false);
    }
  }

  async function selectCustomerAfterMutation(customerId: string) {
    const [freshCustomer, bal, ledgerPageRes] = await Promise.all([
      udhaarApi.getCustomer(customerId),
      udhaarApi.getBalance(customerId),
      udhaarApi.getLedger(customerId, 0, 50),
    ]);
    setSelectedCustomer(freshCustomer);
    setBalance(bal);
    setLedger(ledgerPageRes.content);
    setLedgerPage(ledgerPageRes.number ?? 0);
    setLedgerHasMore((ledgerPageRes.number ?? 0) + 1 < (ledgerPageRes.totalPages ?? 1));
  }

  function handleReviewInConfirmation() {
    if (!selectedCustomer) return;
    const amount = Number(amountInput);
    if (Number.isNaN(amount) || amount <= 0) {
      setActionError('Enter a valid amount greater than zero first.');
      return;
    }

    const proposal: ProposedTransaction =
      entryTab === 'payment'
        ? {
            kind: 'PAYMENT',
            idempotencyKey,
            sourceLabel: 'Udhaar Ledger Entry',
            customerId: selectedCustomer.id,
            customerName: selectedCustomer.name,
            shopName: selectedCustomer.shopName,
            previousOutstanding: balance?.currentBalanceInr ?? selectedCustomer.currentBalanceInr,
            paymentAmount: amount,
            paymentMode,
            note: noteInput.trim() || undefined,
            returnTo: '/udhaar',
          }
        : {
            kind: 'CREDIT',
            idempotencyKey,
            sourceLabel: 'Udhaar Credit Entry',
            customerId: selectedCustomer.id,
            customerName: selectedCustomer.name,
            shopName: selectedCustomer.shopName,
            previousOutstanding: balance?.currentBalanceInr ?? selectedCustomer.currentBalanceInr,
            creditLimitInr: selectedCustomer.creditLimitInr,
            creditAmount: amount,
            note: noteInput.trim() || undefined,
            returnTo: '/udhaar',
          };

    navigate('/voice/confirm', { state: { proposal } });
  }

  function openCreateCustomer() {
    setCustomerFormMode('create');
    setEditingCustomerId(null);
    setCustName('');
    setCustShopName('');
    setCustPhone('');
    setCustCreditLimit('3500');
    setCustomerFormError(null);
    setCustomerBannerSuccess(null);
  }

  function openEditCustomer(customer: CustomerResponse) {
    setCustomerFormMode('edit');
    setEditingCustomerId(customer.id);
    setCustName(customer.name);
    setCustShopName(customer.shopName ?? '');
    setCustPhone(customer.phone ?? '');
    setCustCreditLimit(String(customer.creditLimitInr));
    setCustomerFormError(null);
    setCustomerBannerSuccess(null);
  }

  async function handleSaveCustomer(e: FormEvent) {
    e.preventDefault();
    setCustomerFormError(null);
    setCustomerBannerSuccess(null);

    if (!custName.trim()) {
      setCustomerFormError('Customer name is required.');
      return;
    }
    const phoneCheck = parseOptionalTenDigitPhone(custPhone);
    if (!phoneCheck.valid) {
      setCustomerFormError(phoneCheck.error);
      return;
    }
    const parsedLimit = custCreditLimit.trim() === '' ? 3500 : Number(custCreditLimit);
    if (Number.isNaN(parsedLimit) || parsedLimit < 0) {
      setCustomerFormError('Credit limit must be a non-negative amount.');
      return;
    }

    setSavingCustomer(true);
    try {
      if (customerFormMode === 'edit' && editingCustomerId) {
        const updated = await udhaarApi.updateCustomer(editingCustomerId, {
          name: custName.trim(),
          shopName: custShopName.trim() || undefined,
          phone: phoneCheck.phone,
          creditLimitInr: parsedLimit,
        });
        setCustomerFormMode(null);
        setEditingCustomerId(null);
        setCustomerBannerSuccess(`Updated customer ${updated.name}.`);
        await Promise.all([
          loadCustomers(activeSearchTerm, currentPage),
          selectedCustomer?.id === updated.id
            ? selectCustomerAfterMutation(updated.id)
            : Promise.resolve(),
        ]);
      } else {
        const created = await udhaarApi.createCustomer({
          name: custName.trim(),
          shopName: custShopName.trim() || undefined,
          phone: phoneCheck.phone,
          creditLimitInr: parsedLimit,
        });
        setCustomerFormMode(null);
        setCustomerBannerSuccess(`Added customer ${created.name}.`);
        await loadCustomers(activeSearchTerm, currentPage);
        await selectCustomer(created);
      }
    } catch (err) {
      setCustomerFormError(getErrorMessage(err));
    } finally {
      setSavingCustomer(false);
    }
  }

  const totalPending =
    storeTotalPending !== null
      ? storeTotalPending
      : customers.reduce((sum, c) => sum + Number(c.currentBalanceInr), 0);

  const customerFormElement = customerFormMode ? (
    <form
      onSubmit={handleSaveCustomer}
      className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3"
    >
      <h2 className="font-headline text-headline-md text-light-on-surface">
        {customerFormMode === 'edit' ? 'Edit Customer Details' : 'Add New Customer'}
      </h2>
      {customerFormError ? <ErrorBanner message={customerFormError} /> : null}
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
        <label className="flex flex-col gap-1">
          <span className="font-label text-label-sm">Customer Name</span>
          <input
            type="text"
            required
            maxLength={120}
            value={custName}
            onChange={(e) => setCustName(e.target.value)}
            placeholder="Ramesh Sharma"
            className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
          />
        </label>
        <label className="flex flex-col gap-1">
          <span className="font-label text-label-sm">Shop / Business Name</span>
          <input
            type="text"
            maxLength={160}
            value={custShopName}
            onChange={(e) => setCustShopName(e.target.value)}
            placeholder="Sharma Stores"
            className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
          />
        </label>
        <div className="flex flex-col gap-1">
          <label className="flex flex-col gap-1">
            <span className="font-label text-label-sm">Phone Number</span>
            <input
              type="tel"
              inputMode="numeric"
              maxLength={10}
              value={custPhone}
              onChange={(e) => setCustPhone(e.target.value)}
              placeholder="9811244019"
              className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
            />
          </label>
          <span className="font-body text-body-sm text-light-on-surface-variant">
            10 digits only (no +91 or prefix)
          </span>
        </div>
        <label className="flex flex-col gap-1">
          <span className="font-label text-label-sm">Credit Limit (₹)</span>
          <input
            type="number"
            step="0.01"
            min="0"
            required={customerFormMode === 'edit'}
            value={custCreditLimit}
            onChange={(e) => setCustCreditLimit(e.target.value)}
            className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
          />
        </label>
      </div>
      <div className="flex items-center gap-2">
        <button
          type="submit"
          disabled={savingCustomer}
          className="min-h-[48px] px-6 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
        >
          {savingCustomer
            ? 'Saving...'
            : customerFormMode === 'edit'
              ? 'Save Customer Changes'
              : 'Create Customer'}
        </button>
        <button
          type="button"
          onClick={() => {
            setCustomerFormMode(null);
            setEditingCustomerId(null);
          }}
          className="min-h-[44px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm"
        >
          Cancel
        </button>
      </div>
    </form>
  ) : null;

  return (
    <AppShell subtitle="Udhaar Khata">
      <div className="px-4 py-4 flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h1 className="font-headline text-headline-lg-mobile text-light-on-surface">Udhaar Ledger</h1>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => (customerFormMode ? setCustomerFormMode(null) : openCreateCustomer())}
              className="min-h-[40px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-sm inline-flex items-center gap-1"
            >
              <span>{customerFormMode ? 'Close' : '+ Add Customer'}</span>
            </button>
            <Link
              to="/approvals"
              className="min-h-[40px] px-4 rounded-full bg-light-surface-container-lowest border border-light-outline-variant font-label text-label-sm inline-flex items-center gap-1.5 text-light-secondary"
            >
              <span className="material-symbols-outlined text-[16px]" aria-hidden="true">
                verified_user
              </span>
              <span>Credit Overrides</span>
            </Link>
          </div>
        </div>

        {customerBannerSuccess ? <SuccessBanner message={customerBannerSuccess} /> : null}

        {customerFormMode === 'create' ? customerFormElement : null}

        {/* Summary Card */}
        <section className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex items-center justify-between gap-3">
          <div>
            <span className="font-label text-label-sm text-light-on-surface-variant">
              {activeSearchTerm ? 'Matched Accounts Pending' : 'Total Pending Udhaar'}
            </span>
            <p className="font-display text-display-lg-mobile text-light-secondary tabular-nums">
              {formatInr(totalPending)}
            </p>
          </div>
          <div className="text-right">
            <span className="font-label text-label-sm text-light-outline">
              {totalAccounts} {totalAccounts === 1 ? 'account' : 'accounts'}
            </span>
          </div>
        </section>

        {/* Search Customers */}
        <form onSubmit={handleSearchSubmit} className="flex gap-2">
          <div className="relative flex-1 flex items-center">
            <span aria-hidden="true" className="material-symbols-outlined absolute left-3.5 text-light-outline text-[20px]">
              search
            </span>
            <input
              type="search"
              aria-label="Search customer"
              value={searchQuery}
              onChange={(e) => {
                setSearchQuery(e.target.value);
                if (!e.target.value.trim()) {
                  setCurrentPage(0);
                  setActiveSearchTerm('');
                }
              }}
              placeholder="Search customer, shop name, or phone..."
              className="w-full min-h-[48px] pl-11 pr-4 py-3 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-body-md"
            />
          </div>
          <button
            type="submit"
            className="min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg"
          >
            Search
          </button>
        </form>

        {activeSearchTerm ? (
          <div className="flex items-center justify-between gap-2 flex-wrap">
            <span className="font-label text-label-sm text-light-on-surface-variant">
              {customers.length > 1
                ? `Multiple customers match "${activeSearchTerm}" (${customers.length}). Select the exact customer below.`
                : `Search results for "${activeSearchTerm}" (${customers.length})`}
            </span>
            <button
              type="button"
              onClick={() => {
                setSearchQuery('');
                setCurrentPage(0);
                setActiveSearchTerm('');
              }}
              className="font-label text-label-sm text-light-primary underline min-h-[36px]"
            >
              Clear search
            </button>
          </div>
        ) : null}

        {loading ? <LoadingCard message="Loading udhaar ledger..." /> : null}
        {error ? <ErrorBanner message={error} onRetry={() => loadCustomers(activeSearchTerm, currentPage)} /> : null}

        {!loading && !error && customers.length === 0 ? (
          <EmptyStateCard
            icon="menu_book"
            title="No customer accounts found"
            description="No udhaar customers matched your search."
          />
        ) : null}

        {!loading && !error && customers.length > 0 ? (
          <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-3">
              {customers.map((customer) => {
                const isSelected = selectedCustomer?.id === customer.id;
                const isEditingThisCustomer = customerFormMode === 'edit' && editingCustomerId === customer.id;
                return (
                  <div key={customer.id} className="flex flex-col gap-2">
                    <article
                      className={`rounded-lg bg-light-surface-container-lowest p-4 flex flex-col gap-3 ${
                        isSelected ? 'border-2 border-light-primary' : 'border border-light-outline-variant'
                      }`}
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div>
                          <div className="flex items-center gap-2 flex-wrap">
                            <h2 className="font-title text-title-md text-light-on-surface">
                              {customer.shopName ?? customer.name}
                            </h2>
                            {customer.nearLimit ? <StatusBadge tone="warning">Near Limit</StatusBadge> : null}
                          </div>
                          <p className="font-body text-body-md text-light-on-surface-variant">
                            {customer.name} {customer.phone ? `• ${customer.phone}` : ''}
                          </p>
                          <span className="font-label text-label-sm text-light-outline tabular-nums">
                            Limit {formatInr(customer.creditLimitInr)}
                          </span>
                        </div>
                        <div className="text-right">
                          <p className="font-headline text-headline-md text-light-secondary tabular-nums">
                            {formatInr(customer.currentBalanceInr)}
                          </p>
                          <span className="font-label text-label-sm text-light-outline">Remaining</span>
                        </div>
                      </div>

                      <div className="flex gap-2">
                        <button
                          type="button"
                          onClick={() => void selectCustomer(customer)}
                          className="flex-1 min-h-[44px] px-4 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg hover:bg-light-primary-container transition-colors duration-state-change"
                        >
                          Open Khata &amp; Record
                        </button>
                        <button
                          type="button"
                          onClick={() => openEditCustomer(customer)}
                          className="min-h-[44px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm text-light-primary"
                        >
                          Edit Customer
                        </button>
                      </div>
                    </article>

                    {isEditingThisCustomer ? customerFormElement : null}

                    {isSelected && selectedCustomer ? (
                      <section
                        aria-label="Selected customer khata"
                        className="rounded-lg bg-light-surface-container-lowest border-2 border-light-primary p-4 flex flex-col gap-4"
                      >
                        <div className="flex items-start justify-between gap-2 pb-2 border-b border-light-outline-variant">
                          <div>
                            <h3 className="font-headline text-headline-md text-light-on-surface">
                              {selectedCustomer.shopName ?? selectedCustomer.name}
                            </h3>
                            <p className="font-body text-body-md text-light-on-surface-variant">
                              {selectedCustomer.name}
                            </p>
                          </div>
                          <button
                            type="button"
                            aria-label="Close customer khata"
                            onClick={() => setSelectedCustomer(null)}
                            className="w-9 h-9 rounded-full bg-light-surface-container-low flex items-center justify-center"
                          >
                            <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
                              close
                            </span>
                          </button>
                        </div>

                        {detailLoading ? <LoadingCard message="Loading balance & ledger..." /> : null}

                        {balance ? (
                          <div className="rounded-md bg-light-surface-container-low p-3 flex flex-col gap-1.5">
                            <div className="flex justify-between">
                              <span className="font-body text-body-md text-light-on-surface-variant">
                                Outstanding Balance
                              </span>
                              <span className="font-headline text-headline-md text-light-secondary tabular-nums">
                                {formatInr(balance.currentBalanceInr)}
                              </span>
                            </div>
                            <div className="flex justify-between text-label-sm">
                              <span className="text-light-outline">Credit Limit / Available</span>
                              <span className="tabular-nums">
                                {formatInr(balance.creditLimitInr)} / {formatInr(balance.availableCreditInr)}
                              </span>
                            </div>
                            <div className="flex justify-between text-label-sm">
                              <span className="text-light-outline">Ledger Reconciliation</span>
                              <span
                                className={
                                  balance.reconciled ? 'text-success font-label' : 'text-light-error font-label'
                                }
                              >
                                {balance.reconciled
                                  ? `Verified (${formatInr(balance.ledgerComputedBalanceInr)})`
                                  : 'Mismatch'}
                              </span>
                            </div>
                          </div>
                        ) : null}

                        {/* Payment / Credit Switcher */}
                        <div className="grid grid-cols-2 p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1">
                          <button
                            type="button"
                            onClick={() => {
                              setEntryTab('payment');
                              rotateIdempotencyKey();
                            }}
                            className={`min-h-[40px] rounded-full font-label text-label-sm ${
                              entryTab === 'payment'
                                ? 'bg-light-primary text-light-on-primary'
                                : 'text-light-on-surface-variant'
                            }`}
                          >
                            Record Payment
                          </button>
                          <button
                            type="button"
                            onClick={() => {
                              setEntryTab('credit');
                              rotateIdempotencyKey();
                            }}
                            className={`min-h-[40px] rounded-full font-label text-label-sm ${
                              entryTab === 'credit'
                                ? 'bg-light-primary text-light-on-primary'
                                : 'text-light-on-surface-variant'
                            }`}
                          >
                            Add Credit
                          </button>
                        </div>

                        {actionError ? <ErrorBanner message={actionError} /> : null}

                        {paymentReceipt ? (
                          <SuccessBanner
                            message={`TX ${paymentReceipt.transactionId.slice(0, 8)}: Previous ${formatInr(
                              paymentReceipt.previousOutstanding
                            )}, Paid ${formatInr(paymentReceipt.paymentAmount)}, Remaining ${formatInr(
                              paymentReceipt.remainingOutstanding
                            )}.`}
                          />
                        ) : null}

                        {creditOutcome ? (
                          creditOutcome.status === 'PENDING_APPROVAL' ? (
                            <div className="rounded-lg bg-warning-container text-on-warning-container p-3 flex items-center justify-between gap-2">
                              <span className="font-label text-label-sm">
                                Exceeds limit — credit override queued for approval.
                              </span>
                              <Link to="/approvals" className="font-label text-label-sm underline shrink-0">
                                Approvals
                              </Link>
                            </div>
                          ) : (
                            <SuccessBanner
                              message={`Credit added. Remaining outstanding: ${formatInr(
                                creditOutcome.remainingOutstanding
                              )}.`}
                            />
                          )
                        ) : null}

                        <form onSubmit={handleSubmitEntry} className="flex flex-col gap-3">
                          <label className="flex flex-col gap-1">
                            <span className="font-label text-label-sm">
                              {entryTab === 'payment' ? 'Payment Amount (₹)' : 'Credit Amount (₹)'}
                            </span>
                            <input
                              type="number"
                              step="0.01"
                              min="0.01"
                              required
                              value={amountInput}
                              onChange={(e) => {
                                setAmountInput(e.target.value);
                                rotateIdempotencyKey();
                              }}
                              placeholder="e.g. 500"
                              className="min-h-[48px] px-3 rounded-md border border-light-outline-variant tabular-nums"
                            />
                          </label>

                          {entryTab === 'payment' ? (
                            <label className="flex flex-col gap-1">
                              <span className="font-label text-label-sm">Payment Mode</span>
                              <select
                                value={paymentMode}
                                onChange={(e) => {
                                  setPaymentMode(e.target.value as 'CASH' | 'UPI' | 'BANK_TRANSFER');
                                  rotateIdempotencyKey();
                                }}
                                className="min-h-[48px] px-3 rounded-md border border-light-outline-variant bg-light-surface-container-lowest"
                              >
                                <option value="CASH">CASH</option>
                                <option value="UPI">UPI</option>
                                <option value="BANK_TRANSFER">BANK_TRANSFER</option>
                              </select>
                            </label>
                          ) : null}

                          <label className="flex flex-col gap-1">
                            <span className="font-label text-label-sm">Note</span>
                            <input
                              type="text"
                              value={noteInput}
                              onChange={(e) => {
                                setNoteInput(e.target.value);
                                rotateIdempotencyKey();
                              }}
                              placeholder="Optional note"
                              className="min-h-[48px] px-3 rounded-md border border-light-outline-variant"
                            />
                          </label>

                          <div className="flex flex-col gap-2">
                            <button
                              type="submit"
                              disabled={submitting}
                              className="min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg disabled:opacity-60"
                            >
                              {submitting
                                ? 'Recording...'
                                : entryTab === 'payment'
                                  ? 'Confirm & Record Payment'
                                  : 'Confirm & Record Credit'}
                            </button>
                            <button
                              type="button"
                              onClick={handleReviewInConfirmation}
                              className="min-h-[44px] px-5 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-light-primary font-label text-label-sm"
                            >
                              Review in Confirmation Screen
                            </button>
                          </div>
                        </form>

                        {/* Immutable Ledger History */}
                        <div className="flex flex-col gap-2 pt-2 border-t border-light-outline-variant">
                          <h4 className="font-title text-title-md text-light-on-surface">Ledger History</h4>
                          {ledger.length === 0 ? (
                            <p className="font-body text-body-md text-light-on-surface-variant">
                              No ledger entries yet.
                            </p>
                          ) : (
                            <div className="flex flex-col gap-2 max-h-64 overflow-y-auto">
                              {ledger.map((entry) => (
                                <div
                                  key={entry.id}
                                  className="rounded-md bg-light-surface-container-low p-2.5 flex items-center justify-between gap-2"
                                >
                                  <div className="min-w-0">
                                    <div className="flex items-center gap-1.5">
                                      <StatusBadge tone={entry.entryType === 'PAYMENT' ? 'success' : 'warning'}>
                                        {entry.entryType}
                                      </StatusBadge>
                                      <span className="font-label text-label-sm text-light-outline">
                                        {formatDateTime(entry.createdAt)}
                                      </span>
                                    </div>
                                    <p className="font-body text-body-md text-light-on-surface-variant truncate">
                                      {entry.note ?? entry.paymentMode ?? 'Entry'}
                                    </p>
                                  </div>
                                  <div className="text-right shrink-0">
                                    <p className="font-label text-label-lg tabular-nums">
                                      {entry.entryType === 'PAYMENT' ? '-' : '+'}
                                      {formatInr(entry.amountInr)}
                                    </p>
                                    <span className="font-mono text-mono-sm text-light-outline tabular-nums">
                                      Bal {formatInr(entry.balanceAfterInr)}
                                    </span>
                                  </div>
                                </div>
                              ))}
                              {ledgerHasMore ? (
                                <button
                                  type="button"
                                  disabled={detailLoading}
                                  onClick={() => void handleLoadMoreLedger()}
                                  className="min-h-[36px] px-3 rounded-full bg-light-surface-container border border-light-outline-variant font-label text-label-sm text-light-primary"
                                >
                                  Load Earlier Entries
                                </button>
                              ) : null}
                            </div>
                          )}
                        </div>
                      </section>
                    ) : null}
                  </div>
                );
              })}

              {!activeSearchTerm && totalPages > 1 ? (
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
                    Page {currentPage + 1} of {totalPages} ({totalAccounts} accounts)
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

              {recentPayments.length > 0 ? (
                <section className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-2">
                  <h3 className="font-headline text-headline-md text-light-on-surface">Recent Payments</h3>
                  {recentPayments.map((entry) => (
                    <div
                      key={entry.id}
                      className="flex items-center justify-between text-body-md py-1 border-b last:border-b-0 border-light-outline-variant"
                    >
                      <span className="text-light-on-surface-variant">
                        {entry.note ?? 'Payment'} • {formatDateTime(entry.createdAt)}
                      </span>
                      <span className="font-label text-success tabular-nums">+{formatInr(entry.amountInr)}</span>
                    </div>
                  ))}
                </section>
              ) : null}
            </div>
          </div>
        ) : null}
      </div>
    </AppShell>
  );
}
