package com.vyaparvoice.voice;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.activity.ActivityService;
import com.vyaparvoice.activity.AiTelemetryService;
import com.vyaparvoice.common.StoreContext;
import com.vyaparvoice.common.SupportedLanguages;
import com.vyaparvoice.store.StoreDtos.StoreResponse;
import com.vyaparvoice.store.StoreService;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiFunctionResponse;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveConfig;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveListener;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveSession;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiToolCall;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiUsage;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceClientMessage;
import com.vyaparvoice.voice.VoiceProtocolDtos.VoiceServerEvent;
import com.vyaparvoice.voice.VoiceToolExecutor.ToolExecutionOutcome;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class VoiceSessionManager {

    private static final Logger log = LoggerFactory.getLogger(VoiceSessionManager.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final Map<String, String> FRIENDLY_TOOL_RUNNING_MESSAGES = Map.ofEntries(
        Map.entry("search_products", "Matching products dhoond raha hoon..."),
        Map.entry("get_product_stock", "Product ka stock check kar raha hoon..."),
        Map.entry("get_low_stock_products", "Low-stock items check kar raha hoon..."),
        Map.entry("get_out_of_stock_products", "Out-of-stock items check kar raha hoon..."),
        Map.entry("search_customers", "Customer details dhoond raha hoon..."),
        Map.entry("get_customer_balance", "Customer ka udhaar balance check kar raha hoon..."),
        Map.entry("get_customer_ledger", "Customer ki payment history check kar raha hoon..."),
        Map.entry("search_suppliers", "Supplier details check kar raha hoon..."),
        Map.entry("list_recent_sales", "Recent bills check kar raha hoon..."),
        Map.entry("get_sales_summary", "Sales summary nikal raha hoon..."),
        Map.entry("list_pending_approvals", "Pending approvals check kar raha hoon..."),
        Map.entry("prepare_transaction_draft", "Transaction details taiyar kar raha hoon..."),
        Map.entry("cancel_transaction_draft", "Draft cancel kar raha hoon...")
    );
    private static final Map<String, String> FRIENDLY_TOOL_DONE_MESSAGES = Map.ofEntries(
        Map.entry("search_products", "Product lookup poora hua."),
        Map.entry("get_product_stock", "Stock check poora hua."),
        Map.entry("get_low_stock_products", "Low-stock list mil gayi."),
        Map.entry("get_out_of_stock_products", "Out-of-stock list mil gayi."),
        Map.entry("search_customers", "Customer details mil gayi."),
        Map.entry("get_customer_balance", "Udhaar balance check poora hua."),
        Map.entry("get_customer_ledger", "Payment history check poori hui."),
        Map.entry("search_suppliers", "Supplier details check poori hui."),
        Map.entry("list_recent_sales", "Recent bills mil gaye."),
        Map.entry("get_sales_summary", "Sales summary taiyar hai."),
        Map.entry("list_pending_approvals", "Approvals list mil gayi."),
        Map.entry("prepare_transaction_draft", "Transaction draft taiyar hai."),
        Map.entry("cancel_transaction_draft", "Draft cancel ho gaya.")
    );

    private final GeminiLiveClient geminiLiveClient;
    private final VoiceToolExecutor toolExecutor;
    private final StoreService storeService;
    private final ActivityService activityService;
    private final AiTelemetryService aiTelemetryService;
    private final VoiceProperties properties;
    private final ObjectMapper objectMapper;

    private final ConcurrentHashMap<String, ManagedSession> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TransportRegistration> activeTransports = new ConcurrentHashMap<>();
    private final ExecutorService toolExecutorPool = Executors.newVirtualThreadPerTaskExecutor();

    private record TransportRegistration(UUID storeId, Runnable closeTransport) {}

    public VoiceSessionManager(
        GeminiLiveClient geminiLiveClient,
        VoiceToolExecutor toolExecutor,
        StoreService storeService,
        ActivityService activityService,
        AiTelemetryService aiTelemetryService,
        VoiceProperties properties,
        ObjectMapper objectMapper
    ) {
        this.geminiLiveClient = geminiLiveClient;
        this.toolExecutor = toolExecutor;
        this.storeService = storeService;
        this.activityService = activityService;
        this.aiTelemetryService = aiTelemetryService;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public void handleClientMessage(
        String clientSessionId,
        StoreContext ctx,
        VoiceClientMessage msg,
        Consumer<VoiceServerEvent> emitter
    ) {
        if (msg == null || !StringUtils.hasText(msg.type())) {
            emitError(emitter, clientSessionId, "INVALID_MESSAGE", "Message type is required", true);
            return;
        }

        String type = msg.type().trim().toLowerCase();
        switch (type) {
            case "start_session" -> startSession(clientSessionId, ctx, msg.language(), emitter);
            case "audio_chunk" -> forwardAudio(clientSessionId, msg.data(), msg.mimeType(), emitter);
            case "speech_ended" -> handleSpeechEnded(clientSessionId, emitter);
            case "text_input" -> forwardText(clientSessionId, msg.text(), emitter);
            case "clarification_selected" -> handleClarificationSelected(clientSessionId, msg.draftId(), msg.productId(), emitter);
            case "interrupt" -> handleInterrupt(clientSessionId, emitter);
            case "end_session" -> endSession(clientSessionId, "Client ended voice session");
            default -> emitError(emitter, clientSessionId, "UNKNOWN_MESSAGE_TYPE", "Unsupported message type: " + type, true);
        }
    }

    public void startSession(
        String clientSessionId,
        StoreContext ctx,
        String requestedLanguage,
        Consumer<VoiceServerEvent> emitter
    ) {
        if (sessions.containsKey(clientSessionId)) {
            emitError(emitter, clientSessionId, "SESSION_ALREADY_ACTIVE", "Voice session is already active", true);
            return;
        }

        if (!StringUtils.hasText(properties.getApiKey())) {
            aiTelemetryService.recordTelemetry(
                ctx,
                clientSessionId,
                properties.getModel(),
                "VOICE_SESSION",
                "Voice Session Configuration Error",
                StringUtils.hasText(requestedLanguage) ? requestedLanguage : "hinglish",
                null,
                "FAILED",
                "GEMINI_API_KEY is not configured",
                null, null, null, null, null, null, null, null
            );
            emitError(
                emitter,
                clientSessionId,
                "GEMINI_NOT_CONFIGURED",
                "Gemini API key is not configured on the backend. Set GEMINI_API_KEY in your environment and restart Spring Boot.",
                false
            );
            return;
        }

        StoreResponse store = storeService.getCurrentStore(ctx);
        String language = StringUtils.hasText(requestedLanguage)
            ? requestedLanguage.trim().toLowerCase()
            : store.preferredLanguage();

        ManagedSession managed = new ManagedSession(clientSessionId, ctx, language, store.name(), emitter);
        sessions.put(clientSessionId, managed);

        emitter.accept(VoiceServerEvent.builder("session_started", clientSessionId)
            .modelId(properties.getModel())
            .storeName(store.name())
            .build());

        activityService.recordSuccess(
            ctx,
            "VOICE_SESSION_STARTED",
            "VOICE_SESSION",
            null,
            "Started voice session (" + language + ") using " + properties.getModel()
        );

        try {
            GeminiLiveConfig config = new GeminiLiveConfig(
                properties.getModel(),
                buildSystemInstruction(store, ctx, language),
                properties.getVoiceName(),
                properties.getInputSampleRateHz(),
                properties.getThinkingLevel(),
                properties.getVadSilenceDurationMs(),
                toolExecutor.getFunctionDeclarations()
            );

            GeminiLiveSession geminiSession = geminiLiveClient.connect(config, createGeminiListener(managed));
            managed.setGeminiSession(geminiSession);
        } catch (Exception ex) {
            sessions.remove(clientSessionId);
            String msg = ex.getMessage() != null ? ex.getMessage() : "Failed to connect to Gemini Live";
            activityService.recordFailure(
                ctx,
                "VOICE_SESSION_FAILED",
                "VOICE_SESSION",
                null,
                "Gemini Live connection failed: " + msg
            );
            aiTelemetryService.recordTelemetry(
                ctx, clientSessionId, properties.getModel(), "VOICE_SESSION",
                "Voice Connection Failed", language, null, "FAILED", msg,
                null, null, null, null, null, null, null, null
            );
            emitError(emitter, clientSessionId, "GEMINI_CONNECTION_FAILED", msg, false);
        }
    }

    private void forwardAudio(
        String clientSessionId,
        String base64Data,
        String mimeType,
        Consumer<VoiceServerEvent> emitter
    ) {
        ManagedSession session = sessions.get(clientSessionId);
        if (session == null || !session.isReady()) {
            return;
        }
        if (!StringUtils.hasText(base64Data)) {
            emitError(emitter, clientSessionId, "INVALID_AUDIO_FRAME", "Empty audio frame", true);
            return;
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64Data);
        } catch (IllegalArgumentException ex) {
            emitError(emitter, clientSessionId, "INVALID_AUDIO_FRAME", "Malformed base64 audio frame", true);
            return;
        }
        if (decoded.length == 0 || decoded.length % 2 != 0) {
            emitError(emitter, clientSessionId, "INVALID_AUDIO_FRAME", "Audio frame must be non-empty 16-bit PCM", true);
            return;
        }

        session.touch();
        boolean resumedAfterSpeechEnd = session.markUserAudioActivity();
        session.awaitingConfirmation.set(false);
        if (resumedAfterSpeechEnd
            && session.pendingToolTasks.isEmpty()
            && !session.speakingEmittedForTurn.get()
            && session.firstResponseAt.get() == null
            && session.firstToolStartAt.get() == null
            && session.processingEmittedForTurn.compareAndSet(true, false)) {
            emitProcessingStatus(emitter, clientSessionId, "LISTENING", null, "Sunne ke liye taiyar hoon...", null, null);
        }
        session.geminiSession.sendAudioChunk(base64Data, mimeType);
    }

    private void handleSpeechEnded(String clientSessionId, Consumer<VoiceServerEvent> emitter) {
        ManagedSession session = sessions.get(clientSessionId);
        if (session == null || !session.isReady()) {
            return;
        }
        session.touch();
        session.markEndOfSpeech(true);
        if (session.markAudioStreamEndSignalled()) {
            session.geminiSession.sendAudioStreamEnd();
        }
        if (!session.speakingEmittedForTurn.get()
            && session.pendingToolTasks.isEmpty()
            && session.processingEmittedForTurn.compareAndSet(false, true)) {
            emitProcessingStatus(emitter, clientSessionId, "PROCESSING", null, "Aapki request samajh raha hoon...", null, null);
        }
    }

    private void forwardText(String clientSessionId, String text, Consumer<VoiceServerEvent> emitter) {
        ManagedSession session = sessions.get(clientSessionId);
        if (session == null || !session.isReady()) {
            emitError(emitter, clientSessionId, "SESSION_NOT_READY", "Voice session is not connected", true);
            return;
        }
        if (!StringUtils.hasText(text)) {
            return;
        }
        session.touch();
        session.markUserAudioActivity();
        session.markEndOfSpeech(false);
        session.awaitingConfirmation.set(false);
        if (session.processingEmittedForTurn.compareAndSet(false, true)) {
            emitProcessingStatus(emitter, clientSessionId, "PROCESSING", null, "Aapki request samajh raha hoon...", null, null);
        }
        session.geminiSession.sendTextTurn(text.trim());
    }

    private void handleClarificationSelected(
        String clientSessionId,
        UUID draftId,
        UUID productId,
        Consumer<VoiceServerEvent> emitter
    ) {
        ManagedSession session = sessions.get(clientSessionId);
        if (session == null || !session.isReady() || draftId == null || productId == null) {
            return;
        }
        session.touch();
        session.activeDraftId.set(draftId);
        session.awaitingConfirmation.set(false);
        session.processingEmittedForTurn.set(true);
        emitProcessingStatus(emitter, clientSessionId, "PROCESSING", null, "Chuna hua product confirm kar raha hoon...", null, null);
        session.geminiSession.sendTextTurn(
            "User tapped productId " + productId + " for draftId " + draftId
                + ". Confirm the selected product and read back the updated transaction summary."
        );
        emitToolSummary(emitter, session, "clarification_selected", "Synchronized UI product choice");
    }

    private void handleInterrupt(String clientSessionId, Consumer<VoiceServerEvent> emitter) {
        ManagedSession session = sessions.get(clientSessionId);
        if (session == null) {
            return;
        }
        session.touch();
        session.cancelPendingToolTasks();
        session.resetTurnTimers();
        session.processingEmittedForTurn.set(false);
        session.speakingEmittedForTurn.set(false);
        session.awaitingConfirmation.set(false);
        if (session.geminiSession != null && session.geminiSession.isOpen()) {
            session.geminiSession.sendInterrupt();
        }
        emitter.accept(VoiceServerEvent.builder("session_interrupted", clientSessionId)
            .summary("User interrupted assistant playback")
            .build());
        emitProcessingStatus(emitter, clientSessionId, "LISTENING", null, "Sunne ke liye taiyar hoon...", null, null);
    }

    public void endSession(String clientSessionId, String reason) {
        ManagedSession session = sessions.remove(clientSessionId);
        if (session == null || !session.closed.compareAndSet(false, true)) {
            return;
        }

        session.cancelPendingToolTasks();
        if (session.geminiSession != null) {
            session.geminiSession.close(reason);
        }

        int durationMs = (int) Math.max(0, Duration.between(session.startedAt, Instant.now()).toMillis());
        Integer inputTokens = session.hasUsage ? session.inputTokens : null;
        Integer outputTokens = session.hasUsage ? session.outputTokens : null;
        Integer totalTokens = session.hasUsage ? session.totalTokens : null;
        boolean hasModality = session.hasUsage && session.modalityBreakdownAvailable;
        Integer textIn = hasModality ? session.textInputTokens : null;
        Integer audioIn = hasModality ? session.audioInputTokens : null;
        Integer textOut = hasModality ? session.textOutputTokens : null;
        Integer audioOut = hasModality ? session.audioOutputTokens : null;
        Integer thinkingTokens = session.hasUsage ? session.thinkingTokens : null;
        Integer cachedTokens = session.hasUsage ? session.cachedTokens : null;
        Integer toolUsePromptTokens = session.hasUsage ? session.toolUsePromptTokens : null;
        Integer unclassifiedTokens = session.hasUsage ? session.unclassifiedTokens : null;
        String turnDiagnosticsJson = session.turnDiagnostics.isEmpty() ? null : toJsonSafe(session.turnDiagnostics);

        AiTelemetryService.CostEstimate costEstimate = aiTelemetryService.estimateSessionCost(
            inputTokens, outputTokens, totalTokens,
            textIn, audioIn, textOut, audioOut,
            thinkingTokens, toolUsePromptTokens,
            session.hasUsage, hasModality
        );

        activityService.recordSuccess(
            session.storeContext,
            "VOICE_SESSION_ENDED",
            "VOICE_SESSION",
            null,
            "Ended voice session (" + durationMs + "ms): " + reason
        );

        Integer sessionFirstResponseLatencyMs = session.getSessionAverageFirstResponseLatencyMs();

        aiTelemetryService.recordTelemetry(
            session.storeContext,
            clientSessionId,
            properties.getModel(),
            "VOICE_SESSION",
            "Voice Session Summary",
            session.language,
            session.latestTranscript.get(),
            "SUCCESS",
            null,
            sessionFirstResponseLatencyMs,
            durationMs,
            sessionFirstResponseLatencyMs,
            session.lastToolLatencyMs,
            null,
            inputTokens,
            outputTokens,
            totalTokens,
            textIn,
            audioIn,
            textOut,
            audioOut,
            thinkingTokens,
            cachedTokens,
            toolUsePromptTokens,
            unclassifiedTokens,
            turnDiagnosticsJson,
            true,
            hasModality
        );

        try {
            session.emitter.accept(VoiceServerEvent.builder("session_ended", clientSessionId)
                .modelId(properties.getModel())
                .summary(reason)
                .usageAvailable(session.hasUsage)
                .modalityBreakdownAvailable(hasModality)
                .inputTokens(inputTokens)
                .outputTokens(outputTokens)
                .totalTokens(totalTokens)
                .textInputTokens(textIn)
                .audioInputTokens(audioIn)
                .textOutputTokens(textOut)
                .audioOutputTokens(audioOut)
                .thinkingTokens(thinkingTokens)
                .cachedTokens(cachedTokens)
                .toolUsePromptTokens(toolUsePromptTokens)
                .unclassifiedTokens(unclassifiedTokens)
                .costEstimateAvailable(costEstimate.available())
                .costEstimateType(costEstimate.estimateType())
                .estimatedCostInr(costEstimate.exactCostInr())
                .estimatedCostLowerInr(costEstimate.lowerCostInr())
                .estimatedCostUpperInr(costEstimate.upperCostInr())
                .firstResponseLatencyMs(sessionFirstResponseLatencyMs)
                .sessionDurationMs(durationMs)
                .build());
        } catch (Exception ignored) {
            // Client socket may already be closed
        }
    }

    public int activeSessionCount() {
        return sessions.size();
    }

    public void registerTransport(String wsSessionId, UUID storeId, Runnable closeTransport) {
        if (wsSessionId != null && storeId != null && closeTransport != null) {
            activeTransports.put(wsSessionId, new TransportRegistration(storeId, closeTransport));
        }
    }

    public void unregisterTransport(String wsSessionId) {
        if (wsSessionId != null) {
            activeTransports.remove(wsSessionId);
        }
    }

    public void terminateSessionsForStore(UUID storeId, String reason) {
        if (storeId == null) {
            return;
        }
        for (ManagedSession session : List.copyOf(sessions.values())) {
            if (storeId.equals(session.storeContext.storeId())) {
                endSession(session.clientSessionId, reason);
            }
        }
        for (Map.Entry<String, TransportRegistration> entry : List.copyOf(activeTransports.entrySet())) {
            if (storeId.equals(entry.getValue().storeId())) {
                activeTransports.remove(entry.getKey());
                try {
                    entry.getValue().closeTransport().run();
                } catch (Exception ex) {
                    log.debug("Failed closing WebSocket transport {} on logout: {}", entry.getKey(), ex.getMessage());
                }
            }
        }
    }

    @Scheduled(fixedDelay = 30000)
    public void cleanupTimedOutSessions() {
        Instant cutoff = Instant.now().minusMillis(properties.getSessionTimeoutMs());
        for (ManagedSession session : sessions.values()) {
            if (session.lastActivityAt.isBefore(cutoff)) {
                log.info("Closing idle voice session {}", session.clientSessionId);
                endSession(session.clientSessionId, "Session timed out due to inactivity");
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        for (String id : List.copyOf(sessions.keySet())) {
            endSession(id, "Backend shutting down");
        }
        toolExecutorPool.shutdownNow();
    }

    private GeminiLiveListener createGeminiListener(ManagedSession session) {
        return new GeminiLiveListener() {
            @Override
            public void onSetupComplete() {
                session.touch();
                session.ready.set(true);
                int connectMs = (int) Math.max(0, Duration.between(session.startedAt, Instant.now()).toMillis());
                session.emitter.accept(VoiceServerEvent.builder("session_ready", session.clientSessionId)
                    .modelId(properties.getModel())
                    .storeName(session.storeName)
                    .sampleRate(properties.getOutputSampleRateHz())
                    .status("READY")
                    .latencyMs(connectMs)
                    .build());
                emitProcessingStatus(
                    session.emitter,
                    session.clientSessionId,
                    "LISTENING",
                    null,
                    "Sunne ke liye taiyar hoon...",
                    null,
                    null
                );
            }

            @Override
            public void onAudioOutput(String base64Pcm, String mimeType) {
                if (session.closed.get()) return;
                session.touch();
                flushPendingUserUtterance(session);
                session.recordFirstResponseIfNeeded();
                session.processingEmittedForTurn.set(false);
                if (session.speakingEmittedForTurn.compareAndSet(false, true)) {
                    emitProcessingStatus(
                        session.emitter,
                        session.clientSessionId,
                        "SPEAKING",
                        null,
                        "Jawab suna raha hoon...",
                        null,
                        null
                    );
                }
                session.emitter.accept(VoiceServerEvent.builder("audio_output", session.clientSessionId)
                    .data(base64Pcm)
                    .sampleRate(properties.getOutputSampleRateHz())
                    .firstResponseLatencyMs(session.getActiveOrLatestTurnFirstResponseLatencyMs())
                    .build());
            }

            @Override
            public void onUserTranscript(String text, boolean isFinal) {
                if (session.closed.get() || !StringUtils.hasText(text)) return;
                session.touch();
                String combined = session.appendUserTranscript(text);
                session.latestTranscript.set(combined);
                session.emitter.accept(VoiceServerEvent.builder("user_transcript", session.clientSessionId)
                    .text(combined)
                    .isFinal(isFinal)
                    .build());
                if (isFinal) {
                    session.clearUserTranscriptBuffer();
                    session.markEndOfSpeechIfUnset();
                    if (!session.speakingEmittedForTurn.get()
                        && session.pendingToolTasks.isEmpty()
                        && session.processingEmittedForTurn.compareAndSet(false, true)) {
                        emitProcessingStatus(
                            session.emitter,
                            session.clientSessionId,
                            "PROCESSING",
                            null,
                            "Aapki request samajh raha hoon...",
                            null,
                            null
                        );
                    }
                }
            }

            @Override
            public void onAssistantTranscript(String text, boolean isFinal) {
                if (session.closed.get() || text == null || (text.isEmpty() && !isFinal)) return;
                session.touch();
                flushPendingUserUtterance(session);
                session.recordFirstResponseIfNeeded();
                session.assistantTurnOpen.set(!isFinal);
                session.emitter.accept(VoiceServerEvent.builder("assistant_transcript", session.clientSessionId)
                    .text(text)
                    .isFinal(isFinal)
                    .firstResponseLatencyMs(session.getActiveOrLatestTurnFirstResponseLatencyMs())
                    .build());
            }

            @Override
            public void onToolCalls(List<GeminiToolCall> calls) {
                if (session.closed.get() || calls.isEmpty()) return;
                session.touch();
                session.markEndOfSpeechIfUnset();
                session.markToolPhaseStarted();
                flushPendingUserUtterance(session);
                finalizePendingAssistantUtterance(session);
                session.speakingEmittedForTurn.set(false);

                List<CompletableFuture<Optional<GeminiFunctionResponse>>> batchFutures = new ArrayList<>(calls.size());
                AtomicBoolean batchNeedsConfirmation = new AtomicBoolean(false);

                for (GeminiToolCall call : calls) {
                    if (session.cancelledCallIds.contains(call.id()) || session.closed.get()) {
                        continue;
                    }
                    session.recordToolForCurrentTurn(call.name());
                    session.emitter.accept(VoiceServerEvent.builder("tool_execution_started", session.clientSessionId)
                        .callId(call.id())
                        .toolName(call.name())
                        .status("RUNNING")
                        .build());
                    emitProcessingStatus(
                        session.emitter,
                        session.clientSessionId,
                        "TOOL_RUNNING",
                        call.name(),
                        friendlyToolRunningMessage(call.name()),
                        null,
                        null
                    );

                    CompletableFuture<Optional<GeminiFunctionResponse>> future = CompletableFuture.supplyAsync(() -> {
                        if (session.cancelledCallIds.contains(call.id()) || session.closed.get()) {
                            session.pendingToolTasks.remove(call.id());
                            return Optional.empty();
                        }
                        Instant toolStart = Instant.now();
                        String cacheKey = isCacheableReadTool(call.name()) ? buildCacheKey(call.name(), call.args()) : null;
                        ToolExecutionOutcome outcome = cacheKey != null ? session.getCachedReadToolResult(cacheKey) : null;
                        if (outcome == null) {
                            outcome = toolExecutor.execute(
                                session.storeContext,
                                call.name(),
                                call.args(),
                                session.activeDraftId.get(),
                                session.language
                            );
                            if (cacheKey != null && outcome.succeeded()) {
                                session.putCachedReadToolResult(cacheKey, outcome);
                            } else if (isDraftMutationTool(call.name())) {
                                session.clearReadToolCache();
                            }
                        }
                        int toolMs = (int) Math.max(0, Duration.between(toolStart, Instant.now()).toMillis());
                        session.lastToolLatencyMs = toolMs;
                        session.markToolCompleted(toolMs);

                        if (session.cancelledCallIds.remove(call.id())
                            || !session.completedOrCancelledCallIds.add(call.id())
                            || session.closed.get()) {
                            session.pendingToolTasks.remove(call.id());
                            return Optional.empty();
                        }

                        session.emitter.accept(VoiceServerEvent.builder("tool_execution_completed", session.clientSessionId)
                            .callId(call.id())
                            .toolName(call.name())
                            .status(outcome.succeeded() ? "SUCCESS" : "FAILED")
                            .latencyMs(toolMs)
                            .summary(outcome.summary())
                            .build());
                        emitProcessingStatus(
                            session.emitter,
                            session.clientSessionId,
                            "TOOL_COMPLETED",
                            call.name(),
                            friendlyToolCompletedMessage(call.name()),
                            toolMs,
                            null
                        );

                        if (outcome.createdOrUpdatedDraft() != null) {
                            VoiceDraftEntity draft = outcome.createdOrUpdatedDraft();
                            session.activeDraftId.set(draft.getId());
                            if (outcome.clarificationRequired()) {
                                batchNeedsConfirmation.set(true);
                                session.awaitingConfirmation.set(true);
                                session.emitter.accept(VoiceServerEvent.builder("clarification_required", session.clientSessionId)
                                    .callId(call.id())
                                    .toolName(call.name())
                                    .status("NEEDS_CLARIFICATION")
                                    .latencyMs(toolMs)
                                    .summary(outcome.summary())
                                    .draftId(draft.getId())
                                    .query(outcome.clarificationQuery())
                                    .requestedQuantity(outcome.clarificationQty())
                                    .actionType(draft.getActionType())
                                    .matches(outcome.clarificationMatches())
                                    .build());
                                emitProcessingStatus(
                                    session.emitter,
                                    session.clientSessionId,
                                    "WAITING_FOR_CONFIRMATION",
                                    call.name(),
                                    "Aapki confirmation ka intezaar hai...",
                                    toolMs,
                                    null
                                );
                            } else {
                                batchNeedsConfirmation.set(true);
                                session.awaitingConfirmation.set(true);
                                Map<String, Object> proposalMap = parseMap(draft.getStructuredPayloadJson());
                                session.emitter.accept(VoiceServerEvent.builder("transaction_draft_ready", session.clientSessionId)
                                    .callId(call.id())
                                    .toolName(call.name())
                                    .status("READY")
                                    .latencyMs(toolMs)
                                    .summary(outcome.summary())
                                    .draftId(draft.getId())
                                    .actionType(draft.getActionType())
                                    .proposal(proposalMap)
                                    .build());
                                emitProcessingStatus(
                                    session.emitter,
                                    session.clientSessionId,
                                    "WAITING_FOR_CONFIRMATION",
                                    call.name(),
                                    "Aapki confirmation ka intezaar hai...",
                                    toolMs,
                                    null
                                );
                            }
                        } else if (outcome.draftCancelled()) {
                            session.activeDraftId.set(null);
                            session.awaitingConfirmation.set(false);
                            session.emitter.accept(VoiceServerEvent.builder("draft_cancelled", session.clientSessionId)
                                .callId(call.id())
                                .toolName(call.name())
                                .status("CANCELLED")
                                .latencyMs(toolMs)
                                .summary(outcome.cancellationReason())
                                .draftId(outcome.cancelledDraftId())
                                .build());
                        }

                        session.pendingToolTasks.remove(call.id());
                        return Optional.of(new GeminiFunctionResponse(call.id(), call.name(), outcome.toolResponsePayload()));
                    }, toolExecutorPool);

                    session.pendingToolTasks.put(call.id(), future);
                    batchFutures.add(future);
                }

                if (batchFutures.isEmpty()) {
                    return;
                }

                toolExecutorPool.execute(() -> {
                    try {
                        CompletableFuture.allOf(batchFutures.toArray(new CompletableFuture[0]))
                            .get(8, TimeUnit.SECONDS);
                    } catch (Exception ex) {
                        log.warn("Voice tool batch wait ended with {}: {}", ex.getClass().getSimpleName(), ex.getMessage());
                    }

                    List<GeminiFunctionResponse> batchResponses = new ArrayList<>(batchFutures.size());
                    for (CompletableFuture<Optional<GeminiFunctionResponse>> f : batchFutures) {
                        if (f.isDone() && !f.isCancelled() && !f.isCompletedExceptionally()) {
                            f.getNow(Optional.empty()).ifPresent(batchResponses::add);
                        }
                    }

                    if (!batchResponses.isEmpty()
                        && !session.closed.get()
                        && session.geminiSession != null
                        && session.geminiSession.isOpen()) {
                        session.markToolResponsesSent();
                        session.geminiSession.sendToolResponses(batchResponses);
                        if (!batchNeedsConfirmation.get() && !session.awaitingConfirmation.get()) {
                            session.processingEmittedForTurn.set(true);
                            emitProcessingStatus(
                                session.emitter,
                                session.clientSessionId,
                                "PROCESSING",
                                null,
                                "Aapki request samajh raha hoon...",
                                null,
                                null
                            );
                        }
                    }
                });
            }

            @Override
            public void onToolCallCancellation(List<String> cancelledCallIds) {
                for (String id : cancelledCallIds) {
                    session.cancelledCallIds.add(id);
                    session.completedOrCancelledCallIds.add(id);
                    Future<?> task = session.pendingToolTasks.remove(id);
                    if (task != null) {
                        task.cancel(true);
                    }
                }
                session.emitter.accept(VoiceServerEvent.builder("session_interrupted", session.clientSessionId)
                    .status("CANCELLED_TOOLS")
                    .summary("Cancelled " + cancelledCallIds.size() + " in-flight tool call(s)")
                    .build());
                emitProcessingStatus(
                    session.emitter,
                    session.clientSessionId,
                    "LISTENING",
                    null,
                    "Sunne ke liye taiyar hoon...",
                    null,
                    null
                );
            }

            @Override
            public void onInterrupted() {
                session.cancelPendingToolTasks();
                session.resetTurnTimers();
                session.processingEmittedForTurn.set(false);
                session.speakingEmittedForTurn.set(false);
                session.awaitingConfirmation.set(false);
                flushPendingUserUtterance(session);
                finalizePendingAssistantUtterance(session);
                session.emitter.accept(VoiceServerEvent.builder("session_interrupted", session.clientSessionId)
                    .status("INTERRUPTED")
                    .summary("Barge-in detected")
                    .build());
                emitProcessingStatus(
                    session.emitter,
                    session.clientSessionId,
                    "LISTENING",
                    null,
                    "Sunne ke liye taiyar hoon...",
                    null,
                    null
                );
            }

            @Override
            public void onTurnComplete() {
                session.markTurnCompletedAndLog(log);
                session.turnInputStartedAt.set(null);
                session.processingEmittedForTurn.set(false);
                session.speakingEmittedForTurn.set(false);
                flushPendingUserUtterance(session);
                finalizePendingAssistantUtterance(session);
                if (!session.awaitingConfirmation.get()) {
                    emitProcessingStatus(
                        session.emitter,
                        session.clientSessionId,
                        "LISTENING",
                        null,
                        "Sunne ke liye taiyar hoon...",
                        null,
                        null
                    );
                }
            }

            @Override
            public void onUsageMetadata(GeminiUsage usage) {
                if (usage == null) return;
                if (usage.promptTokenCount() != null || usage.candidatesTokenCount() != null
                    || usage.totalTokenCount() != null || usage.modalityBreakdownAvailable()) {
                    session.recordUsageFrame(usage);

                    AiTelemetryService.CostEstimate costEstimate = aiTelemetryService.estimateSessionCost(
                        session.inputTokens,
                        session.outputTokens,
                        session.totalTokens,
                        session.textInputTokens,
                        session.audioInputTokens,
                        session.textOutputTokens,
                        session.audioOutputTokens,
                        session.thinkingTokens,
                        session.toolUsePromptTokens,
                        true,
                        session.modalityBreakdownAvailable
                    );

                    int durMs = (int) Math.max(0, Duration.between(session.startedAt, Instant.now()).toMillis());
                    session.emitter.accept(VoiceServerEvent.builder("telemetry_update", session.clientSessionId)
                        .modelId(properties.getModel())
                        .usageAvailable(true)
                        .modalityBreakdownAvailable(session.modalityBreakdownAvailable)
                        .inputTokens(session.inputTokens)
                        .outputTokens(session.outputTokens)
                        .totalTokens(session.totalTokens)
                        .textInputTokens(session.modalityBreakdownAvailable ? session.textInputTokens : null)
                        .audioInputTokens(session.modalityBreakdownAvailable ? session.audioInputTokens : null)
                        .textOutputTokens(session.modalityBreakdownAvailable ? session.textOutputTokens : null)
                        .audioOutputTokens(session.modalityBreakdownAvailable ? session.audioOutputTokens : null)
                        .thinkingTokens(session.thinkingTokens)
                        .cachedTokens(session.cachedTokens)
                        .toolUsePromptTokens(session.toolUsePromptTokens)
                        .unclassifiedTokens(session.unclassifiedTokens)
                        .costEstimateAvailable(costEstimate.available())
                        .costEstimateType(costEstimate.estimateType())
                        .estimatedCostInr(costEstimate.exactCostInr())
                        .estimatedCostLowerInr(costEstimate.lowerCostInr())
                        .estimatedCostUpperInr(costEstimate.upperCostInr())
                        .firstResponseLatencyMs(session.getActiveOrLatestTurnFirstResponseLatencyMs())
                        .sessionDurationMs(durMs)
                        .build());
                }
            }

            @Override
            public void onError(String code, String message, boolean recoverable) {
                emitError(session.emitter, session.clientSessionId, code, message, recoverable);
                if (!recoverable) {
                    endSession(session.clientSessionId, message);
                }
            }

            @Override
            public void onClosed(String reason) {
                endSession(session.clientSessionId, reason);
            }
        };
    }

    private void flushPendingUserUtterance(ManagedSession session) {
        String pending = session.consumeUserTranscriptBuffer();
        if (StringUtils.hasText(pending)) {
            session.latestTranscript.set(pending);
            session.emitter.accept(VoiceServerEvent.builder("user_transcript", session.clientSessionId)
                .text(pending)
                .isFinal(true)
                .build());
        }
    }

    private void finalizePendingAssistantUtterance(ManagedSession session) {
        if (session.assistantTurnOpen.compareAndSet(true, false)) {
            session.emitter.accept(VoiceServerEvent.builder("assistant_transcript", session.clientSessionId)
                .text("")
                .isFinal(true)
                .build());
        }
    }

    private String toJsonSafe(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return null;
        }
    }

    private boolean isCacheableReadTool(String name) {
        return "search_products".equals(name)
            || "get_product_stock".equals(name)
            || "get_low_stock_products".equals(name)
            || "get_out_of_stock_products".equals(name)
            || "search_customers".equals(name)
            || "get_customer_balance".equals(name)
            || "search_suppliers".equals(name)
            || "list_recent_sales".equals(name)
            || "get_sales_summary".equals(name)
            || "list_pending_approvals".equals(name);
    }

    private boolean isDraftMutationTool(String name) {
        return "prepare_transaction_draft".equals(name) || "cancel_transaction_draft".equals(name);
    }

    private String buildCacheKey(String name, Map<String, Object> args) {
        if (args == null || args.isEmpty()) {
            return name + ":{}";
        }
        Map<String, Object> normalized = new LinkedHashMap<>();
        args.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .forEach(entry -> {
                Object val = entry.getValue();
                if (val instanceof String str) {
                    normalized.put(entry.getKey(), str.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
                } else {
                    normalized.put(entry.getKey(), val);
                }
            });
        try {
            return name + ":" + objectMapper.writeValueAsString(normalized);
        } catch (Exception ex) {
            return name + ":" + String.valueOf(normalized);
        }
    }

    private String buildSystemInstruction(StoreResponse store, StoreContext ctx, String language) {
        String actorName = StringUtils.hasText(ctx.actorName()) ? ctx.actorName() : store.ownerName();
        String actorRole = StringUtils.hasText(ctx.actorRole()) ? ctx.actorRole() : StoreContext.ROLE_OWNER;
        String languageLabel = SupportedLanguages.displayName(language);
        return """
            You are VyaparVoice, concise AI munim for "%s" (Owner: %s). Current user: %s (%s). Default lang: %s (%s).
            Multilingual capability: You natively understand, speak, and write Hindi, Hinglish, English, Punjabi, Gujarati, Marathi, Bengali, Tamil, Telugu, Kannada, Malayalam, and any other Indian language. ALWAYS respond naturally in the default language or auto-switch seamlessly to whichever language or script the user speaks or requests; NEVER claim you cannot speak or write Punjabi, Gujarati, or any other regional language.
            Rules:
            1. Store ops only (sales, billing, sale summary/reversals, products/inventory/low-stock/out-of-stock, udhaar/jama/customers, suppliers, POs, approvals); politely decline unrelated non-store requests.
            2. Call read-only tools directly (search_products, get_low_stock_products, get_out_of_stock_products, get_product_stock, search_customers, get_customer_balance, get_customer_ledger, search_suppliers, list_recent_sales, get_sales_summary, list_pending_approvals); never invent prices, SKUs, stock, balances, customers, bills, or suppliers.
            3. Search supports partial/reordered words, phone digits & Hinglish spelling (e.g. "Maggi aata noodles", "Sharma ji"). Call each search cleanly; do not call search_suppliers for products or search unrelated entities. For multi-entity requests, call read tools in parallel in one turn.
            4. If search_products or search_customers returns requiresClarification=true, never guess or auto-pick; ask which exact variant or customer (by name/shop/phone last digits). If hasMore=true, pass offset to fetch more or ask user to narrow.
            5. Never guess qty, price for a new product, paymentMode (CASH/UPI/UDHAAR), or cancellation/rejection reason. Ask one short question if missing. Do NOT claim a transaction or record change is staged unless prepare_transaction_draft returned status="DRAFT_READY" with draftCreated=true.
            6. Permissions & full voice operations: When user role is OWNER, NEVER claim they lack owner permissions or refuse adding/editing catalog products, customers, suppliers, cancelling sales, or reviewing approvals. You CAN stage all store operations via prepare_transaction_draft for confirmation: SALE, PAYMENT, CREDIT, STOCK_ADJUSTMENT, PURCHASE_ORDER, CREATE_PRODUCT, UPDATE_PRODUCT, CREATE_CUSTOMER, UPDATE_CUSTOMER, CREATE_SUPPLIER, CANCEL_SALE, and APPROVAL_DECISION. Mention owner approval ONLY when a tool returns requiresOwnerApproval=true and explain the exact ownerApprovalReason (e.g. high-value PO or Udhaar credit-limit override).
            7. Keep routine replies brief (<=1 short sentence). Never shorten financial figures, variants, or warnings.
            8. On DRAFT_READY, read back key details (product/customer/supplier, qty, price/amount/mode/action) and ask to tap Confirm.
            9. On correction ("nahi 3"), update draftId via prepare_transaction_draft and read back updated details. On cancel, call cancel_transaction_draft.
            """.formatted(store.name(), store.ownerName(), actorName, actorRole, language, languageLabel);
    }

    private void emitToolSummary(Consumer<VoiceServerEvent> emitter, ManagedSession session, String tool, String summary) {
        emitter.accept(VoiceServerEvent.builder("tool_execution_completed", session.clientSessionId)
            .toolName(tool)
            .status("SUCCESS")
            .latencyMs(0)
            .summary(summary)
            .build());
    }

    private String friendlyToolRunningMessage(String toolName) {
        if (!StringUtils.hasText(toolName)) {
            return "Store record check kar raha hoon...";
        }
        return FRIENDLY_TOOL_RUNNING_MESSAGES.getOrDefault(toolName, "Store record check kar raha hoon...");
    }

    private String friendlyToolCompletedMessage(String toolName) {
        if (!StringUtils.hasText(toolName)) {
            return "Store check poora hua.";
        }
        return FRIENDLY_TOOL_DONE_MESSAGES.getOrDefault(toolName, "Store check poora hua.");
    }

    private void emitProcessingStatus(
        Consumer<VoiceServerEvent> emitter,
        String sessionId,
        String state,
        String toolName,
        String friendlyMessage,
        Integer latencyMs,
        Boolean recoverable
    ) {
        emitter.accept(VoiceServerEvent.builder("processing_status", sessionId)
            .status(state)
            .toolName(toolName)
            .message(friendlyMessage)
            .summary(friendlyMessage)
            .latencyMs(latencyMs)
            .recoverable(recoverable)
            .build());
    }

    private void emitError(
        Consumer<VoiceServerEvent> emitter,
        String sessionId,
        String errorCode,
        String message,
        boolean recoverable
    ) {
        emitter.accept(VoiceServerEvent.builder("error", sessionId)
            .status("ERROR")
            .errorCode(errorCode)
            .message(message)
            .recoverable(recoverable)
            .build());
        emitProcessingStatus(
            emitter,
            sessionId,
            "ERROR",
            null,
            "Voice connection error. Kripya retry karein.",
            null,
            recoverable
        );
    }

    private Map<String, Object> parseMap(String json) {
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private record CachedToolEntry(ToolExecutionOutcome outcome, Instant cachedAt) {
    }

    private static final class ManagedSession {
        private static final long TOOL_CACHE_TTL_MS = 30000L;
        private static final int MAX_TURN_DIAGNOSTICS = 40;

        final String clientSessionId;
        final StoreContext storeContext;
        final String language;
        final String storeName;
        final Consumer<VoiceServerEvent> emitter;
        final Instant startedAt = Instant.now();
        volatile Instant lastActivityAt = Instant.now();
        volatile GeminiLiveSession geminiSession;
        final AtomicBoolean ready = new AtomicBoolean(false);
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicBoolean assistantTurnOpen = new AtomicBoolean(false);
        final AtomicBoolean processingEmittedForTurn = new AtomicBoolean(false);
        final AtomicBoolean speakingEmittedForTurn = new AtomicBoolean(false);
        final AtomicBoolean awaitingConfirmation = new AtomicBoolean(false);
        final AtomicBoolean speechEndedSignalled = new AtomicBoolean(false);
        final AtomicReference<UUID> activeDraftId = new AtomicReference<>();
        final AtomicReference<Instant> turnInputStartedAt = new AtomicReference<>();
        final AtomicReference<Instant> lastUserAudioAt = new AtomicReference<>();
        final AtomicReference<Instant> clientSpeechEndedAt = new AtomicReference<>();
        final AtomicReference<Instant> endOfSpeechAt = new AtomicReference<>();
        final AtomicReference<Instant> firstToolStartAt = new AtomicReference<>();
        final AtomicReference<Instant> firstToolEndAt = new AtomicReference<>();
        final AtomicReference<Instant> toolResponsesSentAt = new AtomicReference<>();
        final AtomicReference<Instant> postToolFirstResponseAt = new AtomicReference<>();
        final AtomicReference<Instant> firstResponseAt = new AtomicReference<>();
        final AtomicReference<Map<String, Object>> latestTurnTimeline = new AtomicReference<>();
        final AtomicReference<String> latestTranscript = new AtomicReference<>();
        final StringBuilder userUtteranceBuffer = new StringBuilder();
        final ConcurrentHashMap<String, Future<?>> pendingToolTasks = new ConcurrentHashMap<>();
        final ConcurrentHashMap<String, CachedToolEntry> readToolCache = new ConcurrentHashMap<>();
        final Set<String> cancelledCallIds = ConcurrentHashMap.newKeySet();
        final Set<String> completedOrCancelledCallIds = ConcurrentHashMap.newKeySet();
        final List<String> currentTurnToolNames = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<Map<String, Object>> turnDiagnostics = new java.util.concurrent.CopyOnWriteArrayList<>();

        volatile Integer firstResponseLatencyMs;
        volatile Integer currentTurnFirstResponseLatencyMs;
        volatile Integer latestTurnFirstResponseLatencyMs;
        volatile Integer latestTurnThinkingTokens;
        volatile Integer lastToolLatencyMs;
        int completedTurnCount = 0;
        long sessionFirstResponseSumMs = 0L;
        int sessionFirstResponseCount = 0;
        volatile boolean hasUsage = false;
        volatile boolean modalityBreakdownAvailable = false;
        volatile boolean incrementalUsageModeDetected = false;
        volatile int inputTokens = 0;
        volatile int outputTokens = 0;
        volatile int totalTokens = 0;
        volatile int textInputTokens = 0;
        volatile int audioInputTokens = 0;
        volatile int textOutputTokens = 0;
        volatile int audioOutputTokens = 0;
        volatile int thinkingTokens = 0;
        volatile int cachedTokens = 0;
        volatile int toolUsePromptTokens = 0;
        volatile int unclassifiedTokens = 0;

        Integer prevRawInput;
        Integer prevRawOutput;
        Integer prevRawTotal;
        int prevRawTextIn = 0;
        int prevRawAudioIn = 0;
        int prevRawTextOut = 0;
        int prevRawAudioOut = 0;
        int prevRawThinking = 0;
        int prevRawToolUse = 0;
        int prevRawUnclassified = 0;
        int usageTurnCount = 0;

        ManagedSession(
            String clientSessionId,
            StoreContext storeContext,
            String language,
            String storeName,
            Consumer<VoiceServerEvent> emitter
        ) {
            this.clientSessionId = clientSessionId;
            this.storeContext = storeContext;
            this.language = language;
            this.storeName = storeName;
            this.emitter = emitter;
        }

        void setGeminiSession(GeminiLiveSession geminiSession) {
            this.geminiSession = geminiSession;
        }

        boolean isReady() {
            return ready.get() && !closed.get() && geminiSession != null && geminiSession.isOpen();
        }

        void touch() {
            this.lastActivityAt = Instant.now();
        }

        void recordToolForCurrentTurn(String toolName) {
            if (StringUtils.hasText(toolName)) {
                currentTurnToolNames.add(toolName);
            }
        }

        synchronized void recordUsageFrame(GeminiUsage usage) {
            this.hasUsage = true;
            int rawIn = usage.promptTokenCount() != null ? usage.promptTokenCount() : 0;
            int rawOut = usage.candidatesTokenCount() != null ? usage.candidatesTokenCount() : 0;
            int rawTotal = usage.totalTokenCount() != null ? usage.totalTokenCount() : (rawIn + rawOut);
            int rawTextIn = usage.textInputTokens() != null ? usage.textInputTokens() : 0;
            int rawAudioIn = usage.audioInputTokens() != null ? usage.audioInputTokens() : 0;
            int rawTextOut = usage.textOutputTokens() != null ? usage.textOutputTokens() : 0;
            int rawAudioOut = usage.audioOutputTokens() != null ? usage.audioOutputTokens() : 0;
            boolean thinkingSupplied = usage.thinkingTokens() != null;
            int rawThinking = thinkingSupplied ? usage.thinkingTokens() : 0;
            int rawCached = usage.cachedTokens() != null ? usage.cachedTokens() : 0;
            int rawToolUse = usage.toolUsePromptTokens() != null ? usage.toolUsePromptTokens() : 0;
            int rawUnclassified = usage.unclassifiedTokens() != null ? usage.unclassifiedTokens() : 0;

            String mode;
            int deltaIn;
            int deltaOut;
            int deltaTotal;
            int deltaTextIn;
            int deltaAudioIn;
            int deltaTextOut;
            int deltaAudioOut;
            int deltaThinking;
            int deltaToolUse;
            int deltaUnclassified;

            if (prevRawTotal == null) {
                mode = "INITIAL";
                deltaIn = rawIn;
                deltaOut = rawOut;
                deltaTotal = rawTotal;
                deltaTextIn = rawTextIn;
                deltaAudioIn = rawAudioIn;
                deltaTextOut = rawTextOut;
                deltaAudioOut = rawAudioOut;
                deltaThinking = rawThinking;
                deltaToolUse = rawToolUse;
                deltaUnclassified = rawUnclassified;

                this.inputTokens = rawIn;
                this.outputTokens = rawOut;
                this.totalTokens = rawTotal;
                this.modalityBreakdownAvailable = usage.modalityBreakdownAvailable();
                this.textInputTokens = rawTextIn;
                this.audioInputTokens = rawAudioIn;
                this.textOutputTokens = rawTextOut;
                this.audioOutputTokens = rawAudioOut;
                this.thinkingTokens = rawThinking;
                this.cachedTokens = rawCached;
                this.toolUsePromptTokens = rawToolUse;
                this.unclassifiedTokens = rawUnclassified;
            } else if (!incrementalUsageModeDetected && rawTotal >= prevRawTotal && rawIn >= prevRawInput) {
                mode = "CUMULATIVE_DELTA";
                deltaIn = rawIn - prevRawInput;
                deltaOut = Math.max(0, rawOut - prevRawOutput);
                deltaTotal = rawTotal - prevRawTotal;
                deltaTextIn = Math.max(0, rawTextIn - prevRawTextIn);
                deltaAudioIn = Math.max(0, rawAudioIn - prevRawAudioIn);
                deltaTextOut = Math.max(0, rawTextOut - prevRawTextOut);
                deltaAudioOut = Math.max(0, rawAudioOut - prevRawAudioOut);
                deltaThinking = Math.max(0, rawThinking - prevRawThinking);
                deltaToolUse = Math.max(0, rawToolUse - prevRawToolUse);
                deltaUnclassified = Math.max(0, rawUnclassified - prevRawUnclassified);

                this.inputTokens = rawIn;
                this.outputTokens = rawOut;
                this.totalTokens = rawTotal;
                this.modalityBreakdownAvailable = usage.modalityBreakdownAvailable();
                if (usage.modalityBreakdownAvailable()) {
                    this.textInputTokens = rawTextIn;
                    this.audioInputTokens = rawAudioIn;
                    this.textOutputTokens = rawTextOut;
                    this.audioOutputTokens = rawAudioOut;
                }
                this.thinkingTokens = rawThinking;
                this.cachedTokens = rawCached;
                this.toolUsePromptTokens = rawToolUse;
                this.unclassifiedTokens = rawUnclassified;
            } else {
                incrementalUsageModeDetected = true;
                mode = "INCREMENTAL";
                deltaIn = rawIn;
                deltaOut = rawOut;
                deltaTotal = rawTotal;
                deltaTextIn = rawTextIn;
                deltaAudioIn = rawAudioIn;
                deltaTextOut = rawTextOut;
                deltaAudioOut = rawAudioOut;
                deltaThinking = rawThinking;
                deltaToolUse = rawToolUse;
                deltaUnclassified = rawUnclassified;

                this.inputTokens += rawIn;
                this.outputTokens += rawOut;
                this.totalTokens += rawTotal;
                this.modalityBreakdownAvailable = this.modalityBreakdownAvailable && usage.modalityBreakdownAvailable();
                this.textInputTokens += rawTextIn;
                this.audioInputTokens += rawAudioIn;
                this.textOutputTokens += rawTextOut;
                this.audioOutputTokens += rawAudioOut;
                this.thinkingTokens += rawThinking;
                this.cachedTokens += rawCached;
                this.toolUsePromptTokens += rawToolUse;
                this.unclassifiedTokens += rawUnclassified;
            }

            this.prevRawInput = rawIn;
            this.prevRawOutput = rawOut;
            this.prevRawTotal = rawTotal;
            this.prevRawTextIn = rawTextIn;
            this.prevRawAudioIn = rawAudioIn;
            this.prevRawTextOut = rawTextOut;
            this.prevRawAudioOut = rawAudioOut;
            this.prevRawThinking = rawThinking;
            this.prevRawToolUse = rawToolUse;
            this.prevRawUnclassified = rawUnclassified;

            Integer suppliedDeltaThinking = thinkingSupplied ? deltaThinking : null;
            if (suppliedDeltaThinking != null) {
                this.latestTurnThinkingTokens = suppliedDeltaThinking;
            }

            if (deltaTotal > 0 || !currentTurnToolNames.isEmpty()) {
                usageTurnCount += 1;
                if (turnDiagnostics.size() < MAX_TURN_DIAGNOSTICS) {
                    Map<String, Object> entry = new java.util.LinkedHashMap<>();
                    entry.put("turn", usageTurnCount);
                    entry.put("mode", mode);
                    entry.put("deltaIn", deltaIn);
                    entry.put("deltaTextIn", deltaTextIn);
                    entry.put("deltaAudioIn", deltaAudioIn);
                    entry.put("deltaOut", deltaOut);
                    entry.put("deltaTextOut", deltaTextOut);
                    entry.put("deltaAudioOut", deltaAudioOut);
                    entry.put("deltaThinking", suppliedDeltaThinking);
                    entry.put("deltaToolUse", deltaToolUse);
                    entry.put("deltaUnclassified", deltaUnclassified);
                    entry.put("deltaTotal", deltaTotal);
                    entry.put("cumulativeTotal", this.totalTokens);
                    entry.put("hadToolCall", !currentTurnToolNames.isEmpty());
                    entry.put("tools", List.copyOf(currentTurnToolNames));
                    Map<String, Object> timeline = latestTurnTimeline.getAndSet(null);
                    if (timeline != null && !timeline.isEmpty()) {
                        entry.put("latencyTimeline", timeline);
                        if (suppliedDeltaThinking != null) {
                            timeline.putIfAbsent("thoughtsTokenCount", suppliedDeltaThinking);
                        }
                    }
                    turnDiagnostics.add(entry);
                }
                currentTurnToolNames.clear();
            }
        }

        synchronized String appendUserTranscript(String fragment) {
            String trimmed = fragment.trim();
            if (trimmed.isEmpty()) {
                return userUtteranceBuffer.toString();
            }
            String existing = userUtteranceBuffer.toString();
            if (existing.isEmpty()) {
                userUtteranceBuffer.append(trimmed);
            } else if (trimmed.startsWith(existing)) {
                userUtteranceBuffer.setLength(0);
                userUtteranceBuffer.append(trimmed);
            } else if (!existing.endsWith(trimmed)) {
                char last = existing.charAt(existing.length() - 1);
                char next = fragment.charAt(0);
                if (!Character.isWhitespace(last) && !Character.isWhitespace(next)
                    && ",.?!".indexOf(next) < 0) {
                    userUtteranceBuffer.append(' ');
                }
                userUtteranceBuffer.append(trimmed);
            }
            return userUtteranceBuffer.toString();
        }

        synchronized String consumeUserTranscriptBuffer() {
            String val = userUtteranceBuffer.toString().trim();
            userUtteranceBuffer.setLength(0);
            return val;
        }

        synchronized void clearUserTranscriptBuffer() {
            userUtteranceBuffer.setLength(0);
        }

        ToolExecutionOutcome getCachedReadToolResult(String key) {
            CachedToolEntry entry = readToolCache.get(key);
            if (entry == null) {
                return null;
            }
            if (Duration.between(entry.cachedAt(), Instant.now()).toMillis() > TOOL_CACHE_TTL_MS) {
                readToolCache.remove(key);
                return null;
            }
            return entry.outcome();
        }

        void putCachedReadToolResult(String key, ToolExecutionOutcome outcome) {
            readToolCache.put(key, new CachedToolEntry(outcome, Instant.now()));
        }

        void clearReadToolCache() {
            readToolCache.clear();
        }

        boolean markUserAudioActivity() {
            Instant now = Instant.now();
            turnInputStartedAt.compareAndSet(null, now);
            lastUserAudioAt.set(now);
            boolean clearedStaleEos = endOfSpeechAt.getAndSet(null) != null;
            if (clearedStaleEos) {
                clientSpeechEndedAt.set(null);
                speechEndedSignalled.set(false);
            }
            return clearedStaleEos;
        }

        void markEndOfSpeech(boolean fromClientSpeechEnd) {
            Instant now = Instant.now();
            if (fromClientSpeechEnd) {
                clientSpeechEndedAt.compareAndSet(null, now);
            }
            endOfSpeechAt.set(now);
        }

        boolean markAudioStreamEndSignalled() {
            return speechEndedSignalled.compareAndSet(false, true);
        }

        void markEndOfSpeechIfUnset() {
            endOfSpeechAt.compareAndSet(null, Instant.now());
        }

        void markToolPhaseStarted() {
            firstToolStartAt.compareAndSet(null, Instant.now());
        }

        void markToolCompleted(int toolMs) {
            firstToolEndAt.compareAndSet(null, Instant.now());
            this.lastToolLatencyMs = toolMs;
        }

        void markToolResponsesSent() {
            toolResponsesSentAt.set(Instant.now());
        }

        Integer getActiveOrLatestTurnFirstResponseLatencyMs() {
            return currentTurnFirstResponseLatencyMs != null
                ? currentTurnFirstResponseLatencyMs
                : latestTurnFirstResponseLatencyMs;
        }

        Integer getSessionAverageFirstResponseLatencyMs() {
            if (sessionFirstResponseCount <= 0) {
                return firstResponseLatencyMs;
            }
            return (int) Math.round((double) sessionFirstResponseSumMs / sessionFirstResponseCount);
        }

        void resetTurnTimers() {
            endOfSpeechAt.set(null);
            clientSpeechEndedAt.set(null);
            lastUserAudioAt.set(null);
            turnInputStartedAt.set(null);
            firstToolStartAt.set(null);
            firstToolEndAt.set(null);
            toolResponsesSentAt.set(null);
            postToolFirstResponseAt.set(null);
            firstResponseAt.set(null);
            speechEndedSignalled.set(false);
            currentTurnFirstResponseLatencyMs = null;
            latestTurnThinkingTokens = null;
        }

        void recordFirstResponseIfNeeded() {
            Instant now = Instant.now();
            firstResponseAt.compareAndSet(null, now);
            if (toolResponsesSentAt.get() != null) {
                postToolFirstResponseAt.compareAndSet(null, now);
            }
            Instant eos = endOfSpeechAt.get();
            Instant turnStart = eos != null ? eos : turnInputStartedAt.getAndSet(null);
            if (turnStart != null && currentTurnFirstResponseLatencyMs == null) {
                int latency = (int) Math.max(0, Duration.between(turnStart, now).toMillis());
                currentTurnFirstResponseLatencyMs = latency;
                latestTurnFirstResponseLatencyMs = latency;
                sessionFirstResponseSumMs += latency;
                sessionFirstResponseCount += 1;
                if (firstResponseLatencyMs == null) {
                    firstResponseLatencyMs = latency;
                }
            } else {
                turnInputStartedAt.set(null);
            }
        }

        void markTurnCompletedAndLog(Logger logger) {
            Instant now = Instant.now();
            Instant eos = endOfSpeechAt.getAndSet(null);
            Instant clientEos = clientSpeechEndedAt.getAndSet(null);
            Instant lastAudio = lastUserAudioAt.getAndSet(null);
            Instant toolStart = firstToolStartAt.getAndSet(null);
            Instant toolEnd = firstToolEndAt.getAndSet(null);
            Instant toolsSent = toolResponsesSentAt.getAndSet(null);
            Instant postToolResp = postToolFirstResponseAt.getAndSet(null);
            Instant respStart = firstResponseAt.getAndSet(null);
            speechEndedSignalled.set(false);
            Integer turnFirstRespMs = currentTurnFirstResponseLatencyMs;
            currentTurnFirstResponseLatencyMs = null;
            Integer thoughtsForTurn = latestTurnThinkingTokens;
            latestTurnThinkingTokens = null;

            Instant anchor = eos != null ? eos : lastAudio;
            if (anchor == null) {
                return;
            }
            completedTurnCount += 1;
            Map<String, Object> timeline = new LinkedHashMap<>();
            timeline.put("turn", completedTurnCount);
            timeline.put("clientSpeechEndReceived", clientEos != null);
            if (lastAudio != null && (clientEos != null || eos != null)) {
                Instant vadAnchor = clientEos != null ? clientEos : eos;
                timeline.put("vadSilenceWaitMs", Math.max(0, Duration.between(lastAudio, vadAnchor).toMillis()));
            }
            if (turnFirstRespMs != null) {
                timeline.put("turnFirstResponseLatencyMs", turnFirstRespMs);
            }
            if (toolStart != null) {
                timeline.put("eosToFirstToolMs", Math.max(0, Duration.between(anchor, toolStart).toMillis()));
            }
            if (toolStart != null && toolEnd != null) {
                timeline.put("toolDurationMs", Math.max(0, Duration.between(toolStart, toolEnd).toMillis()));
            }
            Instant effectivePostToolResp = postToolResp != null
                ? postToolResp
                : (toolsSent != null && respStart != null && !respStart.isBefore(toolsSent) ? respStart : null);
            if (toolsSent != null && effectivePostToolResp != null) {
                long postToolMs = Math.max(0, Duration.between(toolsSent, effectivePostToolResp).toMillis());
                timeline.put("postToolModelResponseMs", postToolMs);
                timeline.put("subsequentModelTurnToAudioMs", postToolMs);
            }
            if (respStart != null) {
                timeline.put("eosToFirstResponseMs", Math.max(0, Duration.between(anchor, respStart).toMillis()));
            }
            timeline.put("eosToTurnCompleteMs", Math.max(0, Duration.between(anchor, now).toMillis()));
            if (thoughtsForTurn != null) {
                timeline.put("thoughtsTokenCount", thoughtsForTurn);
            }
            latestTurnTimeline.set(timeline);

            logger.info(
                "Voice turn timing [session={}]: turn={}, tools={}, clientSpeechEndReceived={}, vadWaitMs={}, firstRespMs={}, eosToToolMs={}, toolMs={}, postToolModelMs={}, eosToRespMs={}, eosToCompleteMs={}, thoughtsTokenCount={}",
                clientSessionId,
                completedTurnCount,
                currentTurnToolNames.isEmpty() ? "[]" : currentTurnToolNames,
                timeline.get("clientSpeechEndReceived"),
                timeline.get("vadSilenceWaitMs"),
                timeline.get("turnFirstResponseLatencyMs"),
                timeline.get("eosToFirstToolMs"),
                timeline.get("toolDurationMs"),
                timeline.get("postToolModelResponseMs"),
                timeline.get("eosToFirstResponseMs"),
                timeline.get("eosToTurnCompleteMs"),
                thoughtsForTurn
            );
        }

        void cancelPendingToolTasks() {
            for (Map.Entry<String, Future<?>> entry : pendingToolTasks.entrySet()) {
                cancelledCallIds.add(entry.getKey());
                completedOrCancelledCallIds.add(entry.getKey());
                entry.getValue().cancel(true);
            }
            pendingToolTasks.clear();
        }
    }
}
