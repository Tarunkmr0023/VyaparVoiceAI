package com.vyaparvoice.voice;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.approval.ApprovalDtos.ApprovalResponse;
import com.vyaparvoice.approval.ApprovalService;
import com.vyaparvoice.common.PhoneValidation;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.SupportedLanguages;
import com.vyaparvoice.product.ProductDtos.ProductResponse;
import com.vyaparvoice.product.ProductDtos.ProductSearchResponse;
import com.vyaparvoice.product.ProductDtos.StockLevelResponse;
import com.vyaparvoice.product.ProductService;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.SupplierResponse;
import com.vyaparvoice.purchaseorder.SupplierService;
import com.vyaparvoice.sales.SaleDtos.SaleResponse;
import com.vyaparvoice.sales.SaleDtos.SaleSummaryResponse;
import com.vyaparvoice.sales.SaleService;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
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
        "get_low_stock_products",
        "get_out_of_stock_products",
        "search_customers",
        "get_customer_balance",
        "get_customer_ledger",
        "search_suppliers",
        "list_recent_sales",
        "get_sales_summary",
        "list_pending_approvals",
        "prepare_transaction_draft",
        "cancel_transaction_draft"
    );

    private final ProductService productService;
    private final UdhaarService udhaarService;
    private final SupplierService supplierService;
    private final StoreService storeService;
    private final VoiceDraftService voiceDraftService;
    private final ActivityService activityService;
    private final SaleService saleService;
    private final ApprovalService approvalService;

    public VoiceToolExecutor(
        ProductService productService,
        UdhaarService udhaarService,
        SupplierService supplierService,
        StoreService storeService,
        VoiceDraftService voiceDraftService,
        ActivityService activityService
    ) {
        this(
            productService,
            udhaarService,
            supplierService,
            storeService,
            voiceDraftService,
            activityService,
            null,
            null
        );
    }

    @Autowired
    public VoiceToolExecutor(
        ProductService productService,
        UdhaarService udhaarService,
        SupplierService supplierService,
        StoreService storeService,
        VoiceDraftService voiceDraftService,
        ActivityService activityService,
        SaleService saleService,
        ApprovalService approvalService
    ) {
        this.productService = productService;
        this.udhaarService = udhaarService;
        this.supplierService = supplierService;
        this.storeService = storeService;
        this.voiceDraftService = voiceDraftService;
        this.activityService = activityService;
        this.saleService = saleService;
        this.approvalService = approvalService;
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
                "get_low_stock_products",
                "List store products whose stock is at or below reorder level.",
                Map.of(
                    "offset", Map.of("type", "INTEGER", "description", "Pagination start offset (default 0)"),
                    "limit", Map.of("type", "INTEGER", "description", "Max results per page (default 12, max 25)")
                ),
                List.of()
            ),
            fn(
                "get_out_of_stock_products",
                "List store products that are currently out of stock (stockQty <= 0).",
                Map.of(
                    "offset", Map.of("type", "INTEGER", "description", "Pagination start offset (default 0)"),
                    "limit", Map.of("type", "INTEGER", "description", "Max results per page (default 12, max 25)")
                ),
                List.of()
            ),
            fn(
                "list_recent_sales",
                "List recent store bills/sales with status, paymentMode, customer, total, and items. Use to look up bills or find saleId before CANCEL_SALE.",
                Map.of(
                    "status", Map.of("type", "STRING", "description", "Optional filter: COMPLETED|CANCELLED|PENDING_APPROVAL"),
                    "paymentMode", Map.of("type", "STRING", "description", "Optional filter: CASH|UPI|UDHAAR"),
                    "limit", Map.of("type", "INTEGER", "description", "Max sales to return (default 10, max 25)")
                ),
                List.of()
            ),
            fn(
                "get_sales_summary",
                "Get authoritative store sales totals across Cash, UPI, Udhaar, money collected, outstanding Udhaar, and cancelled sales.",
                Map.of(),
                List.of()
            ),
            fn(
                "list_pending_approvals",
                "List store approval requests (e.g. PENDING PO or Udhaar credit-limit override approvals) for owner review.",
                Map.of(
                    "status", Map.of("type", "STRING", "description", "Optional status filter: PENDING|APPROVED|REJECTED (default PENDING)")
                ),
                List.of()
            ),
            fn(
                "prepare_transaction_draft",
                "Validate and stage a non-committed store operation draft for explicit UI tap confirmation.",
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
                case "get_low_stock_products" -> handleGetLowStockProducts(ctx, safeArgs);
                case "get_out_of_stock_products" -> handleGetOutOfStockProducts(ctx, safeArgs);
                case "search_customers" -> handleSearchCustomers(ctx, safeArgs);
                case "get_customer_balance" -> handleGetCustomerBalance(ctx, safeArgs);
                case "get_customer_ledger" -> handleGetCustomerLedger(ctx, safeArgs);
                case "search_suppliers" -> handleSearchSuppliers(ctx, safeArgs);
                case "list_recent_sales" -> handleListRecentSales(ctx, safeArgs);
                case "get_sales_summary" -> handleGetSalesSummary(ctx);
                case "list_pending_approvals" -> handleListPendingApprovals(ctx, safeArgs);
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

    private ToolExecutionOutcome handleGetLowStockProducts(StoreContext ctx, Map<String, Object> args) {
        return paginatedProductListOutcome(
            ctx,
            args,
            productService.getLowStockProducts(ctx),
            "VOICE_TOOL_GET_LOW_STOCK",
            "low-stock"
        );
    }

    private ToolExecutionOutcome handleGetOutOfStockProducts(StoreContext ctx, Map<String, Object> args) {
        return paginatedProductListOutcome(
            ctx,
            args,
            productService.listOutOfStockProducts(ctx),
            "VOICE_TOOL_GET_OUT_OF_STOCK",
            "out-of-stock"
        );
    }

    private ToolExecutionOutcome paginatedProductListOutcome(
        StoreContext ctx,
        Map<String, Object> args,
        List<ProductResponse> allMatches,
        String auditAction,
        String label
    ) {
        int offset = Math.max(0, intArg(args, "offset", 0));
        int limit = Math.min(Math.max(intArg(args, "limit", DEFAULT_PAGE_SIZE), 1), MAX_PAGE_SIZE);
        int totalMatches = allMatches.size();
        int fromIdx = Math.min(offset, totalMatches);
        int toIdx = Math.min(fromIdx + limit, totalMatches);
        List<ProductResponse> slice = allMatches.subList(fromIdx, toIdx);
        boolean hasMore = (offset + slice.size()) < totalMatches;

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("matchCount", totalMatches);
        payload.put("returnedCount", slice.size());
        payload.put("offset", offset);
        payload.put("limit", limit);
        payload.put("hasMore", hasMore);
        if (hasMore) {
            payload.put("nextOffset", offset + slice.size());
        }
        payload.put("products", slice.stream().map(this::productToMap).toList());

        activityService.recordSuccess(
            ctx,
            auditAction,
            "PRODUCT",
            null,
            auditAction.toLowerCase(Locale.ROOT) + " returned " + slice.size() + " of " + totalMatches + " " + label + " product(s)"
        );
        return ToolExecutionOutcome.simple(
            payload,
            true,
            "Found " + totalMatches + " " + label + " product(s)"
        );
    }

    private ToolExecutionOutcome handleListRecentSales(StoreContext ctx, Map<String, Object> args) {
        if (saleService == null) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "SERVICE_UNAVAILABLE", "message", "Sale service is unavailable."),
                false,
                "Sale service unavailable"
            );
        }
        String status = StringUtils.hasText(stringArg(args, "status")) ? stringArg(args, "status").trim().toUpperCase(Locale.ROOT) : null;
        String paymentMode = StringUtils.hasText(stringArg(args, "paymentMode")) ? stringArg(args, "paymentMode").trim().toUpperCase(Locale.ROOT) : null;
        int limit = Math.min(Math.max(intArg(args, "limit", 10), 1), MAX_PAGE_SIZE);
        var page = saleService.listSales(ctx, paymentMode, status, null, null, PageRequest.of(0, limit));
        List<SaleResponse> sales = page.getContent();

        List<Map<String, Object>> saleMaps = sales.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("saleId", s.id().toString());
            m.put("billNumber", s.billNumber());
            m.put("status", s.status());
            m.put("paymentMode", s.paymentMode());
            m.put("customerLabel", s.customerLabel());
            m.put("totalAmountInr", s.totalAmountInr());
            m.put("createdAt", s.createdAt().toString());
            m.put("items", s.items().stream().map(i -> i.productName() + " x" + i.quantity()).toList());
            return m;
        }).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("totalCount", page.getTotalElements());
        payload.put("returnedCount", saleMaps.size());
        payload.put("sales", saleMaps);

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_LIST_SALES",
            "SALE",
            null,
            "Listed " + saleMaps.size() + " recent sales"
        );
        return ToolExecutionOutcome.simple(payload, true, "Listed " + saleMaps.size() + " sale(s)");
    }

    private ToolExecutionOutcome handleGetSalesSummary(StoreContext ctx) {
        if (saleService == null) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "SERVICE_UNAVAILABLE", "message", "Sale service is unavailable."),
                false,
                "Sale service unavailable"
            );
        }
        SaleSummaryResponse summary = saleService.getSummary(ctx);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("completedCount", summary.completedSalesCount());
        payload.put("completedSalesTotalInr", summary.completedSalesTotalInr());
        payload.put("cashTotalInr", summary.cashCompletedTotalInr());
        payload.put("upiTotalInr", summary.upiCompletedTotalInr());
        payload.put("udhaarTotalInr", summary.udhaarCompletedTotalInr());
        payload.put("pendingCount", summary.pendingApprovalCreditCount());
        payload.put("pendingCreditTotalInr", summary.pendingApprovalCreditTotalInr());
        payload.put("udhaarCollectedInr", summary.udhaarPaymentsCollectedInr());
        payload.put("outstandingUdhaarInr", summary.outstandingUdhaarTotalInr());
        payload.put("moneyCollectedTotalInr", summary.moneyCollectedTotalInr());
        payload.put("cancelledCount", summary.cancelledSalesCount());
        payload.put("cancelledSalesTotalInr", summary.cancelledSalesTotalInr());

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_SALES_SUMMARY",
            "SALE",
            null,
            "Checked sales summary (completed=" + summary.completedSalesCount() + ", total=₹" + summary.completedSalesTotalInr() + ")"
        );
        return ToolExecutionOutcome.simple(payload, true, "Sales summary ₹" + summary.completedSalesTotalInr());
    }

    private ToolExecutionOutcome handleListPendingApprovals(StoreContext ctx, Map<String, Object> args) {
        if (approvalService == null) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "SERVICE_UNAVAILABLE", "message", "Approval service is unavailable."),
                false,
                "Approval service unavailable"
            );
        }
        String status = StringUtils.hasText(stringArg(args, "status")) ? stringArg(args, "status").trim().toUpperCase(Locale.ROOT) : "PENDING";
        List<ApprovalResponse> approvals = approvalService.listApprovals(ctx, status);

        List<Map<String, Object>> approvalMaps = approvals.stream().limit(MAX_PAGE_SIZE).map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("approvalId", a.id().toString());
            m.put("requestType", a.requestType());
            m.put("referenceId", a.referenceId().toString());
            m.put("title", a.title());
            m.put("subtitle", a.subtitle());
            m.put("amountInr", a.amountInr());
            m.put("limitInr", a.limitInr());
            m.put("status", a.status());
            m.put("createdAt", a.createdAt().toString());
            return m;
        }).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("statusFilter", status);
        payload.put("matchCount", approvals.size());
        payload.put("returnedCount", approvalMaps.size());
        payload.put("approvals", approvalMaps);

        activityService.recordSuccess(
            ctx,
            "VOICE_TOOL_LIST_APPROVALS",
            "APPROVAL",
            null,
            "Listed " + approvals.size() + " approval(s) with status " + status
        );
        return ToolExecutionOutcome.simple(payload, true, "Found " + approvals.size() + " approval(s)");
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
            case "CREATE_PRODUCT" -> prepareCreateProductDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "UPDATE_PRODUCT" -> prepareUpdateProductDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "CREATE_CUSTOMER" -> prepareCreateCustomerDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "UPDATE_CUSTOMER" -> prepareUpdateCustomerDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "CREATE_SUPPLIER" -> prepareCreateSupplierDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "CANCEL_SALE" -> prepareCancelSaleDraft(ctx, args, targetDraftId, language, rawTranscript);
            case "APPROVAL_DECISION" -> prepareApprovalDecisionDraft(ctx, args, targetDraftId, language, rawTranscript);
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

    private ToolExecutionOutcome prepareCreateProductDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        String name = firstNonBlank(stringArg(args, "productName"), stringArg(args, "name"));
        if (!StringUtils.hasText(name)) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Product name is required."),
                false,
                "Product name missing"
            );
        }
        BigDecimal unitPriceInr = decimalArg(args, "unitPriceInr");
        if (unitPriceInr == null) {
            unitPriceInr = decimalArg(args, "amountInr");
        }
        if (unitPriceInr == null || unitPriceInr.compareTo(BigDecimal.ZERO) < 0) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Valid unitPriceInr (>= 0) is required to add a product."),
                false,
                "Product price missing"
            );
        }

        String normalizedName = name.trim();
        String rawSku = stringArg(args, "sku");
        String sku = StringUtils.hasText(rawSku)
            ? rawSku.trim().toUpperCase(Locale.ROOT)
            : generateProductSku(normalizedName);
        if (StringUtils.hasText(rawSku)) {
            boolean skuExists = productService.searchProducts(ctx, sku).matches().stream()
                .anyMatch(p -> sku.equalsIgnoreCase(p.sku()));
            if (skuExists) {
                return ToolExecutionOutcome.simple(
                    Map.of("error", "DUPLICATE_SKU", "message", "SKU '" + sku + "' already exists in store."),
                    false,
                    "Duplicate SKU " + sku
                );
            }
        }

        String category = StringUtils.hasText(stringArg(args, "category")) ? stringArg(args, "category").trim() : "General";
        String unitLabel = StringUtils.hasText(stringArg(args, "unitLabel")) ? stringArg(args, "unitLabel").trim() : "pcs";
        int stockQty = Math.max(0, intArg(args, "stockQty", 0));
        int reorderLevel = Math.max(0, intArg(args, "reorderLevel", 5));
        List<String> aliases = stringListArg(args.get("aliases"));

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "CREATE_PRODUCT");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("sku", sku);
        proposal.put("name", normalizedName);
        proposal.put("category", category);
        proposal.put("unitLabel", unitLabel);
        proposal.put("unitPriceInr", unitPriceInr);
        proposal.put("stockQty", stockQty);
        proposal.put("reorderLevel", reorderLevel);
        proposal.put("aliases", aliases);
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("sku", sku);
        resp.put("name", normalizedName);
        resp.put("unitLabel", unitLabel);
        resp.put("unitPriceInr", unitPriceInr);
        resp.put("stockQty", stockQty);
        resp.put("reorderLevel", reorderLevel);

        return finalizeReadyDraft(
            ctx, targetDraftId, "CREATE_PRODUCT", language, rawTranscript, proposal, resp,
            "Prepared CREATE_PRODUCT draft for " + normalizedName
        );
    }

    private ToolExecutionOutcome prepareUpdateProductDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        ProductResponse existing;
        String rawProductId = stringArg(args, "productId");
        if (StringUtils.hasText(rawProductId)) {
            existing = productService.getProduct(ctx, parseUuid(rawProductId, "productId"));
        } else {
            String query = firstNonBlank(stringArg(args, "query"), stringArg(args, "productName"), stringArg(args, "name"));
            if (!StringUtils.hasText(query)) {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "MISSING_DETAILS", "message", "Provide productId or product name/SKU to edit."),
                    false,
                    "Product reference missing"
                );
            }
            ProductSearchResponse search = productService.searchProducts(ctx, query.trim());
            if (search.matches().isEmpty()) {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "PRODUCT_NOT_FOUND", "message", "No product matched '" + query.trim() + "'."),
                    false,
                    "Product not found"
                );
            }
            if (search.matches().size() > 1) {
                return ToolExecutionOutcome.simple(
                    Map.of(
                        "status", "CLARIFICATION_REQUIRED",
                        "message", "Multiple products match '" + query.trim() + "'. Ask user which exact variant to update.",
                        "matches", search.matches().stream().limit(DEFAULT_PAGE_SIZE).map(this::productToMap).toList()
                    ),
                    false,
                    "Product clarification needed"
                );
            }
            existing = search.matches().get(0);
        }

        String sku = StringUtils.hasText(stringArg(args, "sku")) ? stringArg(args, "sku").trim().toUpperCase(Locale.ROOT) : existing.sku();
        String name = firstNonBlank(stringArg(args, "productName"), stringArg(args, "name"));
        name = StringUtils.hasText(name) ? name.trim() : existing.name();
        String category = args.containsKey("category") ? (StringUtils.hasText(stringArg(args, "category")) ? stringArg(args, "category").trim() : null) : existing.category();
        String unitLabel = StringUtils.hasText(stringArg(args, "unitLabel")) ? stringArg(args, "unitLabel").trim() : existing.unitLabel();
        BigDecimal price = decimalArg(args, "unitPriceInr");
        if (price == null) {
            price = decimalArg(args, "amountInr");
        }
        BigDecimal unitPriceInr = price != null ? price : existing.unitPriceInr();
        if (unitPriceInr.compareTo(BigDecimal.ZERO) < 0) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "INVALID_PRICE", "message", "unitPriceInr cannot be negative."),
                false,
                "Negative unitPriceInr"
            );
        }
        int reorderLevel = Math.max(0, intArg(args, "reorderLevel", existing.reorderLevel()));
        List<String> aliases = args.containsKey("aliases") ? stringListArg(args.get("aliases")) : (existing.aliases() != null ? existing.aliases() : List.of());

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "UPDATE_PRODUCT");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("productId", existing.id().toString());
        proposal.put("previousName", existing.name());
        proposal.put("previousPriceInr", existing.unitPriceInr());
        proposal.put("sku", sku);
        proposal.put("name", name);
        proposal.put("category", category);
        proposal.put("unitLabel", unitLabel);
        proposal.put("unitPriceInr", unitPriceInr);
        proposal.put("reorderLevel", reorderLevel);
        proposal.put("aliases", aliases);
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("productId", existing.id().toString());
        resp.put("name", name);
        resp.put("sku", sku);
        resp.put("unitLabel", unitLabel);
        resp.put("unitPriceInr", unitPriceInr);
        resp.put("reorderLevel", reorderLevel);

        return finalizeReadyDraft(
            ctx, targetDraftId, "UPDATE_PRODUCT", language, rawTranscript, proposal, resp,
            "Prepared UPDATE_PRODUCT draft for " + name
        );
    }

    private ToolExecutionOutcome prepareCreateCustomerDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        String name = firstNonBlank(stringArg(args, "name"), stringArg(args, "customerLabel"));
        if (!StringUtils.hasText(name)) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Customer name is required."),
                false,
                "Customer name missing"
            );
        }
        String normalizedName = name.trim();
        String shopName = StringUtils.hasText(stringArg(args, "shopName")) ? stringArg(args, "shopName").trim() : null;
        String phone = StringUtils.hasText(stringArg(args, "phone")) ? stringArg(args, "phone").trim() : null;
        if (phone != null) {
            if (!PhoneValidation.isValidOptionalTenDigit(phone)) {
                return ToolExecutionOutcome.simple(
                    Map.of("error", "INVALID_PHONE_NUMBER", "message", PhoneValidation.INVALID_PHONE_MESSAGE + "."),
                    false,
                    "Invalid customer phone"
                );
            }
            boolean duplicatePhone = udhaarService.searchCustomers(ctx, phone).stream()
                .anyMatch(c -> phone.equalsIgnoreCase(c.phone()));
            if (duplicatePhone) {
                return ToolExecutionOutcome.simple(
                    Map.of("error", "DUPLICATE_CUSTOMER", "message", "A customer with phone '" + phone + "' already exists in this store."),
                    false,
                    "Duplicate customer phone"
                );
            }
        }
        BigDecimal requestedLimit = decimalArg(args, "creditLimitInr");
        if (requestedLimit == null) {
            requestedLimit = decimalArg(args, "amountInr");
        }
        StoreResponse store = storeService.getCurrentStore(ctx);
        BigDecimal creditLimitInr = requestedLimit != null ? requestedLimit : store.defaultCreditLimitInr();
        if (creditLimitInr.compareTo(BigDecimal.ZERO) < 0) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "INVALID_CREDIT_LIMIT", "message", "Credit limit cannot be negative."),
                false,
                "Negative credit limit"
            );
        }

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "CREATE_CUSTOMER");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("name", normalizedName);
        proposal.put("shopName", shopName);
        proposal.put("phone", phone);
        proposal.put("creditLimitInr", creditLimitInr);
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("name", normalizedName);
        resp.put("shopName", shopName);
        resp.put("phone", maskPhone(phone));
        resp.put("creditLimitInr", creditLimitInr);

        return finalizeReadyDraft(
            ctx, targetDraftId, "CREATE_CUSTOMER", language, rawTranscript, proposal, resp,
            "Prepared CREATE_CUSTOMER draft for " + normalizedName
        );
    }

    private ToolExecutionOutcome prepareUpdateCustomerDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        CustomerResponse existing;
        String rawCustomerId = stringArg(args, "customerId");
        if (StringUtils.hasText(rawCustomerId)) {
            existing = udhaarService.getCustomer(ctx, parseUuid(rawCustomerId, "customerId"));
        } else {
            String query = firstNonBlank(stringArg(args, "query"), stringArg(args, "customerLabel"), stringArg(args, "name"));
            if (!StringUtils.hasText(query)) {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "MISSING_DETAILS", "message", "Provide customerId or customer name to edit."),
                    false,
                    "Customer reference missing"
                );
            }
            List<CustomerResponse> matches = udhaarService.searchCustomers(ctx, query.trim());
            if (matches.isEmpty()) {
                return ToolExecutionOutcome.simple(
                    Map.of("status", "CUSTOMER_NOT_FOUND", "message", "No customer matched '" + query.trim() + "'."),
                    false,
                    "Customer not found"
                );
            }
            if (matches.size() > 1) {
                List<Map<String, Object>> candidates = matches.stream().limit(DEFAULT_PAGE_SIZE).map(c -> {
                    Map<String, Object> cm = new LinkedHashMap<>();
                    cm.put("customerId", c.id().toString());
                    cm.put("name", c.name());
                    cm.put("shopName", c.shopName());
                    String hint = maskPhone(c.phone());
                    if (hint != null) cm.put("phoneHint", hint);
                    return cm;
                }).toList();
                return ToolExecutionOutcome.simple(
                    Map.of(
                        "status", "CLARIFICATION_REQUIRED",
                        "message", "Multiple customers match '" + query.trim() + "'. Ask user which exact customer to update.",
                        "matches", candidates
                    ),
                    false,
                    "Customer clarification needed"
                );
            }
            existing = matches.get(0);
        }

        String updatedName = firstNonBlank(stringArg(args, "name"), stringArg(args, "customerLabel"));
        updatedName = StringUtils.hasText(updatedName) ? updatedName.trim() : existing.name();
        String shopName = args.containsKey("shopName")
            ? (StringUtils.hasText(stringArg(args, "shopName")) ? stringArg(args, "shopName").trim() : null)
            : existing.shopName();
        String phone = existing.phone();
        if (args.containsKey("phone")) {
            String rawPhone = stringArg(args, "phone");
            phone = StringUtils.hasText(rawPhone) ? rawPhone.trim() : null;
            if (phone != null && !PhoneValidation.isValidOptionalTenDigit(phone)) {
                return ToolExecutionOutcome.simple(
                    Map.of("error", "INVALID_PHONE_NUMBER", "message", PhoneValidation.INVALID_PHONE_MESSAGE + "."),
                    false,
                    "Invalid customer phone"
                );
            }
        }
        BigDecimal requestedLimit = decimalArg(args, "creditLimitInr");
        if (requestedLimit == null) {
            requestedLimit = decimalArg(args, "amountInr");
        }
        BigDecimal creditLimitInr = requestedLimit != null ? requestedLimit : existing.creditLimitInr();
        if (creditLimitInr.compareTo(BigDecimal.ZERO) < 0) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "INVALID_CREDIT_LIMIT", "message", "Credit limit cannot be negative."),
                false,
                "Negative credit limit"
            );
        }

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "UPDATE_CUSTOMER");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("customerId", existing.id().toString());
        proposal.put("previousName", existing.name());
        proposal.put("previousCreditLimitInr", existing.creditLimitInr());
        proposal.put("name", updatedName);
        proposal.put("shopName", shopName);
        proposal.put("phone", phone);
        proposal.put("creditLimitInr", creditLimitInr);
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("customerId", existing.id().toString());
        resp.put("name", updatedName);
        resp.put("shopName", shopName);
        resp.put("creditLimitInr", creditLimitInr);

        return finalizeReadyDraft(
            ctx, targetDraftId, "UPDATE_CUSTOMER", language, rawTranscript, proposal, resp,
            "Prepared UPDATE_CUSTOMER draft for " + updatedName
        );
    }

    private ToolExecutionOutcome prepareCreateSupplierDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        String name = firstNonBlank(stringArg(args, "supplierName"), stringArg(args, "name"));
        if (!StringUtils.hasText(name)) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Supplier name is required."),
                false,
                "Supplier name missing"
            );
        }
        String normalizedName = name.trim();
        boolean duplicate = supplierService.searchSuppliers(ctx, normalizedName).stream()
            .anyMatch(s -> normalizedName.equalsIgnoreCase(s.name()));
        if (duplicate) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "DUPLICATE_SUPPLIER", "message", "Supplier '" + normalizedName + "' already exists in this store."),
                false,
                "Duplicate supplier"
            );
        }

        String contactName = StringUtils.hasText(stringArg(args, "contactName")) ? stringArg(args, "contactName").trim() : null;
        String phone = StringUtils.hasText(stringArg(args, "phone")) ? stringArg(args, "phone").trim() : null;
        if (phone != null && !PhoneValidation.isValidOptionalTenDigit(phone)) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "INVALID_PHONE_NUMBER", "message", PhoneValidation.INVALID_PHONE_MESSAGE + "."),
                false,
                "Invalid supplier phone"
            );
        }
        String gstin = StringUtils.hasText(stringArg(args, "gstin")) ? stringArg(args, "gstin").trim().toUpperCase(Locale.ROOT) : null;
        String address = StringUtils.hasText(stringArg(args, "address")) ? stringArg(args, "address").trim() : null;

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "CREATE_SUPPLIER");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("name", normalizedName);
        proposal.put("contactName", contactName);
        proposal.put("phone", phone);
        proposal.put("gstin", gstin);
        proposal.put("address", address);
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("name", normalizedName);
        resp.put("contactName", contactName);
        resp.put("phone", maskPhone(phone));

        return finalizeReadyDraft(
            ctx, targetDraftId, "CREATE_SUPPLIER", language, rawTranscript, proposal, resp,
            "Prepared CREATE_SUPPLIER draft for " + normalizedName
        );
    }

    private ToolExecutionOutcome prepareCancelSaleDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        if (!ctx.isOwner()) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "OWNER_PERMISSION_REQUIRED", "message", "Only store owners can cancel/reverse completed sales."),
                false,
                "Owner permission required for sale reversal"
            );
        }
        if (saleService == null) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "SERVICE_UNAVAILABLE", "message", "Sale service is unavailable."),
                false,
                "Sale service unavailable"
            );
        }
        UUID saleId = parseUuid(stringArg(args, "saleId"), "saleId");
        SaleResponse sale = saleService.getSale(ctx, saleId);
        if (!"COMPLETED".equalsIgnoreCase(sale.status())) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "SALE_NOT_CANCELLABLE", "message", "Only COMPLETED sales can be cancelled (current status: " + sale.status() + ")."),
                false,
                "Sale not cancellable"
            );
        }
        String reason = firstNonBlank(stringArg(args, "reason"), stringArg(args, "note"));
        if (!StringUtils.hasText(reason)) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Ask the shopkeeper for a brief cancellation reason before staging CANCEL_SALE."),
                false,
                "Cancellation reason missing"
            );
        }

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "CANCEL_SALE");
        proposal.put("idempotencyKey", "voice-cancel-sale-" + UUID.randomUUID());
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("saleId", sale.id().toString());
        proposal.put("billNumber", sale.billNumber());
        proposal.put("customerLabel", sale.customerLabel());
        proposal.put("paymentMode", sale.paymentMode());
        proposal.put("totalAmountInr", sale.totalAmountInr());
        proposal.put("reason", reason.trim());
        proposal.put("items", sale.items().stream().map(i -> {
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("productId", i.productId().toString());
            im.put("productName", i.productName());
            im.put("quantity", i.quantity());
            im.put("lineTotalInr", i.lineTotalInr());
            return im;
        }).toList());
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("saleId", sale.id().toString());
        resp.put("billNumber", sale.billNumber());
        resp.put("totalAmountInr", sale.totalAmountInr());
        resp.put("reason", reason.trim());

        return finalizeReadyDraft(
            ctx, targetDraftId, "CANCEL_SALE", language, rawTranscript, proposal, resp,
            "Prepared CANCEL_SALE draft for " + sale.billNumber()
        );
    }

    private ToolExecutionOutcome prepareApprovalDecisionDraft(
        StoreContext ctx,
        Map<String, Object> args,
        UUID targetDraftId,
        String language,
        String rawTranscript
    ) {
        if (!ctx.isOwner()) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "OWNER_PERMISSION_REQUIRED", "message", "Only store owners can decide approvals."),
                false,
                "Owner permission required for approvals"
            );
        }
        if (approvalService == null) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "SERVICE_UNAVAILABLE", "message", "Approval service is unavailable."),
                false,
                "Approval service unavailable"
            );
        }
        UUID approvalId = parseUuid(stringArg(args, "approvalId"), "approvalId");
        String decision = StringUtils.hasText(stringArg(args, "decision"))
            ? stringArg(args, "decision").trim().toUpperCase(Locale.ROOT)
            : null;
        if (!"APPROVE".equals(decision) && !"REJECT".equals(decision)) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "decision must be APPROVE or REJECT."),
                false,
                "Approval decision missing"
            );
        }
        String reason = firstNonBlank(stringArg(args, "reason"), stringArg(args, "note"));
        if ("REJECT".equals(decision) && !StringUtils.hasText(reason)) {
            return ToolExecutionOutcome.simple(
                Map.of("status", "MISSING_DETAILS", "message", "Ask the owner for a rejection reason before staging REJECT."),
                false,
                "Rejection reason missing"
            );
        }

        ApprovalResponse approval = approvalService.getApproval(ctx, approvalId);
        if (!"PENDING".equalsIgnoreCase(approval.status())) {
            return ToolExecutionOutcome.simple(
                Map.of("error", "APPROVAL_ALREADY_DECIDED", "message", "Approval is already " + approval.status() + "."),
                false,
                "Approval already decided"
            );
        }

        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("kind", "APPROVAL_DECISION");
        proposal.put("sourceLabel", "Voice Assistant (\"" + rawTranscript + "\")");
        proposal.put("approvalId", approval.id().toString());
        proposal.put("requestType", approval.requestType());
        proposal.put("referenceId", approval.referenceId().toString());
        proposal.put("title", approval.title());
        proposal.put("subtitle", approval.subtitle());
        proposal.put("amountInr", approval.amountInr());
        proposal.put("decision", decision);
        if (StringUtils.hasText(reason)) {
            proposal.put("reason", reason.trim());
        }
        proposal.put("returnTo", "/voice");

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("approvalId", approval.id().toString());
        resp.put("decision", decision);
        resp.put("title", approval.title());
        resp.put("amountInr", approval.amountInr());

        return finalizeReadyDraft(
            ctx, targetDraftId, "APPROVAL_DECISION", language, rawTranscript, proposal, resp,
            "Prepared APPROVAL_DECISION (" + decision + ") draft"
        );
    }

    private ToolExecutionOutcome finalizeReadyDraft(
        StoreContext ctx,
        UUID targetDraftId,
        String actionType,
        String language,
        String rawTranscript,
        Map<String, Object> proposal,
        Map<String, Object> resp,
        String summary
    ) {
        VoiceDraftEntity saved = voiceDraftService.saveDraft(
            ctx, targetDraftId, actionType, language, rawTranscript, proposal, null, "READY"
        );
        proposal.put("draftId", saved.getId().toString());
        saved = voiceDraftService.saveDraft(
            ctx, saved.getId(), actionType, language, rawTranscript, proposal, null, "READY"
        );

        resp.put("status", "DRAFT_READY");
        resp.put("draftCreated", true);
        resp.put("draftId", saved.getId().toString());

        return new ToolExecutionOutcome(
            resp,
            saved, false, null, null, List.of(), false, null, null, true,
            summary
        );
    }

    private String generateProductSku(String name) {
        String cleaned = name.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        String prefix = cleaned.isEmpty() ? "ITEM" : cleaned.substring(0, Math.min(4, cleaned.length()));
        String suffix = UUID.randomUUID().toString().substring(0, 4).toUpperCase(Locale.ROOT);
        return "SKU-" + prefix + "-" + suffix;
    }

    private String firstNonBlank(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String c : candidates) {
            if (StringUtils.hasText(c)) {
                return c;
            }
        }
        return null;
    }

    private List<String> stringListArg(Object raw) {
        if (raw instanceof List<?> list) {
            return list.stream()
                .map(item -> item != null ? String.valueOf(item).trim() : "")
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        }
        if (raw instanceof String s && StringUtils.hasText(s)) {
            List<String> parsed = new ArrayList<>();
            for (String part : s.split(",")) {
                if (StringUtils.hasText(part)) {
                    parsed.add(part.trim());
                }
            }
            return parsed.stream().distinct().toList();
        }
        return List.of();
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
        props.put("actionType", Map.of(
            "type", "STRING",
            "description", "SALE|PAYMENT|CREDIT|STOCK_ADJUSTMENT|PURCHASE_ORDER|CREATE_PRODUCT|UPDATE_PRODUCT|CREATE_CUSTOMER|UPDATE_CUSTOMER|CREATE_SUPPLIER|CANCEL_SALE|APPROVAL_DECISION"
        ));
        props.put("draftId", Map.of("type", "STRING", "description", "Existing draft UUID on correction"));
        props.put("rawTranscript", Map.of("type", "STRING", "description", "User request summary"));
        props.put("language", Map.of("type", "STRING", "description", SupportedLanguages.pipeDelimitedCodes()));
        props.put("paymentMode", Map.of("type", "STRING", "description", "CASH|UPI|UDHAAR|BANK_TRANSFER"));
        props.put("customerId", Map.of("type", "STRING"));
        props.put("customerLabel", Map.of("type", "STRING"));
        props.put("supplierId", Map.of("type", "STRING"));
        props.put("amountInr", Map.of("type", "NUMBER"));
        props.put("note", Map.of("type", "STRING"));
        props.put("productId", Map.of("type", "STRING", "description", "Target product UUID for UPDATE_PRODUCT"));
        props.put("sku", Map.of("type", "STRING", "description", "Product SKU for CREATE_PRODUCT or UPDATE_PRODUCT"));
        props.put("productName", Map.of("type", "STRING", "description", "Product name for CREATE_PRODUCT or UPDATE_PRODUCT"));
        props.put("name", Map.of("type", "STRING", "description", "Entity name for CREATE/UPDATE_PRODUCT, CUSTOMER, or CREATE_SUPPLIER"));
        props.put("category", Map.of("type", "STRING", "description", "Product category"));
        props.put("unitLabel", Map.of("type", "STRING", "description", "Product unit label e.g. pkt, kg, L, pcs"));
        props.put("unitPriceInr", Map.of("type", "NUMBER", "description", "Selling price in INR for product create/update"));
        props.put("stockQty", Map.of("type", "INTEGER", "description", "Initial opening stock for CREATE_PRODUCT"));
        props.put("reorderLevel", Map.of("type", "INTEGER", "description", "Reorder alert threshold"));
        props.put("aliases", Map.of("type", "ARRAY", "items", Map.of("type", "STRING"), "description", "Search aliases or Hinglish names"));
        props.put("shopName", Map.of("type", "STRING", "description", "Customer shop name"));
        props.put("phone", Map.of("type", "STRING", "description", "Exact 10-digit phone number without +91 or prefix for customer or supplier"));
        props.put("creditLimitInr", Map.of("type", "NUMBER", "description", "Customer Udhaar credit limit in INR"));
        props.put("supplierName", Map.of("type", "STRING", "description", "Supplier business name for CREATE_SUPPLIER"));
        props.put("contactName", Map.of("type", "STRING", "description", "Supplier contact person"));
        props.put("gstin", Map.of("type", "STRING", "description", "Supplier GSTIN"));
        props.put("address", Map.of("type", "STRING", "description", "Supplier address"));
        props.put("saleId", Map.of("type", "STRING", "description", "Completed sale UUID for CANCEL_SALE"));
        props.put("approvalId", Map.of("type", "STRING", "description", "Pending approval UUID for APPROVAL_DECISION"));
        props.put("decision", Map.of("type", "STRING", "description", "APPROVE or REJECT for APPROVAL_DECISION"));
        props.put("reason", Map.of("type", "STRING", "description", "Reason for CANCEL_SALE, STOCK_ADJUSTMENT, or REJECT"));
        props.put("query", Map.of("type", "STRING", "description", "Product/customer search hint when UUID is not passed directly"));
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
