package com.vyaparvoice.approval;

import com.vyaparvoice.approval.ApprovalDtos.ApprovalResponse;
import com.vyaparvoice.approval.ApprovalDtos.ApproveRequest;
import com.vyaparvoice.approval.ApprovalDtos.RejectRequest;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/approvals")
@Tag(name = "Approvals", description = "Owner approval workflow for high-value POs and credit-limit overrides")
public class ApprovalController {

    private final ApprovalService approvalService;
    private final StoreContextResolver storeContextResolver;

    public ApprovalController(ApprovalService approvalService, StoreContextResolver storeContextResolver) {
        this.approvalService = approvalService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping
    @Operation(summary = "List approval requests (defaults to PENDING if status omitted)")
    public List<ApprovalResponse> listApprovals(
        HttpServletRequest request,
        @RequestParam(required = false, defaultValue = "PENDING") String status
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        String filter = "ALL".equalsIgnoreCase(status) ? null : status;
        return approvalService.listApprovals(ctx, filter);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Retrieve approval request details")
    public ApprovalResponse getApproval(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return approvalService.getApproval(ctx, id);
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve a pending approval request as store owner")
    public ApprovalResponse approve(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody(required = false) ApproveRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return approvalService.approve(ctx, id, body != null ? body.reason() : null);
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Reject a pending approval request with a reason")
    public ApprovalResponse reject(
        HttpServletRequest request,
        @PathVariable UUID id,
        @Valid @RequestBody RejectRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return approvalService.reject(ctx, id, body.reason());
    }
}
