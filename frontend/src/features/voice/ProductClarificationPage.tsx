import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { EmptyStateCard, ErrorBanner, LoadingCard } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { FlowHeader } from '../../components/layout/FlowHeader';
import { getErrorMessage } from '../../services/apiClient';
import { productApi, voiceApi } from '../../services/vyaparApi';
import type { ProductResponse, ProductSearchResponse, ProposedTransaction } from '../../types/api';
import { createIdempotencyKey, formatInr } from '../../utils/format';

interface ClarificationLocationState {
  clarification?: {
    draftId: string;
    query: string;
    requestedQuantity?: number;
    matches: ProductResponse[];
  };
}

export function ProductClarificationPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const draftIdParam = searchParams.get('draftId');
  const initialQuery = searchParams.get('q') || 'Maggi';
  const navState = (location.state as ClarificationLocationState | null)?.clarification ?? null;

  const [activeDraftId, setActiveDraftId] = useState<string | null>(
    draftIdParam ?? navState?.draftId ?? null
  );
  const [queryInput, setQueryInput] = useState(navState?.query ?? initialQuery);
  const [searchResult, setSearchResult] = useState<ProductSearchResponse | null>(() =>
    navState
      ? {
          query: navState.query,
          matchCount: navState.matches.length,
          requiresClarification: navState.matches.length > 1,
          matches: navState.matches,
        }
      : null
  );
  const [loading, setLoading] = useState(!navState);
  const [submittingDraft, setSubmittingDraft] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Never automatically choose a variant when multiple variants match
  const [selectedProduct, setSelectedProduct] = useState<ProductResponse | null>(null);
  const [quantity, setQuantity] = useState(navState?.requestedQuantity ?? 2);
  const [paymentMode, setPaymentMode] = useState<'CASH' | 'UPI'>('UPI');
  const lastExecutedQueryRef = useRef((navState?.query ?? initialQuery).trim());
  const searchSeqRef = useRef(0);

  const runSearch = useCallback(async (term: string) => {
    const trimmed = term.trim();
    if (!trimmed) {
      setError('Enter a product name, SKU, or Hinglish alias to search.');
      setSearchResult(null);
      setSelectedProduct(null);
      setLoading(false);
      return;
    }

    lastExecutedQueryRef.current = trimmed;
    const reqSeq = ++searchSeqRef.current;
    setLoading(true);
    setError(null);
    setSelectedProduct(null);
    try {
      const result = await productApi.search(trimmed);
      if (reqSeq !== searchSeqRef.current) return;
      setSearchResult(result);
      // Only pre-select if there is strictly 1 unambiguous match; never auto-select when requiresClarification is true
      if (!result.requiresClarification && result.matches.length === 1) {
        setSelectedProduct(result.matches[0]);
      }
    } catch (err) {
      if (reqSeq !== searchSeqRef.current) return;
      setError(getErrorMessage(err));
    } finally {
      if (reqSeq === searchSeqRef.current) {
        setLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    if (navState) {
      lastExecutedQueryRef.current = navState.query.trim();
      setActiveDraftId(navState.draftId);
      setQueryInput(navState.query);
      setQuantity(navState.requestedQuantity ?? 1);
      setSearchResult({
        query: navState.query,
        matchCount: navState.matches.length,
        requiresClarification: navState.matches.length > 1,
        matches: navState.matches,
      });
      setLoading(false);
      return;
    }

    if (draftIdParam) {
      setLoading(true);
      setError(null);
      voiceApi
        .getDraft(draftIdParam)
        .then((draft) => {
          setActiveDraftId(draft.id);
          const payloadQuery =
            typeof draft.structuredPayload?.query === 'string'
              ? draft.structuredPayload.query
              : initialQuery;
          const payloadQty =
            typeof draft.structuredPayload?.requestedQuantity === 'number'
              ? draft.structuredPayload.requestedQuantity
              : 1;
          lastExecutedQueryRef.current = payloadQuery.trim();
          setQueryInput(payloadQuery);
          setQuantity(payloadQty);
          const options = draft.clarificationOptions ?? [];
          setSearchResult({
            query: payloadQuery,
            matchCount: options.length,
            requiresClarification: options.length > 1,
            matches: options,
          });
          if (options.length === 1) {
            setSelectedProduct(options[0]);
          }
        })
        .catch((err) => {
          setError(getErrorMessage(err));
        })
        .finally(() => {
          setLoading(false);
        });
      return;
    }

    void runSearch(initialQuery);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draftIdParam, initialQuery]);

  useEffect(() => {
    const trimmed = queryInput.trim();
    if (!trimmed || trimmed === lastExecutedQueryRef.current) {
      return;
    }
    const timer = window.setTimeout(() => {
      const nextParams: Record<string, string> = { q: trimmed };
      if (activeDraftId) {
        nextParams.draftId = activeDraftId;
      }
      setSearchParams(nextParams, { replace: true });
      void runSearch(trimmed);
    }, 250);
    return () => window.clearTimeout(timer);
  }, [queryInput, activeDraftId, runSearch, setSearchParams]);

  function handleSearchSubmit(e: FormEvent) {
    e.preventDefault();
    const trimmed = queryInput.trim();
    if (!trimmed) {
      setError('Enter a search term such as Maggi or Atta.');
      return;
    }
    const nextParams: Record<string, string> = { q: trimmed };
    if (activeDraftId) {
      nextParams.draftId = activeDraftId;
    }
    setSearchParams(nextParams);
    void runSearch(trimmed);
  }

  async function handleProceedToConfirm() {
    if (!selectedProduct || submittingDraft) {
      return;
    }

    if (activeDraftId) {
      setSubmittingDraft(true);
      setError(null);
      try {
        const updatedDraft = await voiceApi.selectProduct(activeDraftId, {
          productId: selectedProduct.id,
          quantity,
          paymentMode,
        });
        const proposal = updatedDraft.structuredPayload as unknown as ProposedTransaction;
        navigate(`/voice/confirm?draftId=${encodeURIComponent(updatedDraft.id)}`, {
          state: { proposal },
        });
      } catch (err) {
        setError(getErrorMessage(err));
      } finally {
        setSubmittingDraft(false);
      }
      return;
    }

    const proposal: ProposedTransaction = {
      kind: 'SALE',
      idempotencyKey: createIdempotencyKey('sale'),
      sourceLabel: `Product Clarification ("${searchResult?.query ?? queryInput}")`,
      customerLabel: 'Walk-in Customer',
      paymentMode,
      items: [
        {
          productId: selectedProduct.id,
          sku: selectedProduct.sku,
          productName: selectedProduct.name,
          unitLabel: selectedProduct.unitLabel,
          quantity,
          unitPriceInr: selectedProduct.unitPriceInr,
        },
      ],
      estimatedTotalInr: selectedProduct.unitPriceInr * quantity,
      returnTo: `/voice/clarify?q=${encodeURIComponent(searchResult?.query ?? queryInput)}`,
    };
    navigate('/voice/confirm', { state: { proposal } });
  }

  return (
    <div className="min-h-screen bg-light-surface text-light-on-surface">
      <div className="min-h-screen max-w-md md:max-w-2xl mx-auto flex flex-col">
        <FlowHeader
          title="Clarify Product"
          backTo="/voice"
          backLabel="Back to Voice Assistant"
          rightSlot={
            searchResult ? (
              <StatusBadge tone={searchResult.requiresClarification ? 'warning' : 'success'}>
                {searchResult.matchCount} {searchResult.matchCount === 1 ? 'Match' : 'Matches'}
              </StatusBadge>
            ) : null
          }
        />

        <main className="flex-1 px-4 py-5 flex flex-col justify-between gap-5">
          <div className="flex flex-col gap-4">
            {/* Search Box + Spoken Phrase Context */}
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
                  aria-label="Search product variants"
                  value={queryInput}
                  onChange={(e) => setQueryInput(e.target.value)}
                  placeholder="Search Maggi, Atta, Salt..."
                  className="w-full min-h-[48px] pl-11 pr-4 py-3 rounded-full bg-light-surface-container-lowest border border-light-outline-variant text-body-md text-light-on-surface placeholder:text-light-outline focus:border-light-primary focus:ring-1 focus:ring-light-primary"
                />
              </div>
              <button
                type="submit"
                className="min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary font-label text-label-lg hover:bg-light-primary-container transition-colors duration-state-change"
              >
                Search
              </button>
            </form>

            {searchResult ? (
              <section className="rounded-lg bg-light-surface-container-low border border-light-outline-variant p-4 flex items-start gap-3">
                <span className="material-symbols-outlined text-light-primary text-[22px] mt-0.5 shrink-0" aria-hidden="true">
                  manage_search
                </span>
                <div className="flex flex-col gap-1">
                  <span className="font-label text-label-sm text-light-on-surface-variant">Search query</span>
                  <p className="font-title text-title-md text-light-on-surface">&quot;{searchResult.query}&quot;</p>
                  <p className="font-body text-body-md text-light-on-surface-variant">
                    {searchResult.requiresClarification
                      ? `Multiple ${searchResult.query} variants found. Please explicitly tap one variant before proceeding.`
                      : searchResult.matchCount === 1
                        ? 'Single matching SKU found.'
                        : 'No matching products found.'}
                  </p>
                </div>
              </section>
            ) : null}

            {loading ? <LoadingCard message="Searching product catalog..." /> : null}
            {error ? <ErrorBanner message={error} onRetry={() => runSearch(queryInput)} /> : null}

            {!loading && !error && searchResult && searchResult.matches.length === 0 ? (
              <EmptyStateCard
                icon="search_off"
                title="No matching variants"
                description={`No products matched "${searchResult.query}". Try another name, SKU, or Hinglish alias.`}
              />
            ) : null}

            {/* Variant Selection List */}
            {!loading && !error && searchResult && searchResult.matches.length > 0 ? (
              <section aria-label="Matching product variants" className="flex flex-col gap-3">
                {searchResult.matches.map((product) => {
                  const isSelected = selectedProduct?.id === product.id;
                  const outOfStock = product.stockQty <= 0;
                  return (
                    <button
                      key={product.id}
                      type="button"
                      disabled={outOfStock}
                      aria-pressed={isSelected}
                      onClick={() => {
                        setSelectedProduct(product);
                        setQuantity((prev) => Math.min(Math.max(1, prev), Math.max(1, product.stockQty)));
                      }}
                      className={`w-full text-left rounded-lg bg-light-surface-container-lowest p-4 flex items-center justify-between gap-3 transition-colors duration-state-change ${
                        isSelected
                          ? 'border-2 border-light-primary'
                          : 'border border-light-outline-variant hover:bg-light-surface-container-low'
                      } ${outOfStock ? 'opacity-60 cursor-not-allowed' : ''}`}
                    >
                      <div className="flex items-start gap-3">
                        <span
                          className={`material-symbols-outlined text-[22px] mt-0.5 ${
                            isSelected ? 'text-light-primary' : 'text-light-outline'
                          }`}
                          aria-hidden="true"
                        >
                          {isSelected ? 'radio_button_checked' : 'radio_button_unchecked'}
                        </span>
                        <div className="flex flex-col gap-0.5">
                          <h2 className="font-title text-title-md text-light-on-surface">{product.name}</h2>
                          <span className="font-mono text-mono-sm text-light-outline">
                            {product.sku} • {product.stockQty} {product.unitLabel}s in stock
                          </span>
                        </div>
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
              </section>
            ) : null}

            {selectedProduct ? (
              <section className="rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3">
                <div className="flex items-center justify-between gap-3">
                  <label htmlFor="clarifyQty" className="font-label text-label-lg text-light-on-surface">
                    Quantity ({selectedProduct.unitLabel}s)
                  </label>
                  <input
                    id="clarifyQty"
                    type="number"
                    min={1}
                    max={Math.max(1, selectedProduct.stockQty)}
                    value={quantity}
                    onChange={(e) => {
                      const val = Number(e.target.value);
                      if (!Number.isNaN(val)) {
                        setQuantity(Math.max(1, Math.min(selectedProduct.stockQty, Math.floor(val))));
                      }
                    }}
                    className="w-24 min-h-[48px] px-3 py-2 rounded-md border border-light-outline-variant text-center font-title text-title-md tabular-nums"
                  />
                </div>
                <div className="flex items-center justify-between gap-3">
                  <span className="font-label text-label-lg text-light-on-surface">Payment mode</span>
                  <div className="inline-flex p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1">
                    {(['UPI', 'CASH'] as const).map((mode) => (
                      <button
                        key={mode}
                        type="button"
                        onClick={() => setPaymentMode(mode)}
                        className={`min-h-[36px] px-4 rounded-full font-label text-label-sm ${
                          paymentMode === mode
                            ? 'bg-light-primary text-light-on-primary'
                            : 'text-light-on-surface-variant'
                        }`}
                      >
                        {mode}
                      </button>
                    ))}
                  </div>
                </div>
              </section>
            ) : null}
          </div>

          <footer className="flex flex-col gap-3 pb-4">
            <button
              type="button"
              disabled={!selectedProduct || submittingDraft}
              onClick={() => void handleProceedToConfirm()}
              className="w-full min-h-[52px] px-6 py-3.5 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:bg-light-surface-container-high disabled:text-light-outline disabled:cursor-not-allowed font-label text-label-lg transition-colors duration-state-change"
            >
              {submittingDraft
                ? 'Updating Voice Draft...'
                : selectedProduct
                  ? `Review ${quantity}x ${selectedProduct.name} (${formatInr(selectedProduct.unitPriceInr * quantity)})`
                  : 'Select a Variant to Continue'}
            </button>

            <Link
              to="/inventory"
              className="w-full min-h-[48px] px-6 py-3 rounded-full bg-light-surface-container-lowest text-light-on-surface border border-light-outline-variant hover:bg-light-surface-container-low inline-flex items-center justify-center font-label text-label-lg"
            >
              Browse Full Inventory
            </Link>
          </footer>
        </main>
      </div>
    </div>
  );
}
