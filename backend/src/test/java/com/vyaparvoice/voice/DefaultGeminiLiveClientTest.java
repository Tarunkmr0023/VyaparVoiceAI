package com.vyaparvoice.voice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.voice.DefaultGeminiLiveClient.SerializedWebSocketSender;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveConfig;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiLiveListener;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiToolCall;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiUsage;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DefaultGeminiLiveClientTest {

    private ObjectMapper objectMapper;
    private DefaultGeminiLiveClient client;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        VoiceProperties props = new VoiceProperties();
        client = new DefaultGeminiLiveClient(props, objectMapper);
    }

    @Test
    void audioModeForwardsOutputTranscriptionButSuppressesArbitraryModelTurnTextIncludingNonThoughtParts() {
        List<String> captions = new CopyOnWriteArrayList<>();
        List<String> audioChunks = new CopyOnWriteArrayList<>();
        List<GeminiToolCall> toolCalls = new CopyOnWriteArrayList<>();
        GeminiLiveListener listener = recordingListener(captions, audioChunks, toolCalls);

        String leakedPlanAndSpokenAudioJson = """
            {
              "serverContent": {
                "outputTranscription": {
                  "text": "Sirf store ke kaam ke liye bol sakte hain.",
                  "finished": true
                },
                "modelTurn": {
                  "parts": [
                    {
                      "thought": true,
                      "text": "Thinking Process: evaluate constraints..."
                    },
                    {
                      "text": "Politely decline requests beyond store ops; voice commands can't automatically find low stock items for an order."
                    },
                    {
                      "inlineData": {
                        "mimeType": "audio/pcm;rate=24000",
                        "data": "AAECAw=="
                      }
                    }
                  ]
                }
              },
              "toolCall": {
                "functionCalls": [
                  {
                    "id": "call-1",
                    "name": "search_products",
                    "args": { "query": "Maggi" }
                  }
                ]
              }
            }
            """;

        client.handleServerJson(leakedPlanAndSpokenAudioJson, true, listener);

        assertThat(captions).containsExactly("Sirf store ke kaam ke liye bol sakte hain.");
        assertThat(captions).noneMatch(s -> s.contains("Politely decline") || s.contains("Thinking Process"));
        assertThat(audioChunks).containsExactly("AAECAw==");
        assertThat(toolCalls).hasSize(1);
        assertThat(toolCalls.get(0).name()).isEqualTo("search_products");
    }

    @Test
    void textOnlyFallbackModeForwardsNonThoughtTextWithoutSpeechOrOutputAudioTranscription() throws Exception {
        GeminiLiveConfig textConfig = new GeminiLiveConfig(
            "gemini-3.1-flash-live-preview",
            "System prompt",
            "Puck",
            16000,
            "minimal",
            800,
            List.of(),
            List.of("TEXT")
        );
        JsonNode setupRoot = objectMapper.readTree(client.buildSetupJson(textConfig)).get("setup");
        assertThat(setupRoot.get("generationConfig").get("responseModalities").get(0).asText()).isEqualTo("TEXT");
        assertThat(setupRoot.has("outputAudioTranscription")).isFalse();
        assertThat(setupRoot.get("generationConfig").has("speechConfig")).isFalse();

        List<String> captions = new CopyOnWriteArrayList<>();
        GeminiLiveListener listener = recordingListener(captions, new CopyOnWriteArrayList<>(), new CopyOnWriteArrayList<>());

        String textTurnJson = """
            {
              "serverContent": {
                "modelTurn": {
                  "parts": [
                    { "thought": true, "text": "Internal thought" },
                    { "text": "Namaste! Kaunsi item chahiye?" }
                  ]
                }
              }
            }
            """;

        client.handleServerJson(textTurnJson, false, listener);
        assertThat(captions).containsExactly("Namaste! Kaunsi item chahiye?");
    }

    @Test
    void serializedWebSocketSenderSerializesConcurrentSendsPreservesOrderAndStopsOnClose() throws Exception {
        AtomicBoolean openFlag = new AtomicBoolean(true);
        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger maxOverlap = new AtomicInteger(0);
        List<String> sentPayloads = new CopyOnWriteArrayList<>();
        List<String> reportedErrors = new CopyOnWriteArrayList<>();

        WebSocket fakeWs = new FakeAsyncWebSocket(inFlight, maxOverlap, sentPayloads);
        SerializedWebSocketSender sender = new SerializedWebSocketSender(fakeWs, openFlag, objectMapper, reportedErrors::add);

        int count = 20;
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<CompletableFuture<CompletableFuture<Void>>> callers = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                final int idx = i;
                callers.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        startGate.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    return sender.send(Map.of("seq", idx));
                }, pool));
            }
            startGate.countDown();
            for (CompletableFuture<CompletableFuture<Void>> caller : callers) {
                futures.add(caller.get(5, TimeUnit.SECONDS));
            }
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(maxOverlap.get()).isEqualTo(1);
        assertThat(sentPayloads).hasSize(count);
        assertThat(reportedErrors).isEmpty();

        // Closing immediately stops any further or queued sends without throwing
        sender.close("Session closed");
        assertThat(openFlag.get()).isFalse();
        sender.send(Map.of("seq", 999)).get(1, TimeUnit.SECONDS);
        assertThat(sentPayloads).hasSize(count);
    }

    @Test
    void closedWebSocketDoesNotEmitSendsEvenOnMockedSession() throws Exception {
        WebSocket mockWs = mock(WebSocket.class);
        AtomicBoolean openFlag = new AtomicBoolean(false);
        SerializedWebSocketSender sender = new SerializedWebSocketSender(mockWs, openFlag, objectMapper, err -> {});
        sender.send(Map.of("realtimeInput", Map.of("audioStreamEnd", true))).get(1, TimeUnit.SECONDS);
        verify(mockWs, never()).sendText(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    private GeminiLiveListener recordingListener(
        List<String> captions,
        List<String> audioChunks,
        List<GeminiToolCall> toolCalls
    ) {
        return new GeminiLiveListener() {
            @Override
            public void onSetupComplete() {}

            @Override
            public void onAudioOutput(String base64Pcm, String mimeType) {
                audioChunks.add(base64Pcm);
            }

            @Override
            public void onUserTranscript(String text, boolean isFinal) {}

            @Override
            public void onAssistantTranscript(String text, boolean isFinal) {
                captions.add(text);
            }

            @Override
            public void onToolCalls(List<GeminiToolCall> calls) {
                toolCalls.addAll(calls);
            }

            @Override
            public void onToolCallCancellation(List<String> cancelledCallIds) {}

            @Override
            public void onInterrupted() {}

            @Override
            public void onTurnComplete() {}

            @Override
            public void onUsageMetadata(GeminiUsage usage) {}

            @Override
            public void onError(String code, String message, boolean recoverable) {}

            @Override
            public void onClosed(String reason) {}
        };
    }

    private static final class FakeAsyncWebSocket implements WebSocket {
        private final AtomicInteger inFlight;
        private final AtomicInteger maxOverlap;
        private final List<String> sentPayloads;

        private FakeAsyncWebSocket(
            AtomicInteger inFlight,
            AtomicInteger maxOverlap,
            List<String> sentPayloads
        ) {
            this.inFlight = inFlight;
            this.maxOverlap = maxOverlap;
            this.sentPayloads = sentPayloads;
        }

        @Override
        public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            int current = inFlight.incrementAndGet();
            maxOverlap.accumulateAndGet(current, Math::max);
            if (current > 1) {
                inFlight.decrementAndGet();
                return CompletableFuture.failedFuture(new IllegalStateException("Send pending"));
            }
            sentPayloads.add(data.toString());
            return CompletableFuture.supplyAsync(() -> {
                try {
                    Thread.sleep(3);
                } catch (InterruptedException ignored) {
                }
                inFlight.decrementAndGet();
                return this;
            });
        }

        @Override
        public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPing(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendPong(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public void request(long n) {}

        @Override
        public String getSubprotocol() {
            return "";
        }

        @Override
        public boolean isOutputClosed() {
            return false;
        }

        @Override
        public boolean isInputClosed() {
            return false;
        }

        @Override
        public void abort() {}
    }
}
