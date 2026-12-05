package com.vyaparvoice.voice;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vyaparvoice.activity.AiTelemetryService;
import com.vyaparvoice.activity.AiActionLogRepository;
import com.vyaparvoice.voice.GeminiLiveClient.GeminiUsage;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class DefaultGeminiLiveClientUsageTest {

    private ObjectMapper objectMapper;
    private DefaultGeminiLiveClient client;
    private AiTelemetryService telemetryService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        VoiceProperties props = new VoiceProperties();
        client = new DefaultGeminiLiveClient(props, objectMapper);
        telemetryService = new AiTelemetryService(Mockito.mock(AiActionLogRepository.class), props);
    }

    @Test
    void parsesGeminiApiResponseTokenCountAndResponseTokensDetailsAccurately() throws Exception {
        String json = """
            {
              "promptTokenCount": 800,
              "responseTokenCount": 300,
              "totalTokenCount": 1100,
              "promptTokensDetails": [
                {"modality": "TEXT", "tokenCount": 500},
                {"modality": "AUDIO", "tokenCount": 300}
              ],
              "responseTokensDetails": [
                {"modality": "TEXT", "tokenCount": 100},
                {"modality": "AUDIO", "tokenCount": 200}
              ]
            }
            """;
        GeminiUsage usage = client.parseUsageMetadata(objectMapper.readTree(json));
        assertThat(usage.promptTokenCount()).isEqualTo(800);
        assertThat(usage.candidatesTokenCount()).isEqualTo(300);
        assertThat(usage.textInputTokens()).isEqualTo(500);
        assertThat(usage.audioInputTokens()).isEqualTo(300);
        assertThat(usage.textOutputTokens()).isEqualTo(100);
        assertThat(usage.audioOutputTokens()).isEqualTo(200);
        assertThat(usage.unclassifiedTokens()).isEqualTo(0);
        assertThat(usage.modalityBreakdownAvailable()).isTrue();

        // (500*0.75 + 300*3.00 + 100*4.50 + 200*12.00) / 1e6 * 85 = 0.3506 INR
        BigDecimal cost = telemetryService.calculateModalityCostInr(
            usage.textInputTokens(),
            usage.audioInputTokens(),
            usage.textOutputTokens(),
            usage.audioOutputTokens(),
            usage.thinkingTokens(),
            usage.toolUsePromptTokens(),
            usage.totalTokenCount()
        );
        assertThat(cost).isEqualByComparingTo("0.3506");
    }

    @Test
    void supportsVertexCandidateFieldsWithoutDoubleCountingWhenBothPresent() throws Exception {
        String vertexOnlyJson = """
            {
              "promptTokenCount": 400,
              "candidatesTokenCount": 150,
              "totalTokenCount": 550,
              "promptTokensDetails": [{"modality": "TEXT", "tokenCount": 400}],
              "candidatesTokensDetails": [{"modality": "AUDIO", "tokenCount": 150}]
            }
            """;
        GeminiUsage vertex = client.parseUsageMetadata(objectMapper.readTree(vertexOnlyJson));
        assertThat(vertex.candidatesTokenCount()).isEqualTo(150);
        assertThat(vertex.audioOutputTokens()).isEqualTo(150);
        assertThat(vertex.modalityBreakdownAvailable()).isTrue();

        String bothPresentJson = """
            {
              "promptTokenCount": 400,
              "responseTokenCount": 150,
              "candidatesTokenCount": 150,
              "totalTokenCount": 550,
              "promptTokensDetails": [{"modality": "TEXT", "tokenCount": 400}],
              "responseTokensDetails": [{"modality": "AUDIO", "tokenCount": 150}],
              "candidatesTokensDetails": [{"modality": "AUDIO", "tokenCount": 150}]
            }
            """;
        GeminiUsage both = client.parseUsageMetadata(objectMapper.readTree(bothPresentJson));
        assertThat(both.candidatesTokenCount()).isEqualTo(150);
        assertThat(both.audioOutputTokens()).isEqualTo(150);
        assertThat(both.unclassifiedTokens()).isEqualTo(0);
    }

    @Test
    void marksMissingOutputDetailsAsIncompleteRatherThanReportingZeroOutputCost() throws Exception {
        String missingOutputDetailsJson = """
            {
              "promptTokenCount": 5433,
              "totalTokenCount": 5696,
              "promptTokensDetails": [
                {"modality": "TEXT", "tokenCount": 2405},
                {"modality": "AUDIO", "tokenCount": 1808}
              ]
            }
            """;
        GeminiUsage usage = client.parseUsageMetadata(objectMapper.readTree(missingOutputDetailsJson));
        assertThat(usage.promptTokenCount()).isEqualTo(5433);
        assertThat(usage.candidatesTokenCount()).isNull();
        assertThat(usage.unclassifiedTokens()).isEqualTo(1483);
        assertThat(usage.modalityBreakdownAvailable()).isFalse();
    }

    @Test
    void handlesThinkingTokensWithoutDoubleCountingAndAccountsForToolUseAndCache() throws Exception {
        // Case A: thoughtsTokenCount outside responseTokenCount (total = 800 + 300 + 50 = 1150)
        String outsideJson = """
            {
              "promptTokenCount": 800,
              "responseTokenCount": 300,
              "thoughtsTokenCount": 50,
              "cachedContentTokenCount": 200,
              "toolUsePromptTokenCount": 100,
              "totalTokenCount": 1250,
              "promptTokensDetails": [
                {"modality": "TEXT", "tokenCount": 500},
                {"modality": "AUDIO", "tokenCount": 300}
              ],
              "responseTokensDetails": [
                {"modality": "TEXT", "tokenCount": 100},
                {"modality": "AUDIO", "tokenCount": 200}
              ]
            }
            """;
        GeminiUsage outside = client.parseUsageMetadata(objectMapper.readTree(outsideJson));
        assertThat(outside.thinkingTokens()).isEqualTo(50);
        assertThat(outside.cachedTokens()).isEqualTo(200);
        assertThat(outside.toolUsePromptTokens()).isEqualTo(100);
        assertThat(outside.unclassifiedTokens()).isEqualTo(0);
        assertThat(outside.modalityBreakdownAvailable()).isTrue();

        // Cost: textIn=(500+100)*0.75 + audioIn=300*3.00 + textOut=(100+50)*4.50 + audioOut=200*12.00
        // = (450 + 900 + 675 + 2400) / 1e6 * 85 = 0.3761 INR
        BigDecimal outsideCost = telemetryService.calculateModalityCostInr(
            outside.textInputTokens(),
            outside.audioInputTokens(),
            outside.textOutputTokens(),
            outside.audioOutputTokens(),
            outside.thinkingTokens(),
            outside.toolUsePromptTokens(),
            outside.totalTokenCount()
        );
        assertThat(outsideCost).isEqualByComparingTo("0.3761");

        // Case B: thoughtsTokenCount ALREADY included in textOutputTokens (total = 800 + 350 = 1150)
        String insideJson = """
            {
              "promptTokenCount": 800,
              "responseTokenCount": 350,
              "thoughtsTokenCount": 50,
              "totalTokenCount": 1150,
              "promptTokensDetails": [
                {"modality": "TEXT", "tokenCount": 500},
                {"modality": "AUDIO", "tokenCount": 300}
              ],
              "responseTokensDetails": [
                {"modality": "TEXT", "tokenCount": 150},
                {"modality": "AUDIO", "tokenCount": 200}
              ]
            }
            """;
        GeminiUsage inside = client.parseUsageMetadata(objectMapper.readTree(insideJson));
        // Headroom above known modalities (500+300+150+200 = 1150) is 0, so thinking is NOT added a second time
        BigDecimal insideCost = telemetryService.calculateModalityCostInr(
            inside.textInputTokens(),
            inside.audioInputTokens(),
            inside.textOutputTokens(),
            inside.audioOutputTokens(),
            inside.thinkingTokens(),
            inside.toolUsePromptTokens(),
            inside.totalTokenCount()
        );
        assertThat(insideCost).isEqualByComparingTo("0.3698");
    }

    @Test
    void computesExpectedLowerAndUpperCostRangeForIncompleteRealSessionAndAggregatesIntervalsSafely() {
        // Real observed incomplete session: input=21818, output=853, total=22671, USD/INR=85
        // Lower: (21818*0.75 + 853*4.50)/1e6 * 85 = 1.7172 (~₹1.72)
        // Upper: (21818*3.00 + 853*12.00)/1e6 * 85 = 6.4337 (~₹6.43)
        AiTelemetryService.CostEstimate rangeEst = telemetryService.estimateSessionCost(
            21818, 853, 22671,
            null, null, null, null,
            null, null,
            true, false
        );
        assertThat(rangeEst.available()).isTrue();
        assertThat(rangeEst.estimateType()).isEqualTo("RANGE");
        assertThat(rangeEst.exactCostInr()).isNull();
        assertThat(rangeEst.lowerCostInr()).isEqualByComparingTo("1.7172");
        assertThat(rangeEst.upperCostInr()).isEqualByComparingTo("6.4337");

        // Missing aggregate usage remains UNAVAILABLE (never ₹0)
        AiTelemetryService.CostEstimate missing = telemetryService.estimateSessionCost(
            null, null, null,
            null, null, null, null,
            null, null,
            false, false
        );
        assertThat(missing.available()).isFalse();
        assertThat(missing.estimateType()).isEqualTo("UNAVAILABLE");
        assertThat(missing.exactCostInr()).isNull();
        assertThat(missing.lowerCostInr()).isNull();
        assertThat(missing.upperCostInr()).isNull();

        // Null modality counts must NOT be silently treated as 0 for exact billing even if modalityBreakdownAvailable were set
        AiTelemetryService.CostEstimate nullModalitiesFallback = telemetryService.estimateSessionCost(
            21818, 853, 22671,
            null, null, null, null,
            null, null,
            true, true
        );
        assertThat(nullModalitiesFallback.estimateType()).isEqualTo("RANGE");
        assertThat(nullModalitiesFallback.exactCostInr()).isNull();
    }
}
