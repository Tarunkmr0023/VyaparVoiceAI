package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.approval.ApprovalRequestEntity;
import com.vyaparvoice.approval.ApprovalRequestRepository;
import com.vyaparvoice.approval.ApprovalService;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.BusinessValidationException;
import com.vyaparvoice.common.ForbiddenAccessException;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductAliasRepository;
import com.vyaparvoice.product.ProductEntity;
import com.vyaparvoice.product.ProductRepository;
import com.vyaparvoice.product.ProductService;
import com.vyaparvoice.product.ProductDtos.StockAdjustmentRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderEntity;
import com.vyaparvoice.purchaseorder.PurchaseOrderItemRepository;
import com.vyaparvoice.purchaseorder.PurchaseOrderRepository;
import com.vyaparvoice.purchaseorder.PurchaseOrderService;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderItemRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.PurchaseOrderRequest;
import com.vyaparvoice.purchaseorder.SupplierRepository;
import com.vyaparvoice.sales.SaleItemRepository;
import com.vyaparvoice.sales.SaleRepository;
import com.vyaparvoice.store.StoreService;
import com.vyaparvoice.udhaar.CustomerEntity;
import com.vyaparvoice.udhaar.CustomerRepository;
import com.vyaparvoice.udhaar.UdhaarLedgerEntryRepository;
import com.vyaparvoice.udhaar.UdhaarService;
import com.vyaparvoice.udhaar.UdhaarDtos.RecordPaymentRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class Phase2DomainRulesUnitTest {

    private static final UUID STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final StoreContext OWNER_CTX = new StoreContext(STORE_ID, "Rajesh Gupta", "OWNER", "TEST");
    private static final StoreContext STAFF_CTX = new StoreContext(STORE_ID, "Helper", "STAFF", "TEST");

    @Mock
    private ProductRepository productRepository;
    @Mock
    private ProductAliasRepository productAliasRepository;
    @Mock
    private CustomerRepository customerRepository;
    @Mock
    private UdhaarLedgerEntryRepository ledgerRepository;
    @Mock
    private PurchaseOrderRepository purchaseOrderRepository;
    @Mock
    private PurchaseOrderItemRepository purchaseOrderItemRepository;
    @Mock
    private SupplierRepository supplierRepository;
    @Mock
    private StoreService storeService;
    @Mock
    private ApprovalRequestRepository approvalRequestRepository;
    @Mock
    private SaleRepository saleRepository;
    @Mock
    private SaleItemRepository saleItemRepository;
    @Mock
    private ActivityService activityService;

    @Test
    void stockAdjustmentRejectsZeroDeltaAndNegativeResult() {
        ProductService productService = new ProductService(productRepository, productAliasRepository, activityService);
        UUID productId = UUID.randomUUID();

        assertThatThrownBy(() -> productService.adjustStock(OWNER_CTX, productId, new StockAdjustmentRequest(0, "test")))
            .isInstanceOf(BusinessValidationException.class)
            .hasMessageContaining("non-zero");

        ProductEntity product = new ProductEntity();
        product.setId(productId);
        product.setStoreId(STORE_ID);
        product.setSku("SKU-1");
        product.setName("Test Item");
        product.setStockQty(2);
        when(productRepository.findByIdAndStoreIdForUpdate(STORE_ID, productId)).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> productService.adjustStock(OWNER_CTX, productId, new StockAdjustmentRequest(-5, "damage")))
            .isInstanceOf(BusinessConflictException.class)
            .hasMessageContaining("negative stock");
    }

    @Test
    void paymentExceedingBalanceIsRejected() {
        UdhaarService udhaarService = new UdhaarService(
            customerRepository,
            ledgerRepository,
            approvalRequestRepository,
            activityService
        );
        UUID customerId = UUID.randomUUID();
        CustomerEntity customer = new CustomerEntity();
        customer.setId(customerId);
        customer.setStoreId(STORE_ID);
        customer.setName("Sharma Stores");
        customer.setCurrentBalanceInr(new BigDecimal("500.00"));

        when(customerRepository.findByIdAndStoreIdForUpdate(customerId, STORE_ID)).thenReturn(Optional.of(customer));

        assertThatThrownBy(() -> udhaarService.recordPayment(
            OWNER_CTX,
            customerId,
            new RecordPaymentRequest(new BigDecimal("600.00"), "CASH", "overpay", null),
            null
        ))
            .isInstanceOf(BusinessConflictException.class)
            .hasMessageContaining("exceeds current outstanding balance");

        verify(ledgerRepository, never()).save(any());
    }

    @Test
    void nonOwnerCannotApproveRequest() {
        ApprovalService approvalService = new ApprovalService(
            approvalRequestRepository,
            purchaseOrderRepository,
            saleRepository,
            saleItemRepository,
            productRepository,
            new UdhaarService(customerRepository, ledgerRepository, approvalRequestRepository, activityService),
            activityService
        );

        assertThatThrownBy(() -> approvalService.approve(STAFF_CTX, UUID.randomUUID(), "ok"))
            .isInstanceOf(ForbiddenAccessException.class)
            .hasMessageContaining("Only store owners");
    }

    @Test
    void approvedPurchaseOrderCannotBeModified() {
        PurchaseOrderService poService = new PurchaseOrderService(
            purchaseOrderRepository,
            purchaseOrderItemRepository,
            supplierRepository,
            productRepository,
            storeService,
            approvalRequestRepository,
            activityService
        );
        UUID poId = UUID.randomUUID();
        PurchaseOrderEntity po = new PurchaseOrderEntity();
        po.setId(poId);
        po.setStoreId(STORE_ID);
        po.setPoNumber("PO-204");
        po.setStatus(PurchaseOrderService.STATUS_APPROVED);

        when(purchaseOrderRepository.findByIdAndStoreIdForUpdate(poId, STORE_ID)).thenReturn(Optional.of(po));

        PurchaseOrderRequest updateReq = new PurchaseOrderRequest(
            UUID.randomUUID(),
            null,
            List.of(new PurchaseOrderItemRequest(UUID.randomUUID(), 2, new BigDecimal("100.00")))
        );

        assertThatThrownBy(() -> poService.updateDraft(OWNER_CTX, poId, updateReq))
            .isInstanceOf(BusinessConflictException.class)
            .hasMessageContaining("cannot be modified");
    }

    @Test
    void duplicateApprovalDecisionIsRejected() {
        ApprovalService approvalService = new ApprovalService(
            approvalRequestRepository,
            purchaseOrderRepository,
            saleRepository,
            saleItemRepository,
            productRepository,
            new UdhaarService(customerRepository, ledgerRepository, approvalRequestRepository, activityService),
            activityService
        );
        UUID approvalId = UUID.randomUUID();
        ApprovalRequestEntity entity = new ApprovalRequestEntity();
        entity.setId(approvalId);
        entity.setStoreId(STORE_ID);
        entity.setStatus("APPROVED");

        when(approvalRequestRepository.findByIdAndStoreIdForUpdate(approvalId, STORE_ID))
            .thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> approvalService.approve(OWNER_CTX, approvalId, "retry"))
            .isInstanceOf(BusinessConflictException.class)
            .hasMessageContaining("already been decided");
        assertThat(entity.getStatus()).isEqualTo("APPROVED");
    }
}
