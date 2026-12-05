package com.vyaparvoice.voice;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductDtos.ProductResponse;
import com.vyaparvoice.product.ProductDtos.ProductSearchResponse;
import com.vyaparvoice.product.ProductDtos.StockLevelResponse;
import com.vyaparvoice.product.ProductService;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.SupplierResponse;
import com.vyaparvoice.purchaseorder.SupplierService;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.store.StoreService;
import com.vyaparvoice.udhaar.UdhaarDtos.BalanceResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.CustomerResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.LedgerEntryResponse;
import com.vyaparvoice.udhaar.UdhaarService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Executes strictly read-only business lookups and non-committing transaction draft preparation
 * on behalf of Gemini Live tool calls. All queries are scoped to the authenticated StoreContext;
 * model-supplied store_id arguments are never trusted.
 */
@Component
public class VoiceToolExecutor {

    private static final int DEFAULT_PAGE_SIZE = 12;
    private static final int MAX_PAGE_SIZE = 25;
    private static final Set<String> ALLOWED_TOOLS = Set.of(
        "search_products",
        "get_product_stock",
        "search_customers",
        "get_customer_balance",
        "get_customer_ledger",
        "search_suppliers",
        "prepare_transaction_draft",
        "cancel_transaction_draft"
    );

    private final ProductService productService;
    private final UdhaarService udhaarService;
    private final SupplierService supplierService;
    private final StoreService storeService;
    private final VoiceDraftService voiceDraftService;
    private final ActivityService activityService;

    public VoiceToolExecutor(
        ProductService productService,
        UdhaarService udhaarService,
        SupplierService supplierService,
        StoreService storeService,
        VoiceDraftService voiceDraftService,
        ActivityService activityService
    ) {
        this.productService = productService;
        this.udhaarService = udhaarService;
        this.supplierService = supplierService;
        this.storeService = storeService;
        this.voiceDraftService = voiceDraftService;
        this.activityService = activityService;
    }

    public record ToolExecutionOutcome(
        Map<String, Object> toolResponsePayload,
        VoiceDraftEntity createdOrUpdatedDraft,
        boolean clarificationRequired,
        String clarificationQuery,
        Integer clarificationQty,
        List<ProductResponse> clarificationMatches,
        boolean draftCancelled,
        UUID cancelledDraftId,
        String cancellationReason,
        boolean succeeded,
        String summary
    ) {
        static ToolExecutionOutcome simple(Map<String, Object> payload, boolean succeeded, String summary) {
            return new ToolExecutionOutcome(
                payload, null, false, null, null, List.of(), false, null, null, succeeded, summary
            );
        }
    }

    public boolean isAllowedTool(String toolName) {
        return toolName != null && ALLOWED_TOOLS.contains(toolName);
    }

    public List<Map<String, Object>> getFunctionDeclarations() {
        return List.of(
            fn(
                "search_products",
                "Search complete store product catalog by name, SKU, or Hindi/Hinglish alias, or browse paginated catalog. Never auto-pick when multiple variants match.",
                Map.of(
                    "query", Map.of("type", "STRING", "description", "Name, SKU, or alias (optional to browse catalog)"),
                    "offset", Map.of("type", "INTEGER", "description", "Pagination start offset (default 0)"),
                    "limit", Map.of("type", "INTEGER", "description", "Max results per page (default 12, max 25)")
                ),
                List.of()
            ),
            fn(
                "get_product_stock",
                "Get live stock, reorder level, and price by productId.",
                Map.of("productId", Map.of("type", "STRING", "description", "Product UUID")),
                List.of("productId")
            ),
            fn(
                "search_customers",
                "Search all store Udhaar customers by name, shop, or phone digits, or browse paginated customer directory. Never guess when multiple match.",
                Map.of(
                    "query", Map.of("type", "STRING", "description", "Name, shop, or phone (optional to browse)"),
                    "offset", Map.of("type", "INTEGER", "description", "Pagination start offset (default 0)"),
                    "limit", Map.of("type", "INTEGER", "description", "Max results per page (default 12, max 25)")
                ),
                List.of()
            ),
            fn(
                "get_customer_balance",
                "Get customer Udhaar balance and credit limit.",
                Map.of("customerId", Map.of("type", "STRING", "description", "Customer UUID")),
                List.of("customerId")
            ),
            fn(
                "get_customer_ledger",
                "Get paginated Udhaar credit/payment entries for selected customer.",
                Map.of(
                    "customerId", Map.of("type", "STRING", "description", "Customer UUID"),
                    "page", Map.of("type", "INTEGER", "description", "Zero-based page index (default 0)"),
                    "size", Map.of("type", "INTEGER", "description", "Page size (default 12, max 25)")
                ),
                List.of("customerId")
            ),
            fn(
                "search_suppliers",
                "Search wholesalers/suppliers by name.",
                Map.of("query", Map.of("type", "STRING", "description", "Supplier name (optional)")),
                List.of()
            ),
            fn(
                "prepare_transaction_draft",
                "Validate and stage non-committed draft for UI tap confirmation.",
                prepareDraftProperties(),
                List.of("actionType", "rawTranscript")
            ),
            fn(
                "cancel_transaction_draft",
                "Cancel unconfirmed draft without saving.",
                Map.of(
                    "draftId", Map.of("type", "STRING", "description", "Draft UUID"),
                    "reason", Map.of("type", "STRING", "description", "Cancel reason")
                ),
                List.of("draftId")
            )
        );
    }

