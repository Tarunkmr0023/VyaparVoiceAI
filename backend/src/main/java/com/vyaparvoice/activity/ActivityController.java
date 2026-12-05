package com.vyaparvoice.activity;

import com.vyaparvoice.activity.ActivityDtos.ActivityLogResponse;
import com.vyaparvoice.activity.AiTelemetryDtos.AiTelemetrySummaryResponse;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/activity")
@Tag(name = "Activity", description = "Business activity audit logging and Gemini Live AI telemetry")
public class ActivityController {

    private final ActivityService activityService;
    private final AiTelemetryService aiTelemetryService;
    private final StoreContextResolver storeContextResolver;

    public ActivityController(
        ActivityService activityService,
        AiTelemetryService aiTelemetryService,
        StoreContextResolver storeContextResolver
    ) {
        this.activityService = activityService;
        this.aiTelemetryService = aiTelemetryService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping
    @Operation(summary = "List persisted business audit activity for the current store")
    public Page<ActivityLogResponse> listActivity(
        HttpServletRequest request,
        @RequestParam(required = false) String actionType,
        @RequestParam(required = false) String entityType,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        return activityService.listActivity(ctx, actionType, entityType, pageable);
    }

    @GetMapping("/ai-telemetry")
    @Operation(summary = "Retrieve measured AI latency, token usage (when available), and estimated cost telemetry")
    public AiTelemetrySummaryResponse getAiTelemetry(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return aiTelemetryService.getSummary(ctx);
    }
}
