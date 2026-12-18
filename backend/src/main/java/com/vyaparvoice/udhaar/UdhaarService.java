package com.vyaparvoice.udhaar;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.approval.ApprovalRequestEntity;
import com.vyaparvoice.approval.ApprovalRequestRepository;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.HashUtil;
import com.vyaparvoice.common.PhoneValidation;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.SearchQueryMatcher;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.store.StoreEntity;
import com.vyaparvoice.store.StoreRepository;
import com.vyaparvoice.udhaar.UdhaarDtos.BalanceResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.CreateCustomerRequest;
import com.vyaparvoice.udhaar.UdhaarDtos.CreditResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.CustomerResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.LedgerEntryResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.PaymentReceiptResponse;
import com.vyaparvoice.udhaar.UdhaarDtos.RecordCreditRequest;
import com.vyaparvoice.udhaar.UdhaarDtos.RecordPaymentRequest;
import com.vyaparvoice.udhaar.UdhaarDtos.UpdateCustomerRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class UdhaarService {

    public static final String ENTRY_CREDIT = "CREDIT";
    public static final String ENTRY_PAYMENT = "PAYMENT";
    public static final String ENTRY_CREDIT_REVERSAL = "CREDIT_REVERSAL";
    private static final Set<String> VALID_PAYMENT_MODES = Set.of("CASH", "UPI", "BANK_TRANSFER");

    public record CreditReversalOutcome(
        BigDecimal reversedDebtInr,
        BigDecimal excessAlreadyPaidInr,
        BigDecimal newBalanceInr,
        UUID ledgerEntryId
    ) {
    }

    private final CustomerRepository customerRepository;
    private final UdhaarLedgerEntryRepository ledgerRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final ActivityService activityService;
    private final StoreRepository storeRepository;

    public UdhaarService(
        CustomerRepository customerRepository,
        UdhaarLedgerEntryRepository ledgerRepository,
        ApprovalRequestRepository approvalRequestRepository,
        ActivityService activityService
    ) {
        this(customerRepository, ledgerRepository, approvalRequestRepository, activityService, null);
    }

    @Autowired
    public UdhaarService(
        CustomerRepository customerRepository,
        UdhaarLedgerEntryRepository ledgerRepository,
        ApprovalRequestRepository approvalRequestRepository,
        ActivityService activityService,
        StoreRepository storeRepository
    ) {
        this.customerRepository = customerRepository;
        this.ledgerRepository = ledgerRepository;
        this.approvalRequestRepository = approvalRequestRepository;
        this.activityService = activityService;
        this.storeRepository = storeRepository;
    }

    @Transactional(readOnly = true)
    public Page<CustomerResponse> listCustomers(StoreContext ctx, Pageable pageable) {
        return customerRepository
            .findByStoreIdOrderByCurrentBalanceInrDescNameAsc(ctx.storeId(), pageable)
            .map(CustomerResponse::from);
    }

    @Transactional(readOnly = true)
    public List<CustomerResponse> searchCustomers(StoreContext ctx, String query) {
        if (!StringUtils.hasText(query)) {
            throw new BusinessValidationException("EMPTY_SEARCH_QUERY", "Search query 'q' must not be blank");
        }
        String trimmed = query.trim();
        record ScoredCustomer(CustomerEntity entity, int score) {
        }

        return customerRepository.findByStoreIdOrderByNameAsc(ctx.storeId()).stream()
            .map(c -> {
                List<String> phoneFields = SearchQueryMatcher.phoneCandidates(c.getPhone());
                return new ScoredCustomer(
                    c,
                    SearchQueryMatcher.scoreMatch(
                        trimmed,
                        List.of(c.getName(), c.getShopName() != null ? c.getShopName() : ""),
                        phoneFields
                    )
                );
            })
            .filter(s -> s.score() > 0)
            .sorted(
                Comparator.comparingInt(ScoredCustomer::score).reversed()
                    .thenComparing(s -> s.entity().getCurrentBalanceInr(), Comparator.reverseOrder())
                    .thenComparing(s -> s.entity().getName(), String.CASE_INSENSITIVE_ORDER)
            )
            .map(s -> CustomerResponse.from(s.entity()))
            .toList();
    }

    @Transactional(readOnly = true)
    public BigDecimal getTotalCollectedPayments(StoreContext ctx) {
        return getTotalCollectedPayments(ctx, null, null);
    }

    @Transactional(readOnly = true)
    public BigDecimal getTotalCollectedPayments(StoreContext ctx, Instant fromTime, Instant toTime) {
        BigDecimal total = fromTime == null && toTime == null
            ? ledgerRepository.sumTotalPaymentsByStore(ctx.storeId())
            : ledgerRepository.sumTotalPaymentsByStoreInRange(ctx.storeId(), fromTime, toTime);
        return total != null ? total : BigDecimal.ZERO;
    }

    @Transactional(readOnly = true)
    public BigDecimal getTotalOutstandingBalance(StoreContext ctx) {
        return customerRepository.findByStoreIdOrderByNameAsc(ctx.storeId()).stream()
            .map(CustomerEntity::getCurrentBalanceInr)
            .filter(b -> b != null && b.compareTo(BigDecimal.ZERO) > 0)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional(readOnly = true)
    public CustomerResponse getCustomer(StoreContext ctx, UUID customerId) {
        return CustomerResponse.from(getStoreCustomerOrThrow(ctx.storeId(), customerId));
    }

    @Transactional
    public CustomerResponse createCustomer(StoreContext ctx, CreateCustomerRequest request) {
        String normalizedName = request.name().trim();
        String normalizedShopName = StringUtils.hasText(request.shopName()) ? request.shopName().trim() : null;
        String normalizedPhone = normalizeAndValidatePhone(request.phone());

        if (normalizedPhone != null
            && customerRepository.existsByStoreIdAndPhoneIgnoreCase(ctx.storeId(), normalizedPhone)) {
            throw new BusinessConflictException(
                "DUPLICATE_CUSTOMER",
                "A customer with phone '" + normalizedPhone + "' already exists in this store"
            );
        }

        BigDecimal defaultCreditLimit = storeRepository != null
            ? storeRepository.findById(ctx.storeId())
                .map(StoreEntity::getDefaultCreditLimitInr)
                .orElse(new BigDecimal("3500.00"))
            : new BigDecimal("3500.00");
        BigDecimal effectiveLimit = request.creditLimitInr() != null ? request.creditLimitInr() : defaultCreditLimit;

        CustomerEntity customer = new CustomerEntity();
        customer.setStoreId(ctx.storeId());
        customer.setName(normalizedName);
        customer.setShopName(normalizedShopName);
        customer.setPhone(normalizedPhone);
        customer.setCreditLimitInr(effectiveLimit);
        customer.setCurrentBalanceInr(BigDecimal.ZERO);

        CustomerEntity saved = customerRepository.save(customer);
        activityService.recordSuccess(
            ctx,
            "CUSTOMER_CREATED",
            "CUSTOMER",
            saved.getId(),
            "Created customer " + saved.getName() + " with credit limit ₹" + saved.getCreditLimitInr()
        );
        return CustomerResponse.from(saved);
    }

    @Transactional
    public CustomerResponse updateCustomer(StoreContext ctx, UUID customerId, UpdateCustomerRequest request) {
        CustomerEntity customer = customerRepository.findByIdAndStoreIdForUpdate(customerId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("CUSTOMER_NOT_FOUND", "Customer not found: " + customerId));

        String normalizedName = request.name().trim();
        String normalizedShopName = StringUtils.hasText(request.shopName()) ? request.shopName().trim() : null;
        String normalizedPhone = normalizeAndValidatePhone(request.phone());

        if (normalizedPhone != null
            && customerRepository.existsByStoreIdAndPhoneIgnoreCaseAndIdNot(ctx.storeId(), normalizedPhone, customerId)) {
            throw new BusinessConflictException(
                "DUPLICATE_CUSTOMER",
                "Another customer with phone '" + normalizedPhone + "' already exists in this store"
            );
        }

        // Preserve currentBalanceInr intentionally: balances must mutate strictly via credit/payment ledger entries.
        customer.setName(normalizedName);
        customer.setShopName(normalizedShopName);
        customer.setPhone(normalizedPhone);
        customer.setCreditLimitInr(request.creditLimitInr());

        CustomerEntity saved = customerRepository.save(customer);
        activityService.recordSuccess(
            ctx,
            "CUSTOMER_UPDATED",
            "CUSTOMER",
            saved.getId(),
            "Updated customer " + saved.getName() + " (limit ₹" + saved.getCreditLimitInr() + ")"
        );
        return CustomerResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public BalanceResponse getBalance(StoreContext ctx, UUID customerId) {
        CustomerEntity customer = getStoreCustomerOrThrow(ctx.storeId(), customerId);
        BigDecimal ledgerBalance = ledgerRepository.calculateLedgerBalance(ctx.storeId(), customerId);
        BigDecimal availableCredit = customer.getCreditLimitInr().subtract(customer.getCurrentBalanceInr());
        if (availableCredit.compareTo(BigDecimal.ZERO) < 0) {
            availableCredit = BigDecimal.ZERO;
        }
        return new BalanceResponse(
            customer.getId(),
            customer.getName(),
            customer.getShopName(),
            customer.getCurrentBalanceInr(),
            ledgerBalance,
            customer.getCreditLimitInr(),
            availableCredit,
            customer.getCurrentBalanceInr().compareTo(ledgerBalance) == 0
        );
    }

    @Transactional(readOnly = true)
    public Page<LedgerEntryResponse> getLedgerHistory(StoreContext ctx, UUID customerId, Pageable pageable) {
        getStoreCustomerOrThrow(ctx.storeId(), customerId);
        return ledgerRepository
            .findByStoreIdAndCustomerIdOrderByCreatedAtDesc(ctx.storeId(), customerId, pageable)
            .map(LedgerEntryResponse::from);
    }

    @Transactional(readOnly = true)
    public List<LedgerEntryResponse> getRecentPayments(StoreContext ctx, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        return ledgerRepository
            .findByStoreIdAndEntryTypeOrderByCreatedAtDesc(ctx.storeId(), ENTRY_PAYMENT, PageRequest.of(0, safeLimit))
            .stream()
            .map(LedgerEntryResponse::from)
            .toList();
    }

    private String normalizeAndValidatePhone(String rawPhone) {
        return PhoneValidation.normalizeOptionalTenDigit(rawPhone);
    }

    @Transactional
    public PaymentReceiptResponse recordPayment(
        StoreContext ctx,
        UUID customerId,
        RecordPaymentRequest request,
        String headerIdempotencyKey
    ) {
        String paymentMode = StringUtils.hasText(request.paymentMode())
            ? request.paymentMode().trim().toUpperCase()
            : "CASH";
        if (!VALID_PAYMENT_MODES.contains(paymentMode)) {
            throw new BusinessValidationException(
                "INVALID_PAYMENT_MODE",
                "Payment mode must be one of CASH, UPI, BANK_TRANSFER"
            );
        }

        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());
        String payloadHash = HashUtil.sha256(
            "PAYMENT|" + customerId + "|" + request.amountInr().stripTrailingZeros().toPlainString() + "|" + paymentMode
        );

        if (idempotencyKey != null) {
            Optional<UdhaarLedgerEntryEntity> existingOpt = ledgerRepository
                .findByStoreIdAndIdempotencyKey(ctx.storeId(), idempotencyKey);
            if (existingOpt.isPresent()) {
                UdhaarLedgerEntryEntity existing = existingOpt.get();
                if (!payloadHash.equals(existing.getIdempotencyHash())) {
                    throw new BusinessConflictException(
                        "IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency key already used for a different payment operation"
                    );
                }
                CustomerEntity customer = getStoreCustomerOrThrow(ctx.storeId(), existing.getCustomerId());
                BigDecimal prev = existing.getBalanceAfterInr().add(existing.getAmountInr());
                return new PaymentReceiptResponse(
                    existing.getId(),
                    customer.getId(),
                    customer.getName(),
                    customer.getShopName(),
                    prev,
                    existing.getAmountInr(),
                    existing.getBalanceAfterInr(),
                    existing.getPaymentMode(),
                    existing.getCreatedAt(),
                    true
                );
            }
        }

        CustomerEntity customer = customerRepository.findByIdAndStoreIdForUpdate(customerId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("CUSTOMER_NOT_FOUND", "Customer not found: " + customerId));

        BigDecimal previousBalance = customer.getCurrentBalanceInr();
        BigDecimal paymentAmount = request.amountInr();

        if (paymentAmount.compareTo(previousBalance) > 0) {
            throw new BusinessConflictException(
                "OVERPAYMENT_NOT_ALLOWED",
                "Payment amount ₹" + paymentAmount + " exceeds current outstanding balance ₹" + previousBalance
            );
        }

        BigDecimal remainingBalance = previousBalance.subtract(paymentAmount);
        customer.setCurrentBalanceInr(remainingBalance);
        customer.setLastPaidAt(Instant.now());
        customerRepository.save(customer);

        UdhaarLedgerEntryEntity entry = new UdhaarLedgerEntryEntity();
        entry.setStoreId(ctx.storeId());
        entry.setCustomerId(customer.getId());
        entry.setEntryType(ENTRY_PAYMENT);
        entry.setAmountInr(paymentAmount);
        entry.setBalanceAfterInr(remainingBalance);
        entry.setPaymentMode(paymentMode);
        entry.setNote(StringUtils.hasText(request.note()) ? request.note().trim() : "Udhaar payment received");
        entry.setIdempotencyKey(idempotencyKey);
        entry.setIdempotencyHash(idempotencyKey != null ? payloadHash : null);
        UdhaarLedgerEntryEntity savedEntry = ledgerRepository.save(entry);

        activityService.recordSuccess(
            ctx,
            "UDHAAR_PAYMENT_RECORDED",
            "UDHAAR_LEDGER",
            savedEntry.getId(),
            "Recorded ₹" + paymentAmount + " payment from " + customer.getName()
                + " (remaining ₹" + remainingBalance + ")"
        );

        return new PaymentReceiptResponse(
            savedEntry.getId(),
            customer.getId(),
            customer.getName(),
            customer.getShopName(),
            previousBalance,
            paymentAmount,
            remainingBalance,
            paymentMode,
            savedEntry.getCreatedAt(),
            false
        );
    }

    @Transactional
    public CreditResponse recordCredit(
        StoreContext ctx,
        UUID customerId,
        RecordCreditRequest request,
        String headerIdempotencyKey
    ) {
        String idempotencyKey = resolveIdempotencyKey(headerIdempotencyKey, request.idempotencyKey());
        String payloadHash = HashUtil.sha256(
            "CREDIT|" + customerId + "|" + request.amountInr().stripTrailingZeros().toPlainString()
        );

        if (idempotencyKey != null) {
            Optional<UdhaarLedgerEntryEntity> existingOpt = ledgerRepository
                .findByStoreIdAndIdempotencyKey(ctx.storeId(), idempotencyKey);
            if (existingOpt.isPresent()) {
                UdhaarLedgerEntryEntity existing = existingOpt.get();
                if (!payloadHash.equals(existing.getIdempotencyHash())) {
                    throw new BusinessConflictException(
                        "IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency key already used for a different credit operation"
                    );
                }
                CustomerEntity customer = getStoreCustomerOrThrow(ctx.storeId(), existing.getCustomerId());
                BigDecimal prev = existing.getBalanceAfterInr().subtract(existing.getAmountInr());
                return new CreditResponse(
                    "COMPLETED",
                    existing.getId(),
                    null,
                    customer.getId(),
                    customer.getName(),
                    prev,
                    existing.getAmountInr(),
                    existing.getBalanceAfterInr(),
                    customer.getCreditLimitInr(),
                    existing.getCreatedAt()
                );
            }
        }

        CustomerEntity customer = customerRepository.findByIdAndStoreIdForUpdate(customerId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("CUSTOMER_NOT_FOUND", "Customer not found: " + customerId));

        BigDecimal previousBalance = customer.getCurrentBalanceInr();
        BigDecimal creditAmount = request.amountInr();
        BigDecimal projectedBalance = previousBalance.add(creditAmount);

        if (projectedBalance.compareTo(customer.getCreditLimitInr()) > 0) {
            if (approvalRequestRepository.existsByStoreIdAndRequestTypeAndReferenceIdAndStatus(
                ctx.storeId(),
                "CREDIT_LIMIT_OVERRIDE",
                customer.getId(),
                "PENDING"
            )) {
                throw new BusinessConflictException(
                    "APPROVAL_ALREADY_PENDING",
                    "A credit-limit override approval is already pending for " + customer.getName()
                );
            }
            ApprovalRequestEntity approval = new ApprovalRequestEntity();
            approval.setStoreId(ctx.storeId());
            approval.setRequestType("CREDIT_LIMIT_OVERRIDE");
            approval.setReferenceId(customer.getId());
            approval.setTitle(customer.getShopName() != null ? customer.getShopName() : customer.getName());
            approval.setSubtitle(
                "Current ₹" + previousBalance + " / ₹" + customer.getCreditLimitInr()
                    + " limit • Requested +₹" + creditAmount
            );
            approval.setAmountInr(creditAmount);
            approval.setLimitInr(customer.getCreditLimitInr());
            approval.setVoiceTranscript(StringUtils.hasText(request.note()) ? request.note().trim() : null);
            approval.setStatus("PENDING");
            ApprovalRequestEntity savedApproval = approvalRequestRepository.save(approval);

            activityService.recordSuccess(
                ctx,
                "APPROVAL_SUBMITTED",
                "APPROVAL_REQUEST",
                savedApproval.getId(),
                "Submitted credit-limit override approval for " + customer.getName() + " (+₹" + creditAmount + ")"
            );

            return new CreditResponse(
                "PENDING_APPROVAL",
                null,
                savedApproval.getId(),
                customer.getId(),
                customer.getName(),
                previousBalance,
                creditAmount,
                previousBalance,
                customer.getCreditLimitInr(),
                savedApproval.getCreatedAt()
            );
        }

        return applyCreditInternal(
            ctx,
            customer,
            creditAmount,
            null,
            StringUtils.hasText(request.note()) ? request.note().trim() : "Udhaar credit recorded",
            idempotencyKey,
            idempotencyKey != null ? payloadHash : null
        );
    }

    @Transactional
    public CreditResponse applySaleCredit(
        StoreContext ctx,
        UUID customerId,
        BigDecimal creditAmount,
        UUID saleId,
        String note
    ) {
        CustomerEntity customer = customerRepository.findByIdAndStoreIdForUpdate(customerId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("CUSTOMER_NOT_FOUND", "Customer not found: " + customerId));
        return applyCreditInternal(ctx, customer, creditAmount, saleId, note, null, null);
    }

    @Transactional
    public CreditReversalOutcome reverseSaleCredit(
        StoreContext ctx,
        UUID customerId,
        BigDecimal saleTotalInr,
        UUID saleId,
        String billNumber,
        String reason
    ) {
        CustomerEntity customer = customerRepository.findByIdAndStoreIdForUpdate(customerId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("CUSTOMER_NOT_FOUND", "Customer not found: " + customerId));

        BigDecimal previousBalance = customer.getCurrentBalanceInr();
        BigDecimal reversibleAmount = saleTotalInr.min(previousBalance);
        BigDecimal excessAlreadyPaid = saleTotalInr.subtract(reversibleAmount);

        if (reversibleAmount.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal newBalance = previousBalance.subtract(reversibleAmount);
            customer.setCurrentBalanceInr(newBalance);
            customerRepository.save(customer);

            UdhaarLedgerEntryEntity reversalEntry = new UdhaarLedgerEntryEntity();
            reversalEntry.setStoreId(ctx.storeId());
            reversalEntry.setCustomerId(customer.getId());
            reversalEntry.setEntryType(ENTRY_CREDIT_REVERSAL);
            reversalEntry.setAmountInr(reversibleAmount);
            reversalEntry.setBalanceAfterInr(newBalance);
            reversalEntry.setPaymentMode("UDHAAR");
            reversalEntry.setSaleId(saleId);
            reversalEntry.setNote("Sale reversal " + billNumber + ": " + reason);
            UdhaarLedgerEntryEntity savedEntry = ledgerRepository.save(reversalEntry);

            activityService.recordSuccess(
                ctx,
                "UDHAAR_CREDIT_REVERSED",
                "UDHAAR_LEDGER",
                savedEntry.getId(),
                "Reversed ₹" + reversibleAmount + " udhaar credit for " + customer.getName()
                    + " (" + billNumber + ", balance ₹" + newBalance + ")"
                    + (excessAlreadyPaid.compareTo(BigDecimal.ZERO) > 0
                        ? "; ₹" + excessAlreadyPaid + " previously covered by customer payments (payment history preserved)"
                        : "")
            );
            return new CreditReversalOutcome(reversibleAmount, excessAlreadyPaid, newBalance, savedEntry.getId());
        }

        activityService.recordSuccess(
            ctx,
            "UDHAAR_CREDIT_REVERSED",
            "UDHAAR_LEDGER",
            customer.getId(),
            "Credit sale " + billNumber + " reversed with ₹0.00 remaining debt on " + customer.getName()
                + "; ₹" + excessAlreadyPaid + " previously settled via customer payments (payment history preserved)"
        );
        return new CreditReversalOutcome(BigDecimal.ZERO, excessAlreadyPaid, previousBalance, null);
    }

    private CreditResponse applyCreditInternal(
        StoreContext ctx,
        CustomerEntity customer,
        BigDecimal creditAmount,
        UUID saleId,
        String note,
        String idempotencyKey,
        String idempotencyHash
    ) {
        BigDecimal previousBalance = customer.getCurrentBalanceInr();
        BigDecimal newBalance = previousBalance.add(creditAmount);
        customer.setCurrentBalanceInr(newBalance);
        customerRepository.save(customer);

        UdhaarLedgerEntryEntity entry = new UdhaarLedgerEntryEntity();
        entry.setStoreId(ctx.storeId());
        entry.setCustomerId(customer.getId());
        entry.setEntryType(ENTRY_CREDIT);
        entry.setAmountInr(creditAmount);
        entry.setBalanceAfterInr(newBalance);
        entry.setPaymentMode("UDHAAR");
        entry.setSaleId(saleId);
        entry.setNote(note);
        entry.setIdempotencyKey(idempotencyKey);
        entry.setIdempotencyHash(idempotencyHash);
        UdhaarLedgerEntryEntity savedEntry = ledgerRepository.save(entry);

        activityService.recordSuccess(
            ctx,
            "UDHAAR_CREDIT_RECORDED",
            "UDHAAR_LEDGER",
            savedEntry.getId(),
            "Recorded ₹" + creditAmount + " udhaar credit for " + customer.getName()
                + " (balance ₹" + newBalance + ")"
        );

        return new CreditResponse(
            "COMPLETED",
            savedEntry.getId(),
            null,
            customer.getId(),
            customer.getName(),
            previousBalance,
            creditAmount,
            newBalance,
            customer.getCreditLimitInr(),
            savedEntry.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public CustomerEntity getStoreCustomerOrThrow(UUID storeId, UUID customerId) {
        return customerRepository.findByIdAndStoreId(customerId, storeId)
            .orElseThrow(() -> new ResourceNotFoundException("CUSTOMER_NOT_FOUND", "Customer not found: " + customerId));
    }

    private String resolveIdempotencyKey(String headerKey, String bodyKey) {
        if (StringUtils.hasText(headerKey)) {
            return headerKey.trim();
        }
        return StringUtils.hasText(bodyKey) ? bodyKey.trim() : null;
    }
}