    public ToolExecutionOutcome execute(
        StoreContext ctx,
        String toolName,
        Map<String, Object> args,
        UUID activeDraftId,
        String sessionLanguage
    ) {
        if (!isAllowedTool(toolName)) {
            activityService.recordFailure(
                ctx,
                "VOICE_TOOL_REJECTED",
                "VOICE_TOOL",
                null,
                "Blocked unauthorized or write-capable tool call: " + toolName
            );
            return ToolExecutionOutcome.simple(
                Map.of("error", "TOOL_NOT_ALLOWED", "message", "Only read-only and draft tools are permitted."),
                false,
                "Blocked disallowed tool " + toolName
            );
        }

        Map<String, Object> safeArgs = args != null ? args : Map.of();

        try {
            return switch (toolName) {
                case "search_products" -> handleSearchProducts(ctx, safeArgs);
                case "get_product_stock" -> handleGetProductStock(ctx, safeArgs);
                case "search_customers" -> handleSearchCustomers(ctx, safeArgs);
                case "get_customer_balance" -> handleGetCustomerBalance(ctx, safeArgs);
                case "get_customer_ledger" -> handleGetCustomerLedger(ctx, safeArgs);
                case "search_suppliers" -> handleSearchSuppliers(ctx, safeArgs);
                case "prepare_transaction_draft" -> handlePrepareDraft(ctx, safeArgs, activeDraftId, sessionLanguage);
                case "cancel_transaction_draft" -> handleCancelDraft(ctx, safeArgs, activeDraftId);
                default -> ToolExecutionOutcome.simple(
                    Map.of("error", "UNKNOWN_TOOL"),
                    false,
                    "Unknown tool"
                );
            };
        } catch (Exception ex) {
            // Never leak stack traces or internal DB details back to Gemini
            activityService.recordFailure(
                ctx,
                "VOICE_TOOL_FAILED",
                "VOICE_TOOL",
                null,
                "Tool " + toolName + " failed: " + ex.getMessage()
            );
            return ToolExecutionOutcome.simple(
                Map.of("error", "VALIDATION_OR_LOOKUP_FAILED", "message", sanitizeErrorMessage(ex.getMessage())),
                false,
                toolName + " failed: " + sanitizeErrorMessage(ex.getMessage())
            );
        }
    }

    private ToolExecutionOutcome handleSearchProducts(StoreContext ctx, Map<String, Object> args) {
        String query = stringArg(args, "query");
        int offset = Math.max(0, intArg(args, "offset", 0));
        int limit = Math.min(Math.max(intArg(args, "limit", DEFAULT_PAGE_SIZE), 1), MAX_PAGE_SIZE);

        String trimmedQuery = query != null ? query.trim() : "";
        List<ProductResponse> slice;
        int totalMatches;
        boolean requiresClarification;

        if (!StringUtils.hasText(trimmedQuery)) {
            int pageNum = offset / limit;
            var page = productService.listProducts(ctx, PageRequest.of(pageNum, limit));
            slice = page.getContent();
            totalMatches = (int) page.getTotalElements();
            requiresClarification = totalMatches > 1;
        } else {
            ProductSearchResponse search = productService.searchProducts(ctx, trimmedQuery);
            List<ProductResponse> allMatches = search.matches();
            totalMatches = allMatches.size();
            int fromIdx = Math.min(offset, totalMatches);
            int toIdx = Math.min(fromIdx + limit, totalMatches);
            slice = allMatches.subList(fromIdx, toIdx);
            requiresClarification = search.requiresClarification();
        }

        boolean hasMore = (offset + slice.size()) < totalMatches;
        List<Map<String, Object>> matchMaps = slice.stream().map(this::productToMap).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("query", trimmedQuery);
        payload.put("matchCount", totalMatches);
        payload.put("returnedCount", slice.size());
        payload.put("offset", offset);
        payload.put("limit", limit);
        payload.put("hasMore", hasMore);
        payload.put("truncated", hasMore);
        if (hasMore) {
            payload.put("nextOffset", offset + slice.size());
            payload.put(
                "instruction",
                "More matching products exist (" + totalMatches + " total). Pass offset=" + (offset + slice.size())
                    + " to see more or ask the user to clarify brand/size/SKU."
            );
        } else if (requiresClarification) {
            payload.put("instruction", "Multiple variants match. Never guess — ask the shopkeeper which exact product/size/SKU.");
        }
        payload.put("requiresClarification", requiresClarification);
        payload.put("matches", matchMaps);

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_SEARCH_PRODUCTS",
            "PRODUCT",
            null,
            "search_products('" + trimmedQuery + "', offset=" + offset + ") returned " + slice.size() + " of " + totalMatches + " matches"
        );

