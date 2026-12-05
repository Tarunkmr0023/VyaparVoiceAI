package com.vyaparvoice.store;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.store.StoreDtos.UpdateStoreRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/stores")
@Tag(name = "Store", description = "Store configuration and policy settings")
public class StoreController {

    private final StoreService storeService;
    private final StoreContextResolver storeContextResolver;

    public StoreController(StoreService storeService, StoreContextResolver storeContextResolver) {
        this.storeService = storeService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping("/current")
    @Operation(summary = "Retrieve current authenticated store details and thresholds")
    public StoreResponse getCurrentStore(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return storeService.getCurrentStore(ctx);
    }

    @PutMapping("/current")
    @Operation(summary = "Update current store configuration and thresholds")
    public StoreResponse updateCurrentStore(
        HttpServletRequest request,
        @Valid @RequestBody UpdateStoreRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return storeService.updateCurrentStore(ctx, body);
    }
}
