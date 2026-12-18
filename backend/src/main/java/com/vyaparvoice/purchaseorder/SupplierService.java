package com.vyaparvoice.purchaseorder;

import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.common.BusinessConflictException;
import com.vyaparvoice.common.PhoneValidation;
import com.vyaparvoice.common.ResourceNotFoundException;
import com.vyaparvoice.common.SearchQueryMatcher;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.CreateSupplierRequest;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.SupplierResponse;
import com.vyaparvoice.purchaseorder.PurchaseOrderDtos.UpdateSupplierRequest;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class SupplierService {

    private final SupplierRepository supplierRepository;
    private final ActivityService activityService;

    public SupplierService(SupplierRepository supplierRepository) {
        this(supplierRepository, null);
    }

    @Autowired
    public SupplierService(SupplierRepository supplierRepository, ActivityService activityService) {
        this.supplierRepository = supplierRepository;
        this.activityService = activityService;
    }

    @Transactional(readOnly = true)
    public List<SupplierResponse> listSuppliers(StoreContext ctx) {
        return supplierRepository.findByStoreIdOrderByNameAsc(ctx.storeId()).stream()
            .map(SupplierResponse::from)
            .toList();
    }

    @Transactional(readOnly = true)
    public List<SupplierResponse> searchSuppliers(StoreContext ctx, String query) {
        if (!StringUtils.hasText(query)) {
            return listSuppliers(ctx);
        }
        String trimmed = query.trim();
        record ScoredSupplier(SupplierEntity entity, int score) {
        }

        return supplierRepository.findByStoreIdOrderByNameAsc(ctx.storeId()).stream()
            .map(s -> new ScoredSupplier(
                s,
                SearchQueryMatcher.scoreMatch(
                    trimmed,
                    List.of(s.getName(), s.getContactName() != null ? s.getContactName() : ""),
                    List.of(
                        s.getPhone() != null ? s.getPhone() : "",
                        s.getAddress() != null ? s.getAddress() : ""
                    )
                )
            ))
            .filter(s -> s.score() > 0)
            .sorted(
                Comparator.comparingInt(ScoredSupplier::score).reversed()
                    .thenComparing(s -> s.entity().getName(), String.CASE_INSENSITIVE_ORDER)
            )
            .map(s -> SupplierResponse.from(s.entity()))
            .toList();
    }

    @Transactional(readOnly = true)
    public SupplierResponse getSupplier(StoreContext ctx, UUID supplierId) {
        SupplierEntity supplier = supplierRepository.findByIdAndStoreId(supplierId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("SUPPLIER_NOT_FOUND", "Supplier not found: " + supplierId));
        return SupplierResponse.from(supplier);
    }

    @Transactional
    public SupplierResponse createSupplier(StoreContext ctx, CreateSupplierRequest request) {
        String normalizedName = request.name().trim();
        if (supplierRepository.existsByStoreIdAndNameIgnoreCase(ctx.storeId(), normalizedName)) {
            throw new BusinessConflictException(
                "DUPLICATE_SUPPLIER",
                "Supplier '" + normalizedName + "' already exists in this store"
            );
        }

        SupplierEntity supplier = new SupplierEntity();
        supplier.setStoreId(ctx.storeId());
        applySupplierFields(supplier, normalizedName, request.contactName(), request.phone(), request.gstin(), request.address());

        SupplierEntity saved = saveSupplierOrThrowDuplicate(supplier, normalizedName);

        if (activityService != null) {
            activityService.recordSuccess(
                ctx,
                "SUPPLIER_CREATED",
                "SUPPLIER",
                saved.getId(),
                "Created supplier " + saved.getName()
            );
        }
        return SupplierResponse.from(saved);
    }

    @Transactional
    public SupplierResponse updateSupplier(StoreContext ctx, UUID supplierId, UpdateSupplierRequest request) {
        SupplierEntity supplier = supplierRepository.findByIdAndStoreIdForUpdate(supplierId, ctx.storeId())
            .orElseThrow(() -> new ResourceNotFoundException("SUPPLIER_NOT_FOUND", "Supplier not found"));

        String normalizedName = request.name().trim();
        if (supplierRepository.existsByStoreIdAndNameIgnoreCaseAndIdNot(ctx.storeId(), normalizedName, supplier.getId())) {
            throw new BusinessConflictException(
                "DUPLICATE_SUPPLIER",
                "Supplier '" + normalizedName + "' already exists in this store"
            );
        }

        applySupplierFields(supplier, normalizedName, request.contactName(), request.phone(), request.gstin(), request.address());

        SupplierEntity saved = saveSupplierOrThrowDuplicate(supplier, normalizedName);

        if (activityService != null) {
            activityService.recordSuccess(
                ctx,
                "SUPPLIER_UPDATED",
                "SUPPLIER",
                saved.getId(),
                "Updated supplier " + saved.getName()
            );
        }
        return SupplierResponse.from(saved);
    }

    private static void applySupplierFields(
        SupplierEntity supplier,
        String normalizedName,
        String contactName,
        String phone,
        String gstin,
        String address
    ) {
        supplier.setName(normalizedName);
        supplier.setContactName(StringUtils.hasText(contactName) ? contactName.trim() : null);
        supplier.setPhone(PhoneValidation.normalizeOptionalTenDigit(phone));
        supplier.setGstin(StringUtils.hasText(gstin) ? gstin.trim().toUpperCase() : null);
        supplier.setAddress(StringUtils.hasText(address) ? address.trim() : null);
    }

    private SupplierEntity saveSupplierOrThrowDuplicate(SupplierEntity supplier, String normalizedName) {
        try {
            return supplierRepository.saveAndFlush(supplier);
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessConflictException(
                "DUPLICATE_SUPPLIER",
                "Supplier '" + normalizedName + "' already exists in this store"
            );
        }
    }
}