        return ToolExecutionOutcome.simple(
            payload,
            true,
            "Found " + totalMatches + " product match(es) for '" + trimmedQuery + "'"
        );
    }

    private ToolExecutionOutcome handleGetProductStock(StoreContext ctx, Map<String, Object> args) {
        UUID productId = parseUuid(stringArg(args, "productId"), "productId");
        StockLevelResponse stock = productService.getStockLevel(ctx, productId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("productId", stock.productId().toString());
        payload.put("sku", stock.sku());
        payload.put("name", stock.name());
        payload.put("stockQty", stock.stockQty());
        payload.put("reorderLevel", stock.reorderLevel());
        payload.put("lowStock", stock.lowStock());
        payload.put("unitLabel", stock.unitLabel());

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_GET_STOCK",
            "PRODUCT",
            stock.productId(),
            "Checked stock for " + stock.name() + ": " + stock.stockQty() + " " + stock.unitLabel()
        );
        return ToolExecutionOutcome.simple(payload, true, stock.name() + " stock: " + stock.stockQty());
    }

    private ToolExecutionOutcome handleSearchCustomers(StoreContext ctx, Map<String, Object> args) {
        String query = stringArg(args, "query");
        int offset = Math.max(0, intArg(args, "offset", 0));
        int limit = Math.min(Math.max(intArg(args, "limit", DEFAULT_PAGE_SIZE), 1), MAX_PAGE_SIZE);

        String trimmedQuery = query != null ? query.trim() : "";
        List<CustomerResponse> slice;
        int totalMatches;

        if (!StringUtils.hasText(trimmedQuery)) {
            int pageNum = offset / limit;
            var page = udhaarService.listCustomers(ctx, PageRequest.of(pageNum, limit));
            slice = page.getContent();
            totalMatches = (int) page.getTotalElements();
        } else {
            List<CustomerResponse> allMatches = udhaarService.searchCustomers(ctx, trimmedQuery);
            totalMatches = allMatches.size();
            int fromIdx = Math.min(offset, totalMatches);
            int toIdx = Math.min(fromIdx + limit, totalMatches);
            slice = allMatches.subList(fromIdx, toIdx);
        }

        boolean hasMore = (offset + slice.size()) < totalMatches;
        boolean multipleMatches = totalMatches > 1;
        List<Map<String, Object>> customerMaps = slice.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customerId", c.id().toString());
            m.put("name", c.name());
            m.put("shopName", c.shopName());
            String maskedPhone = maskPhone(c.phone());
            if (maskedPhone != null) {
                m.put("phoneHint", maskedPhone);
            }
            return m;
        }).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("query", trimmedQuery);
        payload.put("matchCount", totalMatches);
        payload.put("returnedCount", slice.size());
        payload.put("offset", offset);
        payload.put("limit", limit);
        payload.put("hasMore", hasMore);
        payload.put("truncated", hasMore);
        if (hasMore) {
            payload.put("nextOffset", offset + slice.size());
        }
        payload.put("multipleMatches", multipleMatches);
        payload.put("requiresClarification", multipleMatches);
        payload.put("matches", customerMaps);
        if (totalMatches == 0) {
            payload.put("instruction", "No customer matched. Tell the shopkeeper cleanly; do NOT auto-create a customer or claim any Udhaar bill was staged.");
        } else if (hasMore) {
            payload.put("instruction", "More matching customers exist (" + totalMatches + " total). Pass offset=" + (offset + slice.size()) + " to browse more or ask the shopkeeper to clarify full name, shop name, or last phone digits.");
        } else if (multipleMatches) {
            payload.put("instruction", "Multiple customers match. Never guess — ask the shopkeeper which exact customer by name, shop name, or phone hint.");
        } else {
            payload.put("instruction", "Single customer matched. Call get_customer_balance or get_customer_ledger with customerId for financials, or proceed to prepare_transaction_draft.");
        }

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_SEARCH_CUSTOMERS",
            "CUSTOMER",
            null,
            "search_customers('" + trimmedQuery + "', offset=" + offset + ") returned " + slice.size() + " of " + totalMatches + " matches"
        );
        return ToolExecutionOutcome.simple(payload, true, "Found " + totalMatches + " customer match(es)");
    }

    private ToolExecutionOutcome handleGetCustomerBalance(StoreContext ctx, Map<String, Object> args) {
        UUID customerId = parseUuid(stringArg(args, "customerId"), "customerId");
        BalanceResponse bal = udhaarService.getBalance(ctx, customerId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customerId", bal.customerId().toString());
        payload.put("customerName", bal.customerName());
        payload.put("shopName", bal.shopName());
        payload.put("currentBalanceInr", bal.currentBalanceInr());
        payload.put("creditLimitInr", bal.creditLimitInr());
        payload.put("availableCreditInr", bal.availableCreditInr());
        payload.put("reconciled", bal.reconciled());

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_GET_BALANCE",
            "CUSTOMER",
            bal.customerId(),
            "Checked balance for " + bal.customerName() + ": ₹" + bal.currentBalanceInr()
        );
        return ToolExecutionOutcome.simple(payload, true, "Balance ₹" + bal.currentBalanceInr());
    }

    private ToolExecutionOutcome handleGetCustomerLedger(StoreContext ctx, Map<String, Object> args) {
        UUID customerId = parseUuid(stringArg(args, "customerId"), "customerId");
        int page = Math.max(0, intArg(args, "page", 0));
        int size = Math.min(Math.max(intArg(args, "size", DEFAULT_PAGE_SIZE), 1), MAX_PAGE_SIZE);
        var ledgerPage = udhaarService.getLedgerHistory(ctx, customerId, PageRequest.of(page, size));
        List<LedgerEntryResponse> entries = ledgerPage.getContent();

        List<Map<String, Object>> entryMaps = entries.stream().map(e -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("entryType", e.entryType());
            m.put("amountInr", e.amountInr());
            m.put("balanceAfterInr", e.balanceAfterInr());
            m.put("paymentMode", e.paymentMode());
            m.put("note", e.note());
            m.put("createdAt", e.createdAt().toString());
            return m;
        }).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("customerId", customerId.toString());
        payload.put("page", ledgerPage.getNumber());
        payload.put("size", ledgerPage.getSize());
        payload.put("totalElements", ledgerPage.getTotalElements());
        payload.put("totalPages", ledgerPage.getTotalPages());
        payload.put("hasMore", ledgerPage.hasNext());
        payload.put("entries", entryMaps);

        return ToolExecutionOutcome.simple(
            payload,
            true,
            "Loaded " + entries.size() + " of " + ledgerPage.getTotalElements() + " ledger entries"
        );
    }

    private ToolExecutionOutcome handleSearchSuppliers(StoreContext ctx, Map<String, Object> args) {
        String query = stringArg(args, "query");
        List<SupplierResponse> suppliers = supplierService.searchSuppliers(ctx, query).stream()
            .limit(DEFAULT_PAGE_SIZE)
            .toList();

        List<Map<String, Object>> maps = suppliers.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("supplierId", s.id().toString());
            m.put("name", s.name());
            m.put("contactName", s.contactName());
            m.put("phone", s.phone());
            return m;
        }).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("query", query != null ? query.trim() : "");
        payload.put("matchCount", suppliers.size());
        payload.put("multipleMatches", suppliers.size() > 1);
        payload.put("requiresClarification", suppliers.size() > 1);
        payload.put("matches", maps);

        return ToolExecutionOutcome.simple(
            payload,
            true,
            "Found " + suppliers.size() + " supplier(s)"
        );
    }

    @SuppressWarnings("unchecked")
    private ToolExecutionOutcome handlePrepareDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID activeDraftId,
        String sessionLanguage
    ) {
        String actionType = stringArg(args, "actionType");
        if (!StringUtils.hasText(actionType)) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "INVALID_ARGUMENTS", "message", "actionType is required"),
                false,
                "prepare_transaction_draft missing actionType"
            );
        }
        String normalizedAction = actionType.trim().toUpperCase();
        String rawTranscript = StringUtils.hasText(stringArg(args, "rawTranscript"))
            ? stringArg(args, "rawTranscript")
            : "Voice request";
        String language = StringUtils.hasText(stringArg(args, "language"))
            ? stringArg(args, "language")
            : sessionLanguage;
        UUID targetDraftId = StringUtils.hasText(stringArg(args, "draftId"))
            ? parseUuid(stringArg(args, "draftId"), "draftId")
            : activeDraftId;

        return switch (normalizedAction) {
            case "SALE" -> prepareSaleDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "PAYMENT" -> preparePaymentDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "CREDIT" -> prepareCreditDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "STOCK_ADJUSTMENT" -> prepareStockAdjustmentDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "PURCHASE_ORDER" -> preparePoDraft(ctx, args, targetDraftId, language, rawTranscript);
            default -> ToolExecutionOutcome.simple(
                Map.of("error", "UNSUPPORTED_ACTION_TYPE", "message", "Unsupported actionType: " + normalizedAction),
                false,
                "Unsupported actionType"
            );
        };
    }

    @SuppressWarnings("unchecked")
    private ToolExecutionOutcome prepareSaleDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        Object rawItemsObj = args.get("items");
        if (!(rawItemsObj instanceof List<?> rawItems) || rawItems.isEmpty()) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "At least one product item and quantity are required."),
                false,
                "Sale draft missing items"
            );
        }

        String paymentMode = StringUtils.hasText(stringArg(args, "paymentMode"))
            ? stringArg(args, "paymentMode").trim().toUpperCase()
            : null;
        if (paymentMode == null || !Set.of("CASH", "UPI", "UDHAAR").contains(paymentMode)) {
            return ToolExecutionOutcome.simple(
                Map.of(
                    "status", "CLARIFICATION_REQUIRED_PAYMENT_MODE",
                    "message", "Ask the shopkeeper whether payment is CASH, UPI, or UDHAAR."
                ),
                false,
                "Payment mode clarification needed"
            );
        }

        UUID customerId = null;
        String customerLabel = StringUtils.hasText(stringArg(args, "customerLabel"))
            ? stringArg(args, "customerLabel").trim()
            : "Walk-in Customer";
        CustomerResponse customer = null;
        if (StringUtils.hasText(stringArg(args, "customerId"))) {
            customerId = parseUuid(stringArg(args, "customerId"), "customerId");
            customer = udhaarService.getCustomer(ctx, customerId);
            customerLabel = StringUtils.hasText(customer.shopName()) ? customer.shopName() : customer.name();
        } else if ("UDHAAR".equals(paymentMode)) {
            if (!"Walk-in Customer".equals(customerLabel) && StringUtils.hasText(customerLabel)) {
                List<CustomerResponse> matchedCustomers = udhaarService.searchCustomers(ctx, customerLabel);
                if (matchedCustomers.size() == 1) {
                    customer = matchedCustomers.get(0);
                    customerId = customer.id();
                    customerLabel = StringUtils.hasText(customer.shopName()) ? customer.shopName() : customer.name();
                } else if (matchedCustomers.size() > 1) {
                    List<Map<String, Object>> candidateList = matchedCustomers.stream()
                        .limit(DEFAULT_PAGE_SIZE)
                        .map(c -> {
                            Map<String, Object> cm = new LinkedHashMap<>();
                            cm.put("customerId", c.id().toString());
                            cm.put("name", c.name());
                            cm.put("shopName", c.shopName());
                            String phoneHint = maskPhone(c.phone());
                            if (phoneHint != null) {
                                cm.put("phoneHint", phoneHint);
                            }
                            return cm;
                        })
                        .toList();
                    return ToolExecutionOutcome.simple(
                        Map.of(
                            "status", "CUSTOMER_CLARIFICATION_REQUIRED",
                            "draftCreated", false,
                            "query", customerLabel,
                            "matchCount", matchedCustomers.size(),
                            "matches", candidateList,
                            "message", "Multiple Udhaar customers match '" + customerLabel + "'. Ask which exact customer."
                        ),
                        false,
                        "Multiple matching Udhaar customers"
                    );
                } else {
                    return ToolExecutionOutcome.simple(
                        Map.of(
                            "status", "CUSTOMER_NOT_FOUND",
                            "draftCreated", false,
                            "customerName", customerLabel,
                            "message", "Customer '" + customerLabel + "' was not found in Udhaar ledger. Do NOT auto-create or claim any draft is staged on screen."
                        ),
                        false,
                        "Udhaar customer not found: " + customerLabel
                    );
                }
            } else {
                return ToolExecutionOutcome.simple(
                    Map.of(
                        "status", "CUSTOMER_REQUIRED",
                        "draftCreated", false,
                        "message", "Ask which existing Udhaar customer this credit bill is for. Do NOT claim any draft is staged."
                    ),
                    false,
                    "Udhaar sale requires customer"
                );
            }
        }

        List<Map<String, Object>> draftItems = new ArrayList<>();
        BigDecimal estimatedTotal = BigDecimal.ZERO;

        for (Object itemObj : rawItems) {
            if (!(itemObj instanceof Map<?, ?> itemMapRaw)) {
                continue;
            }
            Map<String, Object> itemMap = (Map<String, Object>) itemMapRaw;
            int qty = intArg(itemMap, "quantity", 0);
            if (qty <= 0) {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "MISSING_QUANTITY", "message", "Ask the shopkeeper for a positive quantity."),
                    false,
                    "Missing positive quantity"
                );
            }

            ProductResponse resolvedProduct;
            String prodIdStr = stringArg(itemMap, "productId");
            String itemQuery = stringArg(itemMap, "query");

            if (StringUtils.hasText(prodIdStr)) {
                resolvedProduct = productService.getProduct(ctx, parseUuid(prodIdStr, "productId"));
            } else if (StringUtils.hasText(itemQuery)) {
                ProductSearchResponse search = productService.searchProducts(ctx, itemQuery);
                if (search.matchCount() == 0) {
                    return ToolExecutionOutcome.simple(
                        Map.of("status", "PRODUCT_NOT_FOUND", "query", itemQuery, "message", "No product found matching " + itemQuery),
                        false,
                        "Product not found: " + itemQuery
                    );
                }
                if (search.requiresClarification()) {
                    // Never auto-select an ambiguous variant! Stage NEEDS_CLARIFICATION draft and notify UI.
                    Map<String, Object> pendingPayload = new LinkedHashMap<>();
                    pendingPayload.put("kind", "SALE");
                    pendingPayload.put("paymentMode", paymentMode);
                    pendingPayload.put("customerLabel", customerLabel);
                    if (customerId != null) pendingPayload.put("customerId", customerId.toString());
                    pendingPayload.put("requestedQuantity", qty);
                    pendingPayload.put("query", search.query());

                    VoiceDraftEntity draft = voiceDraftService.saveDraft(
                        ctx,
                        targetDraftId,
                        "SALE",
                        language,
                        rawTranscript,
                        pendingPayload,
                        search.matches(),
                        "NEEDS_CLARIFICATION"
                    );
                    activityService.recordSuccess(
                        ctx,
                        "VOICE_CLARIFICATION_REQUESTED",
                        "VOICE_DRAFT",
                        draft.getId(),
                        "Clarification needed for '" + search.query() + "' (" + search.matchCount() + " variants)"
                    );
                    Map<String, Object> toolResp = new LinkedHashMap<>();
                    toolResp.put("status", "CLARIFICATION_REQUIRED");
                    toolResp.put("draftId", draft.getId().toString());
                    toolResp.put("query", search.query());
                    toolResp.put("requestedQuantity", qty);
                    toolResp.put("matches", search.matches().stream().map(this::productToMap).toList());
                    return new ToolExecutionOutcome(
                        toolResp,
                        draft,
                        true,
                        search.query(),
                        qty,
                        search.matches(),
                        false,
                        null,
                        null,
                        true,
                        "Clarification requested for " + search.query()
                    );
                }
                resolvedProduct = search.matches().get(0);
            } else {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "INVALID_ITEM", "message", "Each item requires productId or query"),
                    false,
                    "Sale item missing product identifier"
                );
            }

            if (resolvedProduct.stockQty() < qty) {
                return ToolExecutionOutcome.simple(
                    Map.of(
                        "status", "INSUFFICIENT_STOCK",
                        "productName", resolvedProduct.name(),
                        "availableQty", resolvedProduct.stockQty(),
                        "requestedQty", qty,
                        "unitLabel", resolvedProduct.unitLabel(),
                        "message", "Only " + resolvedProduct.stockQty() + " " + resolvedProduct.unitLabel()
                            + " available for " + resolvedProduct.name()
                    ),
                    false,
                    "Insufficient stock for " + resolvedProduct.name()
                );
            }

            BigDecimal lineTotal = resolvedProduct.unitPriceInr().multiply(BigDecimal.valueOf(qty));
            estimatedTotal = estimatedTotal.add(lineTotal);

            Map<String, Object> lineMap = new LinkedHashMap<>();
            lineMap.put("productId", resolvedProduct.id().toString());
            lineMap.put("sku", resolvedProduct.sku());
            lineMap.put("productName", resolvedProduct.name());
            lineMap.put("unitLabel", resolvedProduct.unitLabel());
            lineMap.put("quantity", qty);
            lineMap.put("unitPriceInr", resolvedProduct.unitPriceInr());
            draftItems.add(lineMap);
        }

        boolean requiresOwnerApproval = customer != null
            && "UDHAAR".equals(paymentMode)
            && customer.currentBalanceInr().add(estimatedTotal).compareTo(customer.creditLimitInr()) > 0;

        String idempotencyKey = "voice-sale-" + UUID.randomUUID();
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "SALE");
        proposal.put("idempotencyKey", idempotencyKey);
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        if (customerId != null) {
            proposal.put("customerId", customerId.toString());
        }
        proposal.put("customerLabel", customerLabel);
        proposal.put("paymentMode", paymentMode);
        proposal.put("items", draftItems);
        proposal.put("estimatedTotalInr", estimatedTotal);
        proposal.put("requiresOwnerApproval", requiresOwnerApproval);
        proposal.put("returnTo", "/voice");

        VoiceDraftEntity saved = voiceDraftService.saveDraft(
            ctx, targetDraftId, "SALE", language, rawTranscript, proposal, null, "READY"
        );
        proposal.put("draftId", saved.getId().toString());
        saved = voiceDraftService.saveDraft(
            ctx, saved.getId(), "SALE", language, rawTranscript, proposal, null, "READY"
        );

        activityService.recordSuccess(
            ctx,
            "VOICE_DRAFT_PREPARED",
            "VOICE_DRAFT",
            saved.getId(),
            "Prepared SALE draft (₹" + estimatedTotal + ", " + paymentMode + ") awaiting user confirmation"
        );

        Map<String, Object> toolResp = new LinkedHashMap<>();
        toolResp.put("status", "DRAFT_READY");
        toolResp.put("draftCreated", true);
        toolResp.put("draftId", saved.getId().toString());
        toolResp.put("estimatedTotalInr", estimatedTotal);
        toolResp.put("paymentMode", paymentMode);
        toolResp.put("customerLabel", customerLabel);
        toolResp.put("requiresOwnerApproval", requiresOwnerApproval);
        if (requiresOwnerApproval && customer != null) {
            toolResp.put(
                "ownerApprovalReason",
                "Udhaar credit balance + ₹" + estimatedTotal + " exceeds credit limit ₹" + customer.creditLimitInr()
            );
        }
        toolResp.put("items", draftItems);
        toolResp.put("instruction", "Read back the items and total ₹" + estimatedTotal + " and ask the shopkeeper to tap Confirm in the app.");

        return new ToolExecutionOutcome(
            toolResp, saved, false, null, null, List.of(), false, null, null, true,
            "Prepared SALE draft ₹" + estimatedTotal
        );
    }

    private ToolExecutionOutcome preparePaymentDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        UUID customerId = parseUuid(stringArg(args, "customerId"), "customerId");
        BigDecimal amount = decimalArg(args, "amountInr");
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "INVALID_AMOUNT", "message", "Ask the shopkeeper for a valid positive payment amount."),
                false,
                "Invalid payment amount"
            );
        }

        CustomerResponse customer = udhaarService.getCustomer(ctx, customerId);
        if (amount.compareTo(customer.currentBalanceInr()) > 0) {
            return ToolExecutionOutcome.simple(
                Map.of(
                    "status", "OVERPAYMENT_NOT_ALLOWED",
                    "customerName", customer.name(),
                    "currentBalanceInr", customer.currentBalanceInr(),
                    "requestedAmountInr", amount,
                    "message", "Payment ₹" + amount + " exceeds outstanding balance ₹" + customer.currentBalanceInr()
                ),
                false,
                "Overpayment rejected"
            );
        }

        String paymentMode = StringUtils.hasText(stringArg(args, "paymentMode"))
            ? stringArg(args, "paymentMode").trim().toUpperCase()
            : "CASH";
        if (!Set.of("CASH", "UPI", "BANK_TRANSFER").contains(paymentMode)) {
            paymentMode = "CASH";
        }

        BigDecimal projectedRemaining = customer.currentBalanceInr().subtract(amount);
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "PAYMENT");
        proposal.put("idempotencyKey", "voice-pay-" + UUID.randomUUID());
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("customerId", customer.id().toString());
        proposal.put("customerName", customer.name());
        proposal.put("shopName", customer.shopName());
        proposal.put("previousOutstanding", customer.currentBalanceInr());
        proposal.put("paymentAmount", amount);
        proposal.put("projectedRemaining", projectedRemaining);
        proposal.put("paymentMode", paymentMode);
        proposal.put("note", StringUtils.hasText(stringArg(args, "note")) ? stringArg(args, "note") : "Voice udhaar payment");
        proposal.put("returnTo", "/voice");

        VoiceDraftEntity saved = voiceDraftService.saveDraft(
            ctx, targetDraftId, "PAYMENT", language, rawTranscript, proposal, null, "READY"
        );
        proposal.put("draftId", saved.getId().toString());
        saved = voiceDraftService.saveDraft(
            ctx, saved.getId(), "PAYMENT", language, rawTranscript, proposal, null, "READY"
        );

        activityService.recordSuccess(
            ctx,
            "VOICE_DRAFT_PREPARED",
            "VOICE_DRAFT",
            saved.getId(),
            "Prepared PAYMENT draft for " + customer.name() + " (₹" + amount + ")"
        );

        Map<String, Object> toolResp = new LinkedHashMap<>();
        toolResp.put("status", "DRAFT_READY");
        toolResp.put("draftCreated", true);
        toolResp.put("draftId", saved.getId().toString());
        toolResp.put("customerName", customer.name());
        toolResp.put("shopName", customer.shopName());
        toolResp.put("previousOutstanding", customer.currentBalanceInr());
        toolResp.put("paymentAmount", amount);
        toolResp.put("projectedRemaining", projectedRemaining);
        toolResp.put("paymentMode", paymentMode);
        toolResp.put("instruction", "Read back payment ₹" + amount + " for " + customer.name()
            + " (balance ₹" + customer.currentBalanceInr() + " to ₹" + projectedRemaining + ") and ask them to tap Confirm.");

        return new ToolExecutionOutcome(
            toolResp, saved, false, null, null, List.of(), false, null, null, true,
            "Prepared PAYMENT draft ₹" + amount
        );
    }

    private ToolExecutionOutcome prepareCreditDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        UUID customerId = parseUuid(stringArg(args, "customerId"), "customerId");
        BigDecimal amount = decimalArg(args, "amountInr");
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "INVALID_AMOUNT", "message", "Credit amount must be positive."),
                false,
                "Invalid credit amount"
            );
        }

        CustomerResponse customer = udhaarService.getCustomer(ctx, customerId);
        boolean exceedsLimit = customer.currentBalanceInr().add(amount).compareTo(customer.creditLimitInr()) > 0;

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "CREDIT");
        proposal.put("idempotencyKey", "voice-credit-" + UUID.randomUUID());
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("customerId", customer.id().toString());
        proposal.put("customerName", customer.name());
        proposal.put("shopName", customer.shopName());
        proposal.put("previousOutstanding", customer.currentBalanceInr());
        proposal.put("creditLimitInr", customer.creditLimitInr());
        proposal.put("creditAmount", amount);
        proposal.put("requiresOwnerApproval", exceedsLimit);
        proposal.put("note", StringUtils.hasText(stringArg(args, "note")) ? stringArg(args, "note") : "Voice udhaar credit");
        proposal.put("returnTo", "/voice");

        VoiceDraftEntity saved = voiceDraftService.saveDraft(
            ctx, targetDraftId, "CREDIT", language, rawTranscript, proposal, null, "READY"
        );
        proposal.put("draftId", saved.getId().toString());
        saved = voiceDraftService.saveDraft(
            ctx, saved.getId(), "CREDIT", language, rawTranscript, proposal, null, "READY"
        );

        activityService.recordSuccess(
            ctx,
            "VOICE_DRAFT_PREPARED",
            "VOICE_DRAFT",
            saved.getId(),
            "Prepared CREDIT draft for " + customer.name() + " (₹" + amount + ")"
        );

        return new ToolExecutionOutcome(
            Map.of(
                "status", "DRAFT_READY",
                "draftId", saved.getId().toString(),
                "creditAmount", amount,
                "requiresOwnerApproval", exceedsLimit
            ),
            saved, false, null, null, List.of(), false, null, null, true,
            "Prepared CREDIT draft ₹" + amount
        );
    }

    @SuppressWarnings("unchecked")
    private ToolExecutionOutcome prepareStockAdjustmentDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        Object rawItemsObj = args.get("items");
        if (!(rawItemsObj instanceof List<?> rawItems) || rawItems.isEmpty()) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Product and quantityDelta are required."),
                false,
                "Stock draft missing product"
            );
        }
        Map<String, Object> item = (Map<String, Object>) rawItems.get(0);
        UUID productId = parseUuid(stringArg(item, "productId"), "productId");
        int delta = intArg(item, "quantityDelta", 0);
        if (delta == 0) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "INVALID_DELTA", "message", "quantityDelta must be non-zero."),
                false,
                "Invalid stock adjustment delta"
            );
        }
        ProductResponse product = productService.getProduct(ctx, productId);
        int resulting = product.stockQty() + delta;
        if (resulting < 0) {
            return ToolExecutionOutcome.simple(
                Map.of(
                    "status", "INSUFFICIENT_STOCK",
                    "productName", product.name(),
                    "availableQty", product.stockQty(),
                    "message", "Adjustment would make stock negative for " + product.name()
                ),
                false,
                "Negative stock adjustment rejected"
            );
        }

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "STOCK_ADJUSTMENT");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("productId", product.id().toString());
        proposal.put("sku", product.sku());
        proposal.put("productName", product.name());
        proposal.put("unitLabel", product.unitLabel());
        proposal.put("currentStockQty", product.stockQty());
        proposal.put("quantityDelta", delta);
        proposal.put("projectedStockQty", resulting);
        proposal.put("reason", StringUtils.hasText(stringArg(args, "note")) ? stringArg(args, "note") : "Voice stock update");
        proposal.put("returnTo", "/voice");

        VoiceDraftEntity saved = voiceDraftService.saveDraft(
            ctx, targetDraftId, "STOCK_ADJUSTMENT", language, rawTranscript, proposal, null, "READY"
        );
        proposal.put("draftId", saved.getId().toString());
        saved = voiceDraftService.saveDraft(
            ctx, saved.getId(), "STOCK_ADJUSTMENT", language, rawTranscript, proposal, null, "READY"
        );

        return new ToolExecutionOutcome(
            Map.of("status", "DRAFT_READY", "draftId", saved.getId().toString(), "projectedStockQty", resulting),
            saved, false, null, null, List.of(), false, null, null, true,
            "Prepared STOCK_ADJUSTMENT draft"
        );
    }

    @SuppressWarnings("unchecked")
    private ToolExecutionOutcome preparePoDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        UUID supplierId = parseUuid(stringArg(args, "supplierId"), "supplierId");
        SupplierResponse supplier = supplierService.getSupplier(ctx, supplierId);
        Object rawItemsObj = args.get("items");
        if (!(rawItemsObj instanceof List<?> rawItems) || rawItems.isEmpty()) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "At least one product item is required for PO."),
                false,
                "PO draft missing items"
            );
        }

        List<Map<String, Object>> poItems = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Object itemObj : rawItems) {
            Map<String, Object> itemMap = (Map<String, Object>) itemObj;
            UUID productId = parseUuid(stringArg(itemMap, "productId"), "productId");
            int qty = intArg(itemMap, "quantity", 0);
            if (qty <= 0) {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "INVALID_QUANTITY", "message", "PO quantity must be positive."),
                    false,
                    "Invalid PO quantity"
                );
            }
            ProductResponse prod = productService.getProduct(ctx, productId);
            BigDecimal unitCost = decimalArg(itemMap, "estimatedUnitCostInr");
            if (unitCost == null || unitCost.compareTo(BigDecimal.ZERO) <= 0) {
                unitCost = prod.unitPriceInr();
            }
            total = total.add(unitCost.multiply(BigDecimal.valueOf(qty)));
            poItems.add(Map.of(
                "productId", prod.id().toString(),
                "productName", prod.name(),
                "quantity", qty,
                "estimatedUnitCostInr", unitCost
            ));
        }

        StoreResponse store = storeService.getCurrentStore(ctx);
        boolean requiresApproval = total.compareTo(store.poApprovalLimitInr()) > 0;

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "PURCHASE_ORDER");
        proposal.put("idempotencyKey", "voice-po-" + UUID.randomUUID());
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("supplierId", supplier.id().toString());
        proposal.put("supplierName", supplier.name());
        proposal.put("items", poItems);
        proposal.put("estimatedTotalInr", total);
        proposal.put("requiresOwnerApproval", requiresApproval);
        proposal.put("sourceTranscript", rawTranscript);
        proposal.put("returnTo", "/voice");

        VoiceDraftEntity saved = voiceDraftService.saveDraft(
            ctx, targetDraftId, "PURCHASE_ORDER", language, rawTranscript, proposal, null, "READY"
        );
        proposal.put("draftId", saved.getId().toString());
        saved = voiceDraftService.saveDraft(
            ctx, saved.getId(), "PURCHASE_ORDER", language, rawTranscript, proposal, null, "READY"
        );

        Map<String, Object> poResp = new LinkedHashMap<>();
        poResp.put("status", "DRAFT_READY");
        poResp.put("draftCreated", true);
        poResp.put("draftId", saved.getId().toString());
        poResp.put("estimatedTotalInr", total);
        poResp.put("requiresOwnerApproval", requiresApproval);
        if (requiresApproval) {
            poResp.put(
                "ownerApprovalReason",
                "PO estimated total ₹" + total + " exceeds store approval threshold ₹" + store.poApprovalLimitInr()
            );
        }

        return new ToolExecutionOutcome(
            poResp,
            saved, false, null, null, List.of(), false, null, null, true,
            "Prepared PURCHASE_ORDER draft ₹" + total
        );
    }

    private ToolExecutionOutcome handleCancelDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID activeDraftId
    ) {
        UUID draftId = StringUtils.hasText(stringArg(args, "draftId"))
            ? parseUuid(stringArg(args, "draftId"), "draftId")
            : activeDraftId;
        if (draftId == null) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "NO_ACTIVE_DRAFT", "message", "No active draft to cancel."),
                true,
                "No active draft"
            );
        }
        String reason = StringUtils.hasText(stringArg(args, "reason")) ? stringArg(args, "reason") : "User cancelled";
        voiceDraftService.cancelDraft(ctx, draftId, reason);
        return new ToolExecutionOutcome(
            Map.of("status", "CANCELLED", "draftId", draftId.toString()),
            null, false, null, null, List.of(), true, draftId, reason, true,
            "Cancelled draft " + draftId
        );
    }

    private Map<String, Object> productToMap(ProductResponse p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("productId", p.id().toString());
        m.put("sku", p.sku());
        m.put("name", p.name());
        m.put("unitLabel", p.unitLabel());
        m.put("unitPriceInr", p.unitPriceInr());
        m.put("stockQty", p.stockQty());
        m.put("lowStock", p.lowStock());
        return m;
    }

    private Map<String, Object> prepareDraftProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("actionType", Map.of("type", "STRING", "description", "SALE|PAYMENT|CREDIT|STOCK_ADJUSTMENT|PURCHASE_ORDER"));
        props.put("draftId", Map.of("type", "STRING", "description", "Existing draft UUID on correction"));
        props.put("rawTranscript", Map.of("type", "STRING", "description", "User request summary"));
        props.put("language", Map.of("type", "STRING", "description", "hi|hinglish|en"));
        props.put("paymentMode", Map.of("type", "STRING", "description", "CASH|UPI|UDHAAR|BANK_TRANSFER"));
        props.put("customerId", Map.of("type", "STRING"));
        props.put("customerLabel", Map.of("type", "STRING"));
        props.put("supplierId", Map.of("type", "STRING"));
        props.put("amountInr", Map.of("type", "NUMBER"));
        props.put("note", Map.of("type", "STRING"));
        props.put("items", Map.of(
            "type", "ARRAY",
            "items", Map.of(
                "type", "OBJECT",
                "properties", Map.of(
                    "productId", Map.of("type", "STRING"),
                    "query", Map.of("type", "STRING"),
                    "quantity", Map.of("type", "INTEGER"),
                    "quantityDelta", Map.of("type", "INTEGER"),
                    "estimatedUnitCostInr", Map.of("type", "NUMBER")
                )
            )
        ));
        return props;
    }

    private Map<String, Object> fn(
        String name,
        String description,
        Map<String, Object> properties,
        List<String> required
    ) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "OBJECT");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return Map.of(
            "name", name,
            "description", description,
            "parameters", schema
        );
    }

    private UUID parseUuid(String value, String fieldName) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(fieldName + " is required");
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(fieldName + " must be a valid UUID");
        }
    }

    private String stringArg(Map<String, Object> args, String key) {
        Object val = args.get(key);
        return val != null ? String.valueOf(val) : null;
    }

    private int intArg(Map<String, Object> args, String key, int fallback) {
        Object val = args.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private BigDecimal decimalArg(Map<String, Object> args, String key) {
        Object val = args.get(key);
        if (val instanceof Number n) {
            return BigDecimal.valueOf(n.doubleValue());
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private String maskPhone(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return null;
        }
        String digits = rawPhone.replaceAll("\\D+", "");
        if (digits.length() >= 4) {
            return "••••" + digits.substring(digits.length() - 4);
        }
        return "••••";
    }

    private String sanitizeErrorMessage(String msg) {
        if (!StringUtils.hasText(msg)) {
            return "Lookup or validation failed";
        }
        return msg.length() <= 180 ? msg : msg.substring(0, 177) + "...";
    }
}
