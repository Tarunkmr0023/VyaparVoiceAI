package com.vyaparvoice.voice;

import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.StoreContextResolver;
import com.vyaparvoice.voice.VoiceProtocolDtos.ConfirmResultRequest;
import com.vyaparvoice.voice.VoiceProtocolDtos.SelectProductRequest;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceDraftResponse;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceStatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/voice")
@Tag(name = "Voice & Drafts", description = "Voice gateway status and non-committed transaction draft lifecycle")
public class VoiceRestController {

    private final VoiceProperties properties;
    private final VoiceDraftService voiceDraftService;
    private final StoreContextResolver storeContextResolver;

    public VoiceRestController(
        VoiceProperties properties,
        VoiceDraftService voiceDraftService,
        StoreContextResolver storeContextResolver
    ) {
        this.properties = properties;
        this.voiceDraftService = voiceDraftService;
        this.storeContextResolver = storeContextResolver;
    }

    @GetMapping("/status")
    @Operation(summary = "Check whether Gemini Live API is configured without exposing secrets")
    public VoiceStatusResponse status(HttpServletRequest request) {
        storeContextResolver.resolve(request);
        return new VoiceStatusResponse(
            StringUtils.hasText(properties.getApiKey()),
            properties.getModel(),
            properties.getInputSampleRateHz(),
            properties.getOutputSampleRateHz(),
            "/api/v1/voice/live"
        );
    }

    @GetMapping("/drafts/pending")
    @Operation(summary = "List active non-expired READY or NEEDS_CLARIFICATION voice drafts for UI recovery")
    public List<VoiceDraftResponse> listPendingDrafts(HttpServletRequest request) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return voiceDraftService.listPendingDrafts(ctx);
    }

    @GetMapping("/drafts/{id}")
    @Operation(summary = "Retrieve a voice-prepared draft")
    public VoiceDraftResponse getDraft(HttpServletRequest request, @PathVariable UUID id) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return voiceDraftService.getDraft(ctx, id);
    }

    @PostMapping("/drafts/{id}/select-product")
    @Operation(summary = "Resolve an ambiguous product clarification draft by selecting a concrete product variant")
    public VoiceDraftResponse selectProduct(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestBody SelectProductRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return voiceDraftService.selectProductVariant(ctx, id, body);
    }

    @PostMapping("/drafts/{id}/confirm-result")
    @Operation(summary = "Record verified backend confirmation outcome on a voice draft")
    public VoiceDraftResponse recordConfirmation(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestBody ConfirmResultRequest body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        return voiceDraftService.recordConfirmationResult(ctx, id, body);
    }

    @PostMapping("/drafts/{id}/cancel")
    @Operation(summary = "Cancel a voice-prepared draft without committing any write")
    public VoiceDraftResponse cancelDraft(
        HttpServletRequest request,
        @PathVariable UUID id,
        @RequestBody(required = false) Map<String, String> body
    ) {
        StoreContext ctx = storeContextResolver.resolve(request);
        String reason = body != null ? body.get("reason") : null;
        return voiceDraftService.cancelDraft(ctx, id, reason);
    }
}
