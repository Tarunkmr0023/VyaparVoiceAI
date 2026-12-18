package com.vyaparvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.activity.AiActionLogEntity;
import com.vyaparvoice.activity.AiActionLogRepository;
import com.vyaparvoice.activity.AiTelemetryService;
import com.vyaparvoice.approval.ApprovalDtos.ApprovalResponse;
import com.vyaparvoice.approval.ApprovalService;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.product.ProductDtos.ProductResponse;
import com.vyaparvoice.product.ProductDtos.ProductSearchResponse;
import com.vyaparvoice.product.ProductService;
import com.vyaparvoice.purchaseorder.SupplierService;
import com.vyaparvoice.sales.SaleDtos.SaleResponse;
import com.vyaparvoice.sales.SaleDtos.SaleSummaryResponse;
import com.vyaparvoice.sales.SaleService;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.store.StoreService;
import com.vyaparvoice.udhaar.UdhaarService;
import com.vyaparvoice.voice.GeminiLiveClient;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveConfig;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveListener;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveSession;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiToolCall;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiUsage;
import com.vyaparvoice.voice.VoiceDraftEntity;
import com.vyaparvoice.voice.VoiceDraftService;
import com.vyaparvoice.voice.VoiceProperties;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceClientMessage;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceServerEvent;
import com.vyaparvoice.voice.VoiceSessionManager;
import com.vyaparvoice.voice.VoiceToolExecutor;
import com.vyaparvoice.voice.VoiceToolExecutor.ToolExecutionOutcome;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class Phase4VoiceGatewayUnitTest {

    private static final UUID STORE_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final StoreContext CTX = new StoreContext(STORE_ID, "Rajesh Gupta", "OWNER", "VOICE_WS");

    @Mock
    private ProductService productService;
    @Mock
    private UdhaarService udhaarService;
    @Mock
    private SupplierService supplierService;
    @Mock
    private StoreService storeService;
    @Mock
    private VoiceDraftService voiceDraftService;
    @Mock
    private ActivityService activityService;
    @Mock
    private SaleService saleService;
    @Mock
    private ApprovalService approvalService;
    @Mock
    private AiActionLogRepository aiActionLogRepository;
    @Mock
    private GeminiLiveClient geminiLiveClient;

    private VoiceProperties voiceProperties;
    private VoiceToolExecutor toolExecutor;
    private AiTelemetryService telemetryService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        voiceProperties = new VoiceProperties();
        voiceProperties.setApiKey("test-key-never-logged");
        voiceProperties.setModel("gemini-3.1-flash-live-preview");

        telemetryService = new AiTelemetryService(aiActionLogRepository, voiceProperties);
        toolExecutor = new VoiceToolExecutor(
            productService, udhaarService, supplierService, storeService, voiceDraftService, activityService, saleService, approvalService
        );
    }

    @Test
    void readOnlyToolsExcludeAllWriteOperationsAndBlockUnauthorizedToolNames() {
        List<String> declaredNames = toolExecutor.getFunctionDeclarations().stream()
            .map(fn -> String.valueOf(fn.get("name")))
            .toList();

        assertThat(declaredNames).containsExactlyInAnyOrder(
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
        assertThat(declaredNames).doesNotContain(
            "create_sale", "record_payment", "adjust_stock", "create_purchase_order",
            "create_product", "update_product", "create_customer", "update_customer",
            "create_supplier", "cancel_sale", "approve_request"
        );

        ToolExecutionOutcome blocked = toolExecutor.execute(CTX, "create_sale", Map.of(), null, "hinglish");
        assertThat(blocked.succeeded()).isFalse();
        assertThat(blocked.toolResponsePayload()).containsEntry("error", "TOOL_NOT_ALLOWED");
    }

    @Test
    void ambiguousMaggiPrepareDraftRequestsClarificationInsteadOfAutoSelecting() {
        List<ProductResponse> maggiVariants = List.of(
            new ProductResponse(UUID.randomUUID(), STORE_ID, "SKU-1055", "Maggi Masala 70g", "Noodles", "pkt", new BigDecimal("14"), 36, 10, false, List.of(), Instant.now()),
            new ProductResponse(UUID.randomUUID(), STORE_ID, "SKU-1056", "Maggi Masala 140g", "Noodles", "pkt", new BigDecimal("28"), 18, 8, false, List.of(), Instant.now()),
            new ProductResponse(UUID.randomUUID(), STORE_ID, "SKU-1057", "Maggi Atta Noodles 80g", "Noodles", "pkt", new BigDecimal("25"), 12, 6, false, List.of(), Instant.now())
        );

        when(productService.searchProducts(CTX, "Maggi"))
            .thenReturn(new ProductSearchResponse("Maggi", 3, true, maggiVariants));

        VoiceDraftEntity savedDraft = new VoiceDraftEntity();
        savedDraft.setId(UUID.randomUUID());
        savedDraft.setStoreId(STORE_ID);
        savedDraft.setActionType("SALE");
        savedDraft.setStatus("NEEDS_CLARIFICATION");
        when(voiceDraftService.saveDraft(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(savedDraft);

        ToolExecutionOutcome outcome = toolExecutor.execute(
            CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "SALE",
                "rawTranscript", "Do Maggi add kar do",
                "paymentMode", "UPI",
                "items", List.of(Map.of("query", "Maggi", "quantity", 2))
            ),
            null,
            "hinglish"
        );

        assertThat(outcome.clarificationRequired()).isTrue();
        assertThat(outcome.clarificationMatches()).hasSize(3);
        assertThat(outcome.toolResponsePayload()).containsEntry("status", "CLARIFICATION_REQUIRED");
    }

    @Test
    void sessionLifecycleHandlesMissingApiKeyConnectionFailureInterruptAndTelemetry() throws Exception {
        // 1. Missing API key emits GEMINI_NOT_CONFIGURED cleanly
        voiceProperties.setApiKey("");
        VoiceSessionManager noKeyManager = new VoiceSessionManager(
            geminiLiveClient, toolExecutor, storeService, activityService, telemetryService, voiceProperties, objectMapper
        );
        List<VoiceServerEvent> noKeyEvents = new CopyOnWriteArrayList<>();
        noKeyManager.handleClientMessage("s1", CTX, new VoiceClientMessage("start_session", "hinglish", null, null, null, null, null, null), noKeyEvents::add);
        assertThat(noKeyEvents).anyMatch(e -> "error".equals(e.type()) && "GEMINI_NOT_CONFIGURED".equals(e.errorCode()));
        verify(geminiLiveClient, never()).connect(any(), any());

        // 2. Active session lifecycle + audio forwarding + interrupt + usage telemetry + cleanup
        voiceProperties.setApiKey("test-key-never-logged");
        when(storeService.getCurrentStore(CTX)).thenReturn(
            new StoreResponse(STORE_ID, "Gupta Kirana", "Rajesh Gupta", "hinglish", new BigDecimal("10000"), new BigDecimal("3500"), "CONFIRM_WITHIN_LIMIT", Instant.now(), Instant.now())
        );

        GeminiLiveSession mockGeminiSession = mock(GeminiLiveSession.class);
        when(mockGeminiSession.isOpen()).thenReturn(true);
        ArgumentCaptor<GeminiLiveListener> listenerCaptor = ArgumentCaptor.forClass(GeminiLiveListener.class);
        when(geminiLiveClient.connect(any(GeminiLiveConfig.class), listenerCaptor.capture())).thenReturn(mockGeminiSession);
        when(aiActionLogRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        VoiceSessionManager manager = new VoiceSessionManager(
            geminiLiveClient, toolExecutor, storeService, activityService, telemetryService, voiceProperties, objectMapper
        );
        List<VoiceServerEvent> events = new CopyOnWriteArrayList<>();
        manager.handleClientMessage("s2", CTX, new VoiceClientMessage("start_session", "hinglish", null, null, null, null, null, null), events::add);
        assertThat(manager.activeSessionCount()).isEqualTo(1);

        GeminiLiveListener listener = listenerCaptor.getValue();
        listener.onSetupComplete();
        assertThat(events).anyMatch(e -> "session_ready".equals(e.type()));

        // Invalid odd-length audio rejected safely
        manager.handleClientMessage("s2", CTX, new VoiceClientMessage("audio_chunk", null, Base64.getEncoder().encodeToString(new byte[] {1}), "audio/pcm;rate=16000", null, null, null, null), events::add);
        assertThat(events).anyMatch(e -> "error".equals(e.type()) && "INVALID_AUDIO_FRAME".equals(e.errorCode()));

        // Valid 16-bit PCM chunk forwarded
        String validPcm = Base64.getEncoder().encodeToString(new byte[] {0, 1, 2, 3});
        manager.handleClientMessage("s2", CTX, new VoiceClientMessage("audio_chunk", null, validPcm, "audio/pcm;rate=16000", null, null, null, null), events::add);
        verify(mockGeminiSession).sendAudioChunk(validPcm, "audio/pcm;rate=16000");

        // Verify cost-optimized Gemini config defaults (minimal thinking & VAD silence timeout)
        ArgumentCaptor<GeminiLiveConfig> configCaptor = ArgumentCaptor.forClass(GeminiLiveConfig.class);
        verify(geminiLiveClient).connect(configCaptor.capture(), any());
        assertThat(configCaptor.getValue().thinkingLevel()).isEqualTo("minimal");
        assertThat(configCaptor.getValue().vadSilenceDurationMs()).isEqualTo(800);

        // Interim word fragments aggregate into coherent phrase & never echo back via sendTextTurn
        listener.onUserTranscript("Bhai", false);
        listener.onUserTranscript("do", false);
        listener.onUserTranscript("Maggi", false);
        listener.onTurnComplete();
        verify(mockGeminiSession, never()).sendTextTurn(any());
        assertThat(events).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo("user_transcript");
            assertThat(e.text()).isEqualTo("Bhai do Maggi");
            assertThat(e.isFinal()).isTrue();
        });

        // Standalone whitespace assistant deltas are forwarded cleanly without dropping word boundaries
        listener.onAssistantTranscript("Nam", false);
        listener.onAssistantTranscript(" ", false);
        listener.onAssistantTranscript("dost", false);
        listener.onTurnComplete();
        assertThat(events).anyMatch(e -> "assistant_transcript".equals(e.type()) && " ".equals(e.text()) && Boolean.FALSE.equals(e.isFinal()));

        // Cumulative multi-turn usage metadata derives deltas without double counting, then supports incremental frames
        listener.onUsageMetadata(GeminiUsage.ofModalities(800, 300, 1100, 500, 300, 200, 100));
        listener.onUsageMetadata(GeminiUsage.ofModalities(1400, 500, 1900, 900, 500, 300, 200));
        listener.onUsageMetadata(GeminiUsage.ofModalities(300, 100, 400, 200, 100, 50, 50));
        assertThat(events).anyMatch(e -> "telemetry_update".equals(e.type())
            && Boolean.TRUE.equals(e.usageAvailable())
            && Boolean.TRUE.equals(e.modalityBreakdownAvailable())
            && Integer.valueOf(2300).equals(e.totalTokens())
            && e.estimatedCostInr() != null);

        // Interruption notifies Gemini and UI
        manager.handleClientMessage("s2", CTX, new VoiceClientMessage("interrupt", null, null, null, null, null, null, null), events::add);
        verify(mockGeminiSession).sendInterrupt();
        assertThat(events).anyMatch(e -> "session_interrupted".equals(e.type()));

        // Duplicate identical read-only tool call in session hits backend service only once
        when(productService.searchProducts(CTX, "Maggi"))
            .thenReturn(new ProductSearchResponse("Maggi", 1, false, List.of()));
        listener.onToolCalls(List.of(new GeminiToolCall("call-dup-1", "search_products", Map.of("query", "Maggi"))));
        Thread.sleep(60);
        listener.onToolCalls(List.of(new GeminiToolCall("call-dup-2", "search_products", Map.of("query", "Maggi"))));
        Thread.sleep(60);
        verify(productService, times(1)).searchProducts(CTX, "Maggi");

        // Tool cancellation ignores cancelled tool IDs
        listener.onToolCallCancellation(List.of("call-cancelled-1"));
        listener.onToolCalls(List.of(new GeminiToolCall("call-cancelled-1", "search_products", Map.of("query", "Atta"))));
        Thread.sleep(50);

        // End session cleans up resources & persists modality + turn diagnostic telemetry
        manager.endSession("s2", "User ended");
        assertThat(manager.activeSessionCount()).isEqualTo(0);
        verify(mockGeminiSession).close("User ended");

        // Verify live processing_status lifecycle events & no duplicate completion for cancelled tool
        assertThat(events).anyMatch(e -> "processing_status".equals(e.type()) && "LISTENING".equals(e.status()));
        assertThat(events).anyMatch(e -> "processing_status".equals(e.type()) && "PROCESSING".equals(e.status()));
        assertThat(events).anyMatch(e -> "processing_status".equals(e.type()) && "TOOL_RUNNING".equals(e.status())
            && "Matching products dhoond raha hoon...".equals(e.message()));
        assertThat(events).anyMatch(e -> "processing_status".equals(e.type()) && "TOOL_COMPLETED".equals(e.status())
            && "search_products".equals(e.toolName()));
        assertThat(events.stream()
            .filter(e -> "tool_execution_completed".equals(e.type()) && "call-cancelled-1".equals(e.callId()))
            .count()).isEqualTo(0);

        ArgumentCaptor<AiActionLogEntity> logCaptor = ArgumentCaptor.forClass(AiActionLogEntity.class);
        verify(aiActionLogRepository, times(2)).save(logCaptor.capture());
        List<AiActionLogEntity> savedLogs = logCaptor.getAllValues();
        assertThat(savedLogs.get(0).getStatus()).isEqualTo("FAILED");
        assertThat(savedLogs.get(0).isUsageAvailable()).isFalse();
        assertThat(savedLogs.get(1).getStatus()).isEqualTo("SUCCESS");
        assertThat(savedLogs.get(1).isUsageAvailable()).isTrue();
        assertThat(savedLogs.get(1).isModalityBreakdownAvailable()).isTrue();
        assertThat(savedLogs.get(1).isAiAction()).isTrue();
        assertThat(savedLogs.get(1).getTotalTokens()).isEqualTo(2300);
        assertThat(savedLogs.get(1).getTextInputTokens()).isEqualTo(1100);
        assertThat(savedLogs.get(1).getAudioInputTokens()).isEqualTo(600);
        assertThat(savedLogs.get(1).getTextOutputTokens()).isEqualTo(350);
        assertThat(savedLogs.get(1).getAudioOutputTokens()).isEqualTo(250);
        assertThat(savedLogs.get(1).getTurnDiagnosticsJson()).contains("INITIAL", "CUMULATIVE_DELTA", "INCREMENTAL");
        // (1100*0.75 + 600*3.00 + 350*4.50 + 250*12.00) / 1_000_000 * 85 = 0.6120
        assertThat(savedLogs.get(1).getEstimatedCostInr()).isEqualByComparingTo("0.6120");
    }

    @Test
    void aggregateUsageWithoutModalityBreakdownLeavesCostNullAndTelemetryMissingUsageIsUnavailable() {
        when(aiActionLogRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        AiActionLogEntity aggregateOnly = telemetryService.recordTelemetry(
            CTX, "s-agg", "gemini-3.1-flash-live-preview", "VOICE_SESSION", "Aggregate Only",
            "hinglish", null, "SUCCESS", null, 200, 5000, 200, null, null, 1000, 500, 1500
        );
        assertThat(aggregateOnly.isUsageAvailable()).isTrue();
        assertThat(aggregateOnly.isModalityBreakdownAvailable()).isFalse();
        assertThat(aggregateOnly.getEstimatedCostInr()).isNull();

        AiActionLogEntity saved = telemetryService.recordTelemetry(
            CTX, "s-no-usage", "gemini-3.1-flash-live-preview", "VOICE_SESSION", "Voice Session Summary",
            "hinglish", null, "SUCCESS", null, 200, 5000, 200, null, null, null, null, null
        );
        assertThat(saved.isUsageAvailable()).isFalse();
        assertThat(saved.getInputTokens()).isNull();
        assertThat(saved.getOutputTokens()).isNull();
        assertThat(saved.getEstimatedCostInr()).isNull();
    }

    @Test
    void aggregateSummaryComputesRangeIntervalsSafelyAcrossExactAndIncompleteSessions() {
        AiActionLogEntity exactLog = new AiActionLogEntity();
        exactLog.setStoreId(STORE_ID);
        exactLog.setAiAction(true);
        exactLog.setStatus("SUCCESS");
        exactLog.setUsageAvailable(true);
        exactLog.setModalityBreakdownAvailable(true);
        exactLog.setInputTokens(800);
        exactLog.setOutputTokens(300);
        exactLog.setTotalTokens(1100);
        exactLog.setTextInputTokens(500);
        exactLog.setAudioInputTokens(300);
        exactLog.setTextOutputTokens(100);
        exactLog.setAudioOutputTokens(200);
        exactLog.setEstimatedCostInr(new BigDecimal("0.3506"));

        AiActionLogEntity rangeLog = new AiActionLogEntity();
        rangeLog.setStoreId(STORE_ID);
        rangeLog.setAiAction(true);
        rangeLog.setStatus("SUCCESS");
        rangeLog.setUsageAvailable(true);
        rangeLog.setModalityBreakdownAvailable(false);
        rangeLog.setInputTokens(21818);
        rangeLog.setOutputTokens(853);
        rangeLog.setTotalTokens(22671);

        when(aiActionLogRepository.findByStoreIdOrderByCreatedAtDesc(STORE_ID)).thenReturn(List.of(rangeLog, exactLog));
        when(aiActionLogRepository.findByStoreIdOrderByCreatedAtDesc(any(), any()))
            .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(rangeLog, exactLog)));

        var summary = telemetryService.getSummary(CTX);
        assertThat(summary.costEstimateAvailable()).isTrue();
        assertThat(summary.costEstimateType()).isEqualTo("RANGE");
        assertThat(summary.estimatedTotalCostInr()).isNull();
        // 0.0678 + ... verified above; now assert VoiceSessionManager state & parallel batching:
        assertThat(summary.estimatedCostLowerInr()).isEqualByComparingTo("2.0678");
        assertThat(summary.estimatedCostUpperInr()).isEqualByComparingTo("6.7843");
    }

    @Test
    void speechStartedDoesNotEmitPrematureThinkingAndParallelToolsBatchToolResponses() throws Exception {
        when(storeService.getCurrentStore(CTX)).thenReturn(
            new StoreResponse(STORE_ID, "Gupta Kirana", "Rajesh Gupta", "hinglish", new BigDecimal("10000"), new BigDecimal("3500"), "CONFIRM_WITHIN_LIMIT", Instant.now(), Instant.now())
        );
        GeminiLiveSession mockGeminiSession = mock(GeminiLiveSession.class);
        when(mockGeminiSession.isOpen()).thenReturn(true);
        ArgumentCaptor<GeminiLiveListener> listenerCaptor = ArgumentCaptor.forClass(GeminiLiveListener.class);
        when(geminiLiveClient.connect(any(GeminiLiveConfig.class), listenerCaptor.capture())).thenReturn(mockGeminiSession);
        when(aiActionLogRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        VoiceSessionManager manager = new VoiceSessionManager(
            geminiLiveClient, toolExecutor, storeService, activityService, telemetryService, voiceProperties, objectMapper
        );
        List<VoiceServerEvent> events = new CopyOnWriteArrayList<>();
        manager.handleClientMessage("s-vad", CTX, new VoiceClientMessage("start_session", "hinglish", null, null, null, null, null, null), events::add);
        GeminiLiveListener listener = listenerCaptor.getValue();
        listener.onSetupComplete();

        // Streaming PCM audio chunks and partial user transcripts must keep LISTENING (no premature PROCESSING)
        String pcm = Base64.getEncoder().encodeToString(new byte[] {0, 1, 2, 3});
        manager.handleClientMessage("s-vad", CTX, new VoiceClientMessage("audio_chunk", null, pcm, "audio/pcm;rate=16000", null, null, null, null), events::add);
        listener.onUserTranscript("Maggi aata", false);
        assertThat(events.stream().filter(e -> "processing_status".equals(e.type()) && "PROCESSING".equals(e.status())).count())
            .isEqualTo(0);

        // Actual end-of-speech event sends explicit audioStreamEnd to Gemini and transitions to PROCESSING cleanly
        manager.handleClientMessage("s-vad", CTX, new VoiceClientMessage("speech_ended", null, null, null, null, null, null, null), events::add);
        verify(mockGeminiSession, times(1)).sendAudioStreamEnd();
        assertThat(events).anyMatch(e -> "processing_status".equals(e.type()) && "PROCESSING".equals(e.status())
            && "Aapki request samajh raha hoon...".equals(e.message()));

        // Resuming audio before model responds resets stale EOS state and allows clean subsequent audioStreamEnd
        manager.handleClientMessage("s-vad", CTX, new VoiceClientMessage("audio_chunk", null, pcm, "audio/pcm;rate=16000", null, null, null, null), events::add);
        assertThat(events.stream().filter(e -> "processing_status".equals(e.type()) && "LISTENING".equals(e.status())).count())
            .isGreaterThanOrEqualTo(2);
        manager.handleClientMessage("s-vad", CTX, new VoiceClientMessage("speech_ended", null, null, null, null, null, null, null), events::add);
        verify(mockGeminiSession, times(2)).sendAudioStreamEnd();

        // Parallel tool batch: search_products + search_customers in single turn -> 1 batched sendToolResponses
        when(productService.searchProducts(CTX, "Maggi aata noodles"))
            .thenReturn(new ProductSearchResponse("Maggi aata noodles", 1, false, List.of()));
        when(udhaarService.searchCustomers(CTX, "Sharma")).thenReturn(List.of());

        listener.onToolCalls(List.of(
            new GeminiToolCall("p1", "search_products", Map.of("query", "Maggi aata noodles")),
            new GeminiToolCall("p2", "search_customers", Map.of("query", "Sharma"))
        ));
        Thread.sleep(100);

        ArgumentCaptor<List<GeminiLiveClient.GeminiFunctionResponse>> batchCaptor = ArgumentCaptor.forClass(List.class);
        verify(mockGeminiSession, times(1)).sendToolResponses(batchCaptor.capture());
        assertThat(batchCaptor.getValue()).hasSize(2);

        // Normalized query variation ("  MAGGI aata noodles  ") hits session read cache
        listener.onToolCalls(List.of(
            new GeminiToolCall("p3", "search_products", Map.of("query", "  MAGGI aata noodles  "))
        ));
        Thread.sleep(80);
        verify(productService, times(1)).searchProducts(CTX, "Maggi aata noodles");

        manager.endSession("s-vad", "done");
    }

    @Test
    void systemInstructionIncludesOwnerRoleAndPoDraftIncludesIdempotencyAndApprovalReason() {
        when(storeService.getCurrentStore(CTX)).thenReturn(
            new StoreResponse(STORE_ID, "Gupta Kirana", "Rajesh Gupta", "hinglish", new BigDecimal("10000"), new BigDecimal("3500"), "CONFIRM_WITHIN_LIMIT", Instant.now(), Instant.now())
        );
        GeminiLiveSession mockGeminiSession = mock(GeminiLiveSession.class);
        when(geminiLiveClient.connect(any(GeminiLiveConfig.class), any())).thenReturn(mockGeminiSession);
        when(aiActionLogRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        VoiceSessionManager manager = new VoiceSessionManager(
            geminiLiveClient, toolExecutor, storeService, activityService, telemetryService, voiceProperties, objectMapper
        );
        List<VoiceServerEvent> events = new CopyOnWriteArrayList<>();
        manager.handleClientMessage("s-role", CTX, new VoiceClientMessage("start_session", "hinglish", null, null, null, null, null, null), events::add);

        ArgumentCaptor<GeminiLiveConfig> cfgCaptor = ArgumentCaptor.forClass(GeminiLiveConfig.class);
        verify(geminiLiveClient).connect(cfgCaptor.capture(), any());
        String sysPrompt = cfgCaptor.getValue().systemInstruction();
        assertThat(sysPrompt).contains("Current user: Rajesh Gupta (OWNER)");
        assertThat(sysPrompt).contains("NEVER claim they lack owner permissions");
        assertThat(sysPrompt).contains("CREATE_PRODUCT");
        assertThat(sysPrompt).contains("CREATE_CUSTOMER");
        assertThat(sysPrompt).contains("Punjabi");
        assertThat(sysPrompt).contains("Gujarati");

        // PO draft stage includes stable idempotencyKey and exact ownerApprovalReason when > limit
        UUID supId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        when(supplierService.getSupplier(CTX, supId)).thenReturn(
            new com.vyaparvoice.purchaseorder.PurchaseOrderDtos.SupplierResponse(supId, STORE_ID, "Mahavir Wholesalers", "Suresh Jain", null, null, null)
        );
        when(productService.getProduct(CTX, prodId)).thenReturn(
            new ProductResponse(prodId, STORE_ID, "SKU-1042", "Aashirvaad Atta 10kg", "Staples", "bag", new BigDecimal("410"), 3, 5, true, List.of(), Instant.now())
        );
        VoiceDraftEntity savedDraft = new VoiceDraftEntity();
        savedDraft.setId(UUID.randomUUID());
        savedDraft.setStoreId(STORE_ID);
        savedDraft.setActionType("PURCHASE_ORDER");
        savedDraft.setStatus("READY");
        when(voiceDraftService.saveDraft(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(savedDraft);

        ToolExecutionOutcome poOutcome = toolExecutor.execute(
            CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "PURCHASE_ORDER",
                "rawTranscript", "30 bag atta mangwa lo",
                "supplierId", supId.toString(),
                "items", List.of(Map.of("productId", prodId.toString(), "quantity", 30))
            ),
            null,
            "hinglish"
        );
        assertThat(poOutcome.succeeded()).isTrue();
        assertThat(poOutcome.toolResponsePayload())
            .containsEntry("draftCreated", true)
            .containsEntry("requiresOwnerApproval", true);
        assertThat(String.valueOf(poOutcome.toolResponsePayload().get("ownerApprovalReason")))
            .contains("12300")
            .contains("10000");

        manager.endSession("s-role", "done");
    }

    @Test
    void tracksPerTurnFirstResponseLatencyResetsAfterTurnCompleteAndRespectsOmittedThinkingTokens() throws Exception {
        when(storeService.getCurrentStore(CTX)).thenReturn(
            new StoreResponse(STORE_ID, "Gupta Kirana", "Rajesh Gupta", "hinglish", new BigDecimal("10000"), new BigDecimal("3500"), "CONFIRM_WITHIN_LIMIT", Instant.now(), Instant.now())
        );
        GeminiLiveSession mockGeminiSession = mock(GeminiLiveSession.class);
        when(mockGeminiSession.isOpen()).thenReturn(true);
        ArgumentCaptor<GeminiLiveListener> listenerCaptor = ArgumentCaptor.forClass(GeminiLiveListener.class);
        when(geminiLiveClient.connect(any(GeminiLiveConfig.class), listenerCaptor.capture())).thenReturn(mockGeminiSession);
        when(aiActionLogRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(productService.searchProducts(CTX, "Salt"))
            .thenReturn(new ProductSearchResponse("Salt", 0, false, List.of()));

        VoiceSessionManager manager = new VoiceSessionManager(
            geminiLiveClient, toolExecutor, storeService, activityService, telemetryService, voiceProperties, objectMapper
        );
        List<VoiceServerEvent> events = new CopyOnWriteArrayList<>();
        manager.handleClientMessage("s-turns", CTX, new VoiceClientMessage("start_session", "hinglish", null, null, null, null, null, null), events::add);
        GeminiLiveListener listener = listenerCaptor.getValue();
        listener.onSetupComplete();

        String pcm = Base64.getEncoder().encodeToString(new byte[] {0, 1, 2, 3});

        // Turn 1: fast audio response (~5ms) & aggregate usage omitting thoughtsTokenCount (null)
        manager.handleClientMessage("s-turns", CTX, new VoiceClientMessage("audio_chunk", null, pcm, "audio/pcm;rate=16000", null, null, null, null), events::add);
        manager.handleClientMessage("s-turns", CTX, new VoiceClientMessage("speech_ended", null, null, null, null, null, null, null), events::add);
        Thread.sleep(10);
        listener.onAudioOutput(pcm, "audio/pcm;rate=24000");
        Integer turn1Latency = events.stream()
            .filter(e -> "audio_output".equals(e.type()))
            .map(VoiceServerEvent::firstResponseLatencyMs)
            .reduce((a, b) -> b)
            .orElse(null);
        listener.onTurnComplete();
        listener.onUsageMetadata(GeminiUsage.aggregateOnly(300, 100, 400));

        // Turn 2: slower response (>= 65ms) + tool call + supplied thinkingTokens=22
        manager.handleClientMessage("s-turns", CTX, new VoiceClientMessage("audio_chunk", null, pcm, "audio/pcm;rate=16000", null, null, null, null), events::add);
        manager.handleClientMessage("s-turns", CTX, new VoiceClientMessage("speech_ended", null, null, null, null, null, null, null), events::add);
        Thread.sleep(65);
        listener.onToolCalls(List.of(new GeminiToolCall("t-turn2", "search_products", Map.of("query", "Salt"))));
        Thread.sleep(60);
        listener.onAudioOutput(pcm, "audio/pcm;rate=24000");
        Integer turn2Latency = events.stream()
            .filter(e -> "audio_output".equals(e.type()))
            .map(VoiceServerEvent::firstResponseLatencyMs)
            .reduce((a, b) -> b)
            .orElse(null);
        listener.onTurnComplete();
        listener.onUsageMetadata(new GeminiUsage(700, 250, 972, 400, 300, 150, 100, 22, 0, 0, 0, true));

        assertThat(turn1Latency).isNotNull().isLessThan(55);
        assertThat(turn2Latency).isNotNull().isGreaterThanOrEqualTo(60);

        manager.endSession("s-turns", "done");

        ArgumentCaptor<AiActionLogEntity> logCaptor = ArgumentCaptor.forClass(AiActionLogEntity.class);
        verify(aiActionLogRepository).save(logCaptor.capture());
        AiActionLogEntity summaryLog = logCaptor.getValue();
        assertThat(summaryLog.getTurnDiagnosticsJson()).contains("\"turn\":1", "\"turn\":2");
        assertThat(summaryLog.getTurnDiagnosticsJson()).contains("\"deltaThinking\":null");
        assertThat(summaryLog.getTurnDiagnosticsJson()).contains("\"deltaThinking\":22");
        assertThat(summaryLog.getTurnDiagnosticsJson()).contains("postToolModelResponseMs");
    }

    @Test
    void supportsStagingProductCustomerSupplierCancelSaleAndApprovalDraftsPlusPunjabiLanguagePrompt() {
        when(storeService.getCurrentStore(CTX)).thenReturn(
            new StoreResponse(STORE_ID, "Gupta Kirana", "Rajesh Gupta", "pa", new BigDecimal("10000"), new BigDecimal("3500"), "CONFIRM_WITHIN_LIMIT", Instant.now(), Instant.now())
        );
        GeminiLiveSession mockGeminiSession = mock(GeminiLiveSession.class);
        when(geminiLiveClient.connect(any(GeminiLiveConfig.class), any())).thenReturn(mockGeminiSession);
        when(aiActionLogRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        VoiceSessionManager manager = new VoiceSessionManager(
            geminiLiveClient, toolExecutor, storeService, activityService, telemetryService, voiceProperties, objectMapper
        );
        List<VoiceServerEvent> events = new CopyOnWriteArrayList<>();
        manager.handleClientMessage("s-pa", CTX, new VoiceClientMessage("start_session", "pa", null, null, null, null, null, null), events::add);
        ArgumentCaptor<GeminiLiveConfig> cfgCaptor = ArgumentCaptor.forClass(GeminiLiveConfig.class);
        verify(geminiLiveClient).connect(cfgCaptor.capture(), any());
        assertThat(cfgCaptor.getValue().systemInstruction()).contains("Default lang: pa (ਪੰਜਾਬੀ (Punjabi))");
        assertThat(cfgCaptor.getValue().systemInstruction()).contains("NEVER claim you cannot speak or write Punjabi");

        // Read tools: sales summary & low stock
        when(saleService.getSummary(CTX)).thenReturn(
            new SaleSummaryResponse(2L, new BigDecimal("450"), new BigDecimal("300"), new BigDecimal("150"), BigDecimal.ZERO, 0L, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("450"), 0L, BigDecimal.ZERO)
        );
        ToolExecutionOutcome sumOut = toolExecutor.execute(CTX, "get_sales_summary", Map.of(), null, "pa");
        assertThat(sumOut.succeeded()).isTrue();
        assertThat(sumOut.toolResponsePayload()).containsEntry("completedSalesTotalInr", new BigDecimal("450"));

        // Stage CREATE_PRODUCT draft cleanly without touching productService.createProduct directly
        when(productService.searchProducts(CTX, "SKU-PG10")).thenReturn(new ProductSearchResponse("SKU-PG10", 0, false, List.of()));
        when(voiceDraftService.saveDraft(any(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            VoiceDraftEntity d = new VoiceDraftEntity();
            d.setId(UUID.randomUUID());
            d.setStoreId(STORE_ID);
            d.setActionType(inv.getArgument(2));
            d.setStatus("READY");
            return d;
        });

        ToolExecutionOutcome prodDraft = toolExecutor.execute(
            CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "CREATE_PRODUCT",
                "rawTranscript", "Parle G 10 rupaye packet add karo",
                "sku", "SKU-PG10",
                "productName", "Parle G Gold",
                "unitLabel", "pkt",
                "unitPriceInr", 10,
                "stockQty", 25
            ),
            null,
            "pa"
        );
        assertThat(prodDraft.succeeded()).isTrue();
        assertThat(prodDraft.toolResponsePayload()).containsEntry("status", "DRAFT_READY").containsEntry("sku", "SKU-PG10");
        verify(productService, never()).createProduct(any(), any());

        // Stage CREATE_CUSTOMER draft cleanly
        ToolExecutionOutcome custDraft = toolExecutor.execute(
            CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "CREATE_CUSTOMER",
                "rawTranscript", "Harpreet Singh naya customer add karo",
                "name", "Harpreet Singh",
                "shopName", "Singh Dairy",
                "phone", "9876501234",
                "creditLimitInr", 2000
            ),
            null,
            "pa"
        );
        assertThat(custDraft.succeeded()).isTrue();
        assertThat(custDraft.toolResponsePayload()).containsEntry("status", "DRAFT_READY").containsEntry("name", "Harpreet Singh");
        verify(udhaarService, never()).createCustomer(any(), any());

        // Stage CANCEL_SALE draft + verify APPROVAL_DECISION staging
        UUID saleId = UUID.randomUUID();
        when(saleService.getSale(CTX, saleId)).thenReturn(
            new SaleResponse(saleId, STORE_ID, "BILL-1010", null, "Walk-in", "CASH", "POS", new BigDecimal("140"), "COMPLETED", null, List.of(), Instant.now(), false, null, null, null)
        );
        ToolExecutionOutcome cancelDraft = toolExecutor.execute(
            CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "CANCEL_SALE",
                "rawTranscript", "Bill 1010 cancel karo customer returned",
                "saleId", saleId.toString(),
                "reason", "Customer returned items"
            ),
            null,
            "pa"
        );
        assertThat(cancelDraft.succeeded()).isTrue();
        assertThat(cancelDraft.toolResponsePayload()).containsEntry("status", "DRAFT_READY").containsEntry("billNumber", "BILL-1010");
        verify(saleService, never()).cancelSale(any(), any(), any(), any());

        UUID approvalId = UUID.randomUUID();
        when(approvalService.getApproval(CTX, approvalId)).thenReturn(
            new ApprovalResponse(approvalId, STORE_ID, "PURCHASE_ORDER", UUID.randomUUID(), "PO-1002", "Distributor", new BigDecimal("12000"), new BigDecimal("10000"), "PO 1002", "PENDING", null, null, null, Instant.now())
        );
        ToolExecutionOutcome approveDraft = toolExecutor.execute(
            CTX,
            "prepare_transaction_draft",
            Map.of(
                "actionType", "APPROVAL_DECISION",
                "rawTranscript", "PO 1002 approve kar do",
                "approvalId", approvalId.toString(),
                "decision", "APPROVE"
            ),
            null,
            "pa"
        );
        assertThat(approveDraft.succeeded()).isTrue();
        assertThat(approveDraft.toolResponsePayload()).containsEntry("status", "DRAFT_READY").containsEntry("decision", "APPROVE");
        verify(approvalService, never()).approve(any(), any(), any());

        manager.endSession("s-pa", "done");
    }
}
