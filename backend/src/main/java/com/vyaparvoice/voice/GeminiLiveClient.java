package com.vyaparvoice.voice;

import java.util.List;
import java.util.Map;

public interface GeminiLiveClient {

    GeminiLiveSession connect(GeminiLiveConfig config, GeminiLiveListener listener);

    record GeminiLiveConfig(
        String model,
        String systemInstruction,
        String voiceName,
        int inputSampleRateHz,
        String thinkingLevel,
        Integer vadSilenceDurationMs,
        List<Map<String, Object>> functionDeclarations,
        List<String> responseModalities
    ) {
        public GeminiLiveConfig(
            String model,
            String systemInstruction,
            String voiceName,
            int inputSampleRateHz,
            String thinkingLevel,
            Integer vadSilenceDurationMs,
            List<Map<String, Object>> functionDeclarations
        ) {
            this(
                model,
                systemInstruction,
                voiceName,
                inputSampleRateHz,
                thinkingLevel,
                vadSilenceDurationMs,
                functionDeclarations,
                List.of("AUDIO")
            );
        }
    }

    record GeminiToolCall(String id, String name, Map<String, Object> args) {
    }

    record GeminiFunctionResponse(String id, String name, Map<String, Object> response) {
    }

    record GeminiUsage(
        Integer promptTokenCount,
        Integer candidatesTokenCount,
        Integer totalTokenCount,
        Integer textInputTokens,
        Integer audioInputTokens,
        Integer textOutputTokens,
        Integer audioOutputTokens,
        Integer thinkingTokens,
        Integer cachedTokens,
        Integer toolUsePromptTokens,
        Integer unclassifiedTokens,
        boolean modalityBreakdownAvailable
    ) {
        public static GeminiUsage ofModalities(
            Integer promptTokenCount,
            Integer candidatesTokenCount,
            Integer totalTokenCount,
            Integer textInputTokens,
            Integer audioInputTokens,
            Integer textOutputTokens,
            Integer audioOutputTokens
        ) {
            return new GeminiUsage(
                promptTokenCount,
                candidatesTokenCount,
                totalTokenCount,
                textInputTokens,
                audioInputTokens,
                textOutputTokens,
                audioOutputTokens,
                0,
                0,
                0,
                0,
                true
            );
        }

        public static GeminiUsage aggregateOnly(
            Integer promptTokenCount,
            Integer candidatesTokenCount,
            Integer totalTokenCount
        ) {
            return new GeminiUsage(
                promptTokenCount,
                candidatesTokenCount,
                totalTokenCount,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false
            );
        }
    }

    interface GeminiLiveSession {
        void sendAudioChunk(String base64Pcm, String mimeType);

        void sendAudioStreamEnd();

        void sendTextTurn(String text);

        void sendToolResponses(List<GeminiFunctionResponse> responses);

        void sendInterrupt();

        boolean isOpen();

        void close(String reason);
    }

    interface GeminiLiveListener {
        void onSetupComplete();

        void onAudioOutput(String base64Pcm, String mimeType);

        void onUserTranscript(String text, boolean isFinal);

        void onAssistantTranscript(String text, boolean isFinal);

        void onToolCalls(List<GeminiToolCall> calls);

        void onToolCallCancellation(List<String> cancelledCallIds);

        void onInterrupted();

        void onTurnComplete();

        void onUsageMetadata(GeminiUsage usage);

        void onError(String code, String message, boolean recoverable);

        void onClosed(String reason);
    }
}
