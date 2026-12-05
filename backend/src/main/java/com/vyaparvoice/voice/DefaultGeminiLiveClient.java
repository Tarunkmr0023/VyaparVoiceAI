package com.vyaparvoice.voice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class DefaultGeminiLiveClient implements GeminiLiveClient {

    private static final Logger log = LoggerFactory.getLogger(DefaultGeminiLiveClient.class);

    private final VoiceProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public DefaultGeminiLiveClient(VoiceProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(Math.max(2000, properties.getConnectTimeoutMs())))
            .build();
    }

    @Override
    public GeminiLiveSession connect(GeminiLiveConfig config, GeminiLiveListener listener) {
        if (!StringUtils.hasText(properties.getApiKey())) {
            throw new IllegalStateException("GEMINI_API_KEY is not configured on the backend");
        }

        String separator = properties.getLiveWsUrl().contains("?") ? "&" : "?";
        String encodedKey = URLEncoder.encode(properties.getApiKey().trim(), StandardCharsets.UTF_8);
        URI uri = URI.create(properties.getLiveWsUrl() + separator + "key=" + encodedKey);

        AtomicBoolean openFlag = new AtomicBoolean(false);
        StringBuilder textBuffer = new StringBuilder();
        ByteArrayOutputStream binaryBuffer = new ByteArrayOutputStream();
        List<String> effectiveModalities = resolveEffectiveModalities(config);
        boolean audioMode = effectiveModalities.contains("AUDIO");

        WebSocket.Listener wsListener = new WebSocket.Listener() {
            @Override
            public void onOpen(WebSocket webSocket) {
                openFlag.set(true);
                webSocket.request(1);
            }

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                textBuffer.append(data);
                if (last) {
                    String json = textBuffer.toString();
                    textBuffer.setLength(0);
                    handleServerJson(json, audioMode, listener);
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                binaryBuffer.writeBytes(bytes);
                if (last) {
                    String json = binaryBuffer.toString(StandardCharsets.UTF_8);
                    binaryBuffer.reset();
                    handleServerJson(json, audioMode, listener);
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                openFlag.set(false);
                listener.onClosed("Gemini Live closed (" + statusCode + "): " + (reason != null ? reason : ""));
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                openFlag.set(false);
                log.warn("Gemini Live WebSocket error: {}", sanitizeUrl(error.getMessage()));
                listener.onError("GEMINI_WS_ERROR", "Gemini Live connection error", false);
            }
        };

        try {
            WebSocket ws = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(2000, properties.getConnectTimeoutMs())))
                .buildAsync(uri, wsListener)
                .get(Math.max(3000, properties.getConnectTimeoutMs()), TimeUnit.MILLISECONDS);

            String setupJson = buildSetupJson(config);
            ws.sendText(setupJson, true)
                .get(Math.max(3000, properties.getConnectTimeoutMs()), TimeUnit.MILLISECONDS);

            SerializedWebSocketSender sender = new SerializedWebSocketSender(
                ws,
                openFlag,
                objectMapper,
                msg -> log.warn("Failed sending payload to Gemini Live: {}", sanitizeUrl(msg))
            );

            return new GeminiLiveSession() {
                @Override
                public void sendAudioChunk(String base64Pcm, String mimeType) {
                    if (!openFlag.get()) {
                        return;
                    }
                    String effectiveMime = StringUtils.hasText(mimeType)
                        ? mimeType
                        : "audio/pcm;rate=" + config.inputSampleRateHz();
                    Map<String, Object> payload = Map.of(
                        "realtimeInput", Map.of(
                            "audio", Map.of(
                                "data", base64Pcm,
                                "mimeType", effectiveMime
                            )
                        )
                    );
                    sender.send(payload);
                }

                @Override
                public void sendAudioStreamEnd() {
                    if (!openFlag.get()) {
                        return;
                    }
                    sender.send(Map.of("realtimeInput", Map.of("audioStreamEnd", true)));
                }

                @Override
                public void sendTextTurn(String text) {
                    if (!openFlag.get()) {
                        return;
                    }
                    Map<String, Object> payload = Map.of(
                        "clientContent", Map.of(
                            "turns", List.of(Map.of(
                                "role", "user",
                                "parts", List.of(Map.of("text", text))
                            )),
                            "turnComplete", true
                        )
                    );
                    sender.send(payload);
                }

                @Override
                public void sendToolResponses(List<GeminiFunctionResponse> responses) {
                    if (!openFlag.get() || responses.isEmpty()) {
                        return;
                    }
                    List<Map<String, Object>> fnResponses = responses.stream()
                        .map(r -> Map.<String, Object>of(
                            "id", r.id(),
                            "name", r.name(),
                            "response", r.response()
                        ))
                        .toList();
                    sender.send(Map.of("toolResponse", Map.of("functionResponses", fnResponses)));
                }

                @Override
                public void sendInterrupt() {
                    if (!openFlag.get()) {
                        return;
                    }
                    sender.send(Map.of("realtimeInput", Map.of("activityStart", Map.of())));
                }

                @Override
                public boolean isOpen() {
                    return openFlag.get();
                }

                @Override
                public void close(String reason) {
                    sender.close(reason);
                }
            };
        } catch (Exception ex) {
            log.warn("Failed to connect to Gemini Live API: {}", sanitizeUrl(ex.getMessage()));
            throw new IllegalStateException("Unable to connect to Gemini Live API: " + sanitizeUrl(ex.getMessage()));
        }
    }

    static List<String> resolveEffectiveModalities(GeminiLiveConfig config) {
        if (config == null || config.responseModalities() == null || config.responseModalities().isEmpty()) {
            return List.of("AUDIO");
        }
        List<String> normalized = config.responseModalities().stream()
            .filter(StringUtils::hasText)
            .map(m -> m.trim().toUpperCase())
            .distinct()
            .toList();
        return normalized.isEmpty() ? List.of("AUDIO") : normalized;
    }

    String buildSetupJson(GeminiLiveConfig config) throws Exception {
        String modelName = config.model().startsWith("models/")
            ? config.model()
            : "models/" + config.model();

        List<String> modalities = resolveEffectiveModalities(config);
        boolean audioMode = modalities.contains("AUDIO");

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("responseModalities", modalities);
        if (audioMode && StringUtils.hasText(config.voiceName())) {
            generationConfig.put("speechConfig", Map.of(
                "voiceConfig", Map.of(
                    "prebuiltVoiceConfig", Map.of("voiceName", config.voiceName())
                )
            ));
        }
        if (StringUtils.hasText(config.thinkingLevel())) {
            generationConfig.put("thinkingConfig", Map.of(
                "thinkingLevel", config.thinkingLevel().trim().toLowerCase()
            ));
        }

        Map<String, Object> setup = new LinkedHashMap<>();
        setup.put("model", modelName);
        setup.put("generationConfig", generationConfig);
        setup.put("systemInstruction", Map.of(
            "parts", List.of(Map.of("text", config.systemInstruction()))
        ));
        setup.put("inputAudioTranscription", Map.of());
        if (audioMode) {
            setup.put("outputAudioTranscription", Map.of());
        }
        if (config.vadSilenceDurationMs() != null && config.vadSilenceDurationMs() > 0) {
            setup.put("realtimeInputConfig", Map.of(
                "automaticActivityDetection", Map.of(
                    "disabled", false,
                    "silenceDurationMs", config.vadSilenceDurationMs()
                )
            ));
        }
        if (config.functionDeclarations() != null && !config.functionDeclarations().isEmpty()) {
            setup.put("tools", List.of(Map.of("functionDeclarations", config.functionDeclarations())));
        }

        return objectMapper.writeValueAsString(Map.of("setup", setup));
    }

    void handleServerJson(String json, GeminiLiveListener listener) {
        handleServerJson(json, true, listener);
    }

    @SuppressWarnings("unchecked")
    void handleServerJson(String json, boolean audioOutputTranscriptMode, GeminiLiveListener listener) {
        try {
            JsonNode root = objectMapper.readTree(json);

            if (root.has("setupComplete")) {
                listener.onSetupComplete();
            }

            if (root.has("usageMetadata")) {
                listener.onUsageMetadata(parseUsageMetadata(root.get("usageMetadata")));
            }

            if (root.has("toolCallCancellation")) {
                JsonNode idsNode = root.get("toolCallCancellation").get("ids");
                List<String> ids = new ArrayList<>();
                if (idsNode != null && idsNode.isArray()) {
                    for (JsonNode n : idsNode) {
                        ids.add(n.asText());
                    }
                }
                if (!ids.isEmpty()) {
                    listener.onToolCallCancellation(ids);
                }
            }

            if (root.has("toolCall")) {
                JsonNode callsNode = root.get("toolCall").get("functionCalls");
                List<GeminiToolCall> calls = new ArrayList<>();
                if (callsNode != null && callsNode.isArray()) {
                    for (JsonNode fc : callsNode) {
                        String id = fc.path("id").asText("");
                        String name = fc.path("name").asText("");
                        Map<String, Object> args = fc.has("args") && fc.get("args").isObject()
                            ? objectMapper.convertValue(fc.get("args"), Map.class)
                            : Map.of();
                        calls.add(new GeminiToolCall(id, name, args));
                    }
                }
                if (!calls.isEmpty()) {
                    listener.onToolCalls(calls);
                }
            }

            if (root.has("serverContent")) {
                JsonNode sc = root.get("serverContent");
                if (sc.path("interrupted").asBoolean(false)) {
                    listener.onInterrupted();
                }

                // Gemini Live streaming transcriptions omit `finished` on interim deltas; default false to avoid word-by-word bubbles.
                JsonNode inTx = sc.get("inputTranscription");
                if (inTx != null && inTx.hasNonNull("text")) {
                    boolean finished = inTx.path("finished").asBoolean(false);
                    listener.onUserTranscript(inTx.get("text").asText(), finished);
                }

                boolean emittedOutputTranscription = false;
                JsonNode outTx = sc.get("outputTranscription");
                if (outTx != null && outTx.hasNonNull("text")) {
                    boolean finished = outTx.path("finished").asBoolean(false);
                    listener.onAssistantTranscript(outTx.get("text").asText(), finished);
                    emittedOutputTranscription = true;
                }

                JsonNode modelTurn = sc.get("modelTurn");
                if (modelTurn != null && modelTurn.has("parts") && modelTurn.get("parts").isArray()) {
                    for (JsonNode part : modelTurn.get("parts")) {
                        if (part.has("inlineData")) {
                            JsonNode inline = part.get("inlineData");
                            String mime = inline.path("mimeType").asText("audio/pcm;rate=24000");
                            String data = inline.path("data").asText("");
                            if (!data.isEmpty()) {
                                listener.onAudioOutput(data, mime);
                            }
                        } else if (part.hasNonNull("text")) {
                            // In AUDIO mode with outputAudioTranscription enabled, Gemini can emit silent planning/instruction
                            // text inside modelTurn.parts without `thought: true`. Never surface that as spoken captions.
                            if (audioOutputTranscriptMode) {
                                if (log.isDebugEnabled()) {
                                    log.debug(
                                        "Suppressed non-caption modelTurn text part in AUDIO mode (thought={}, length={})",
                                        part.path("thought").asBoolean(false),
                                        part.get("text").asText().length()
                                    );
                                }
                            } else if (!emittedOutputTranscription && !part.path("thought").asBoolean(false)) {
                                listener.onAssistantTranscript(part.get("text").asText(), false);
                            }
                        }
                    }
                }

                if (sc.path("turnComplete").asBoolean(false)) {
                    listener.onTurnComplete();
                }
            }
        } catch (Exception ex) {
            log.warn("Error parsing Gemini Live message: {}", ex.getMessage());
            listener.onError("GEMINI_PARSE_ERROR", "Received unexpected response from Gemini Live", true);
        }
    }

    static final class SerializedWebSocketSender {
        private final WebSocket webSocket;
        private final AtomicBoolean openFlag;
        private final ObjectMapper objectMapper;
        private final Consumer<String> errorReporter;
        private final Object lock = new Object();
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);

        SerializedWebSocketSender(
            WebSocket webSocket,
            AtomicBoolean openFlag,
            ObjectMapper objectMapper,
            Consumer<String> errorReporter
        ) {
            this.webSocket = webSocket;
            this.openFlag = openFlag;
            this.objectMapper = objectMapper;
            this.errorReporter = errorReporter;
        }

        CompletableFuture<Void> send(Map<String, Object> payload) {
            if (!openFlag.get()) {
                return CompletableFuture.completedFuture(null);
            }
            final String json;
            try {
                json = objectMapper.writeValueAsString(payload);
            } catch (Exception ex) {
                errorReporter.accept(ex.getMessage());
                return CompletableFuture.completedFuture(null);
            }
            synchronized (lock) {
                if (!openFlag.get()) {
                    return CompletableFuture.completedFuture(null);
                }
                CompletableFuture<Void> next = tail.thenCompose(ignored -> sendSingle(json));
                tail = next;
                return next;
            }
        }

        private CompletableFuture<Void> sendSingle(String json) {
            if (!openFlag.get()) {
                return CompletableFuture.completedFuture(null);
            }
            try {
                CompletableFuture<WebSocket> cf = webSocket.sendText(json, true);
                if (cf == null) {
                    return CompletableFuture.completedFuture(null);
                }
                return cf.thenAccept(ws -> {})
                    .exceptionally(ex -> {
                        if (openFlag.get()) {
                            errorReporter.accept(ex.getMessage());
                        }
                        return null;
                    });
            } catch (Exception ex) {
                if (openFlag.get()) {
                    errorReporter.accept(ex.getMessage());
                }
                return CompletableFuture.completedFuture(null);
            }
        }

        void close(String reason) {
            if (openFlag.compareAndSet(true, false)) {
                try {
                    webSocket.sendClose(WebSocket.NORMAL_CLOSURE, reason != null ? reason : "Session ended");
                } catch (Exception ignored) {
                    webSocket.abort();
                }
            }
        }
    }

    GeminiUsage parseUsageMetadata(JsonNode u) {
        Integer inTokens = u.hasNonNull("promptTokenCount") ? u.get("promptTokenCount").asInt() : null;
        Integer outTokens = null;
        if (u.hasNonNull("responseTokenCount")) {
            outTokens = u.get("responseTokenCount").asInt();
        } else if (u.hasNonNull("candidatesTokenCount")) {
            outTokens = u.get("candidatesTokenCount").asInt();
        }
        Integer thoughtsTokens = u.hasNonNull("thoughtsTokenCount") ? u.get("thoughtsTokenCount").asInt() : null;
        Integer cachedTokens = u.hasNonNull("cachedContentTokenCount") ? u.get("cachedContentTokenCount").asInt() : null;
        Integer toolUseTokens = u.hasNonNull("toolUsePromptTokenCount") ? u.get("toolUsePromptTokenCount").asInt() : null;
        Integer totalTokens = u.hasNonNull("totalTokenCount") ? u.get("totalTokenCount").asInt() : null;

        JsonNode promptDetailsNode = u.get("promptTokensDetails");
        JsonNode responseDetailsNode = u.has("responseTokensDetails")
            ? u.get("responseTokensDetails")
            : u.get("candidatesTokensDetails");

        int[] inModalities = sumModalities(promptDetailsNode);
        int[] outModalities = sumModalities(responseDetailsNode);
        boolean hasPromptDetails = promptDetailsNode != null && promptDetailsNode.isArray() && !promptDetailsNode.isEmpty();
        boolean hasResponseDetails = responseDetailsNode != null && responseDetailsNode.isArray() && !responseDetailsNode.isEmpty();

        Integer textIn = hasPromptDetails ? inModalities[0] : null;
        Integer audioIn = hasPromptDetails ? inModalities[1] : null;
        int otherIn = hasPromptDetails ? inModalities[2] : 0;

        Integer textOut = hasResponseDetails ? outModalities[0] : null;
        Integer audioOut = hasResponseDetails ? outModalities[1] : null;
        int otherOut = hasResponseDetails ? outModalities[2] : 0;

        // Tool-use prompt details if provided separately in toolUsePromptTokensDetails
        JsonNode toolDetailsNode = u.get("toolUsePromptTokensDetails");
        int[] toolModalities = sumModalities(toolDetailsNode);
        boolean hasToolDetails = toolDetailsNode != null && toolDetailsNode.isArray() && !toolDetailsNode.isEmpty();
        if (hasToolDetails && toolModalities[0] > 0) {
            textIn = (textIn != null ? textIn : 0) + toolModalities[0];
        }
        if (hasToolDetails && toolModalities[1] > 0) {
            audioIn = (audioIn != null ? audioIn : 0) + toolModalities[1];
        }

        // Reconcile unclassified tokens without silently discarding residual counts or double-counting thinking/cache subsets.
        int inModalitySum = (textIn != null ? textIn : 0) + (audioIn != null ? audioIn : 0);
        int outModalitySum = (textOut != null ? textOut : 0) + (audioOut != null ? audioOut : 0);
        int effectiveIn = inTokens != null ? inTokens : inModalitySum;
        int effectiveOut = outTokens != null ? outTokens : outModalitySum;
        int thoughtsVal = thoughtsTokens != null ? thoughtsTokens : 0;
        int toolUseVal = toolUseTokens != null ? toolUseTokens : 0;

        // Thinking tokens may already be inside responseTokenCount (and/or responseTokensDetails) OR reported outside responseTokenCount.
        boolean thoughtsOutsideResponse = false;
        if (thoughtsVal > 0 && totalTokens != null) {
            int baseWithoutSeparateToolOrThoughts = effectiveIn + effectiveOut;
            if (totalTokens >= baseWithoutSeparateToolOrThoughts + thoughtsVal) {
                thoughtsOutsideResponse = true;
            }
        }

        // toolUsePromptTokenCount may be outside promptTokenCount if totalTokens >= effectiveIn + effectiveOut + toolUseVal (+ thoughtsOutsideResponse)
        boolean toolUseOutsidePrompt = false;
        if (toolUseVal > 0 && totalTokens != null) {
            int baseline = effectiveIn + effectiveOut + (thoughtsOutsideResponse ? thoughtsVal : 0);
            if (totalTokens >= baseline + toolUseVal) {
                toolUseOutsidePrompt = true;
            }
        }

        int unaccountedInput = (inTokens != null && hasPromptDetails)
            ? Math.max(0, effectiveIn - (inModalities[0] + inModalities[1]))
            : (inTokens != null ? effectiveIn : 0);
        int unaccountedOutput = (outTokens != null && hasResponseDetails)
            ? Math.max(0, effectiveOut - (outModalities[0] + outModalities[1]))
            : (outTokens != null ? effectiveOut : 0);

        // If responseTokenCount omitted but totalTokens > effectiveIn (+ outside counts), treat remainder as unattributed output/residual.
        int missingOutputVsTotal = 0;
        if (totalTokens != null && outTokens == null) {
            int expectedWithoutOut = effectiveIn + (thoughtsOutsideResponse ? thoughtsVal : 0) + (toolUseOutsidePrompt ? toolUseVal : 0);
            missingOutputVsTotal = Math.max(0, totalTokens - expectedWithoutOut);
        }

        // If toolUseTokens sits inside unaccountedInput (not separate in toolUsePromptTokensDetails), do not double-count it as unclassified.
        int explainedByToolUseInPrompt = (!toolUseOutsidePrompt && toolUseVal > 0) ? Math.min(unaccountedInput, toolUseVal) : 0;
        int residualAfterKnown = Math.max(0, unaccountedInput - explainedByToolUseInPrompt)
            + unaccountedOutput
            + otherIn
            + otherOut
            + missingOutputVsTotal;

        if (totalTokens != null) {
            int knownTotal = (textIn != null ? textIn : 0)
                + (audioIn != null ? audioIn : 0)
                + (textOut != null ? textOut : 0)
                + (audioOut != null ? audioOut : 0)
                + (thoughtsOutsideResponse ? thoughtsVal : 0)
                + toolUseVal;
            residualAfterKnown = Math.max(residualAfterKnown, Math.max(0, totalTokens - knownTotal));
        }

        // Strict completeness check:
        // 1. Any non-zero input requires promptTokensDetails.
        // 2. Any non-zero output (or total > input not fully explained by thinking) requires responseTokensDetails.
        // 3. Unclassified residual must be absent/negligible (<= 5% and <= 10 tokens) so cost is never understated.
        boolean inBreakdownOk = (inTokens == null || inTokens == 0) || hasPromptDetails;
        boolean outputOccurred = (outTokens != null && outTokens > 0) || missingOutputVsTotal > 0;
        boolean outBreakdownOk = !outputOccurred || hasResponseDetails;
        int totalReference = totalTokens != null ? totalTokens : (effectiveIn + effectiveOut);
        boolean unclassifiedTooLarge = residualAfterKnown > 10
            && (totalReference <= 0 || ((double) residualAfterKnown / totalReference) > 0.05d);

        boolean breakdownAvailable = (hasPromptDetails || hasResponseDetails)
            && inBreakdownOk
            && outBreakdownOk
            && !unclassifiedTooLarge;

        log.debug(
            "Gemini usageMetadata: prompt={}, response={}, thoughts={}, cached={}, toolUse={}, total={}, textIn={}, audioIn={}, textOut={}, audioOut={}, unclassified={}, complete={}",
            inTokens, outTokens, thoughtsTokens, cachedTokens, toolUseTokens, totalTokens,
            textIn, audioIn, textOut, audioOut, residualAfterKnown, breakdownAvailable
        );

        return new GeminiUsage(
            inTokens,
            outTokens,
            totalTokens,
            textIn,
            audioIn,
            textOut,
            audioOut,
            thoughtsTokens,
            cachedTokens,
            toolUseTokens,
            residualAfterKnown,
            breakdownAvailable
        );
    }

    private int[] sumModalities(JsonNode details) {
        int text = 0;
        int audio = 0;
        int other = 0;
        if (details != null && details.isArray()) {
            for (JsonNode item : details) {
                String modality = item.path("modality").asText("").toUpperCase();
                int count = item.path("tokenCount").asInt(0);
                if ("TEXT".equals(modality)) {
                    text += count;
                } else if ("AUDIO".equals(modality)) {
                    audio += count;
                } else if (count > 0) {
                    other += count;
                }
            }
        }
        return new int[] { text, audio, other };
    }

    private String sanitizeUrl(String message) {
        if (message == null) {
            return "unknown error";
        }
        return message.replaceAll("key=[^&\\s]+", "key=***");
    }
}
