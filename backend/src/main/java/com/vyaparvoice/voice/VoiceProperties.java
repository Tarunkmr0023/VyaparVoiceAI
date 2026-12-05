package com.vyaparvoice.voice;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vyaparvoice.gemini")
public class VoiceProperties {

    private String apiKey = "";
    private String liveWsUrl =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    private String model = "gemini-3.1-flash-live-preview";
    private String voiceName = "Puck";
    private String thinkingLevel = "minimal";
    private Integer vadSilenceDurationMs = 800;
    private String billingTier = "STANDARD_PAID";
    private int connectTimeoutMs = 10000;
    private long sessionTimeoutMs = 120000;
    private int inputSampleRateHz = 16000;
    private int outputSampleRateHz = 24000;
    private Pricing pricing = new Pricing();

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getLiveWsUrl() {
        return liveWsUrl;
    }

    public void setLiveWsUrl(String liveWsUrl) {
        this.liveWsUrl = liveWsUrl;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getVoiceName() {
        return voiceName;
    }

    public void setVoiceName(String voiceName) {
        this.voiceName = voiceName;
    }

    public String getThinkingLevel() {
        return thinkingLevel;
    }

    public void setThinkingLevel(String thinkingLevel) {
        this.thinkingLevel = thinkingLevel;
    }

    public Integer getVadSilenceDurationMs() {
        return vadSilenceDurationMs;
    }

    public void setVadSilenceDurationMs(Integer vadSilenceDurationMs) {
        this.vadSilenceDurationMs = vadSilenceDurationMs;
    }

    public String getBillingTier() {
        return billingTier;
    }

    public void setBillingTier(String billingTier) {
        this.billingTier = billingTier;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public long getSessionTimeoutMs() {
        return sessionTimeoutMs;
    }

    public void setSessionTimeoutMs(long sessionTimeoutMs) {
        this.sessionTimeoutMs = sessionTimeoutMs;
    }

    public int getInputSampleRateHz() {
        return inputSampleRateHz;
    }

    public void setInputSampleRateHz(int inputSampleRateHz) {
        this.inputSampleRateHz = inputSampleRateHz;
    }

    public int getOutputSampleRateHz() {
        return outputSampleRateHz;
    }

    public void setOutputSampleRateHz(int outputSampleRateHz) {
        this.outputSampleRateHz = outputSampleRateHz;
    }

    public Pricing getPricing() {
        return pricing;
    }

    public void setPricing(Pricing pricing) {
        this.pricing = pricing;
    }

    public static class Pricing {
        // Official gemini-3.1-flash-live-preview rates (USD per 1M tokens)
        private BigDecimal textInputUsdPer1mTokens = new BigDecimal("0.75");
        private BigDecimal audioInputUsdPer1mTokens = new BigDecimal("3.00");
        private BigDecimal textOutputUsdPer1mTokens = new BigDecimal("4.50");
        private BigDecimal audioOutputUsdPer1mTokens = new BigDecimal("12.00");
        // Configurable FX assumption (INR per 1 USD)
        private BigDecimal usdToInr = new BigDecimal("85.00");

        public BigDecimal getTextInputUsdPer1mTokens() {
            return textInputUsdPer1mTokens;
        }

        public void setTextInputUsdPer1mTokens(BigDecimal textInputUsdPer1mTokens) {
            this.textInputUsdPer1mTokens = textInputUsdPer1mTokens;
        }

        public BigDecimal getAudioInputUsdPer1mTokens() {
            return audioInputUsdPer1mTokens;
        }

        public void setAudioInputUsdPer1mTokens(BigDecimal audioInputUsdPer1mTokens) {
            this.audioInputUsdPer1mTokens = audioInputUsdPer1mTokens;
        }

        public BigDecimal getTextOutputUsdPer1mTokens() {
            return textOutputUsdPer1mTokens;
        }

        public void setTextOutputUsdPer1mTokens(BigDecimal textOutputUsdPer1mTokens) {
            this.textOutputUsdPer1mTokens = textOutputUsdPer1mTokens;
        }

        public BigDecimal getAudioOutputUsdPer1mTokens() {
            return audioOutputUsdPer1mTokens;
        }

        public void setAudioOutputUsdPer1mTokens(BigDecimal audioOutputUsdPer1mTokens) {
            this.audioOutputUsdPer1mTokens = audioOutputUsdPer1mTokens;
        }

        public BigDecimal getUsdToInr() {
            return usdToInr;
        }

        public void setUsdToInr(BigDecimal usdToInr) {
            this.usdToInr = usdToInr;
        }
    }
}
