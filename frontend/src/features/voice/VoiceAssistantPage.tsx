import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useStore } from '../../app/StoreContext';
import { ErrorBanner, LoadingCard } from '../../components/StateBanner';
import { StatusBadge } from '../../components/StatusBadge';
import { useSupportedLanguages } from '../../hooks/useSupportedLanguages';
import { getErrorMessage } from '../../services/apiClient';
import {
  MicrophoneCapture,
  MicrophoneError,
  PcmAudioPlayer,
} from '../../services/voiceAudio';
import { VoiceSocketClient } from '../../services/voiceSocket';
import { authApi, voiceApi } from '../../services/vyaparApi';
import type {
  ProductResponse,
  ProposedTransaction,
  VoiceServerEvent,
  VoiceStatusResponse,
} from '../../types/api';
import { formatInr, languageDisplayLabel } from '../../utils/format';
import { mergeAssistantTranscriptDelta } from './transcriptUtils';

type VoicePipelineState = 'disconnected' | 'connecting' | 'listening' | 'thinking' | 'speaking' | 'interrupted';

type ProcessingBannerState =
  | 'LISTENING'
  | 'PROCESSING'
  | 'TOOL_RUNNING'
  | 'TOOL_COMPLETED'
  | 'SPEAKING'
  | 'WAITING_FOR_CONFIRMATION'
  | 'ERROR';

interface ProcessingStatusInfo {
  state: ProcessingBannerState;
  message: string;
  toolName?: string;
  latencyMs?: number;
  startedAtMs: number;
}

const TOOL_STATUS_LABELS: Record<string, string> = {
  search_products: 'Matching products dhoond raha hoon...',
  get_product_stock: 'Product ka stock check kar raha hoon...',
  get_low_stock_products: 'Low-stock items check kar raha hoon...',
  get_out_of_stock_products: 'Out-of-stock items check kar raha hoon...',
  search_customers: 'Customer details dhoond raha hoon...',
  get_customer_balance: 'Customer ka udhaar balance check kar raha hoon...',
  get_customer_ledger: 'Customer ki payment history check kar raha hoon...',
  search_suppliers: 'Supplier details check kar raha hoon...',
  list_recent_sales: 'Recent bills check kar raha hoon...',
  get_sales_summary: 'Sales summary nikal raha hoon...',
  list_pending_approvals: 'Pending approvals check kar raha hoon...',
  prepare_transaction_draft: 'Transaction details taiyar kar raha hoon...',
  cancel_transaction_draft: 'Draft cancel kar raha hoon...',
};

function friendlyToolMessage(toolName?: string, fallback?: string): string {
  if (toolName && TOOL_STATUS_LABELS[toolName]) {
    return TOOL_STATUS_LABELS[toolName];
  }
  return fallback || 'Store record check kar raha hoon...';
}

interface TranscriptItem {
  id: string;
  role: 'user' | 'assistant' | 'tool';
  text: string;
  isFinal: boolean;
  toolName?: string;
  status?: string;
  latencyMs?: number;
}

export interface ClarificationPromptState {
  draftId: string;
  query: string;
  requestedQuantity: number;
  matches: ProductResponse[];
}

export function VoiceAssistantPage() {
  const navigate = useNavigate();
  const { store } = useStore();
  const { languages, normalizeSupportedCode } = useSupportedLanguages();

  const [statusLoading, setStatusLoading] = useState(true);
  const [voiceStatus, setVoiceStatus] = useState<VoiceStatusResponse | null>(null);
  const [language, setLanguage] = useState<string>(store?.preferredLanguage || 'hinglish');
  const [pipelineState, setPipelineState] = useState<VoicePipelineState>('disconnected');
  const [micActive, setMicActive] = useState(false);
  const [silenceGated, setSilenceGated] = useState(false);
  const [micLevel, setMicLevel] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [textInput, setTextInput] = useState('');
  const [transcripts, setTranscripts] = useState<TranscriptItem[]>([]);
  const [clarification, setClarification] = useState<ClarificationPromptState | null>(null);
  const [stagedProposal, setStagedProposal] = useState<ProposedTransaction | null>(null);
  const [selectingVariantId, setSelectingVariantId] = useState<string | null>(null);
  const [processingStatus, setProcessingStatus] = useState<ProcessingStatusInfo | null>(null);
  const [elapsedMs, setElapsedMs] = useState(0);
  const [sessionTelemetry, setSessionTelemetry] = useState<{
    usageAvailable: boolean;
    modalityBreakdownAvailable: boolean;
    costEstimateAvailable?: boolean;
    costEstimateType?: string;
    totalTokens?: number | null;
    inputTokens?: number | null;
    outputTokens?: number | null;
    textInputTokens?: number | null;
    audioInputTokens?: number | null;
    textOutputTokens?: number | null;
    audioOutputTokens?: number | null;
    estimatedCostInr?: number | null;
    estimatedCostLowerInr?: number | null;
    estimatedCostUpperInr?: number | null;
    firstResponseLatencyMs?: number | null;
    sessionDurationMs?: number | null;
  } | null>(null);

  const socketRef = useRef<VoiceSocketClient | null>(null);
  const micRef = useRef<MicrophoneCapture | null>(null);
  const playerRef = useRef<PcmAudioPlayer | null>(null);
  const mountedRef = useRef(true);
  const bargeInFramesRef = useRef(0);
  const transcriptsEndRef = useRef<HTMLDivElement | null>(null);
  const micActiveRef = useRef(false);
  const userSpeakingRef = useRef(false);
  const processingStartedAtRef = useRef<number | null>(null);

  useEffect(() => {
    if (store?.preferredLanguage) {
      setLanguage(store.preferredLanguage);
    }
  }, [store?.preferredLanguage]);

  const recoverPendingDrafts = useCallback(async () => {
    try {
      const pending = await voiceApi.listPendingDrafts();
      if (!mountedRef.current || !Array.isArray(pending) || pending.length === 0) {
        return;
      }
      const latest = pending[0];
      const status = (latest.status || '').toUpperCase();
      if (status === 'NEEDS_CLARIFICATION' && Array.isArray(latest.clarificationOptions) && latest.clarificationOptions.length > 0) {
        setStagedProposal(null);
        setClarification({
          draftId: latest.id,
          query: typeof latest.structuredPayload?.query === 'string' ? latest.structuredPayload.query : '',
          requestedQuantity:
            typeof latest.structuredPayload?.requestedQuantity === 'number'
              ? latest.structuredPayload.requestedQuantity
              : 1,
          matches: latest.clarificationOptions,
        });
        setProcessingStatus((prev) =>
          prev?.state === 'PROCESSING' || prev?.state === 'TOOL_RUNNING'
            ? prev
            : {
                state: 'WAITING_FOR_CONFIRMATION',
                message: 'Aapki confirmation ka intezaar hai...',
                startedAtMs: Date.now(),
              }
        );
      } else if (status === 'READY' && latest.structuredPayload && typeof latest.structuredPayload.kind === 'string') {
        const reconstructed = {
          ...(latest.structuredPayload as unknown as ProposedTransaction),
          draftId: latest.id,
        };
        setClarification(null);
        setStagedProposal(reconstructed);
        setProcessingStatus((prev) =>
          prev?.state === 'PROCESSING' || prev?.state === 'TOOL_RUNNING'
            ? prev
            : {
                state: 'WAITING_FOR_CONFIRMATION',
                message: 'Aapki confirmation ka intezaar hai...',
                startedAtMs: Date.now(),
              }
        );
      }
    } catch {
      // Secondary pending draft recovery never blocks live voice screen
    }
  }, []);

  const loadVoiceStatus = useCallback(async () => {
    setStatusLoading(true);
    try {
      const status = await voiceApi.getStatus();
      if (mountedRef.current) {
        setVoiceStatus(status);
      }
    } catch (err) {
      if (mountedRef.current) {
        setError(getErrorMessage(err));
      }
    } finally {
      if (mountedRef.current) {
        setStatusLoading(false);
      }
    }
  }, []);

  useEffect(() => {
    mountedRef.current = true;
    void loadVoiceStatus();
    void recoverPendingDrafts();

    return () => {
      mountedRef.current = false;
      micActiveRef.current = false;
      userSpeakingRef.current = false;
      processingStartedAtRef.current = null;
      micRef.current?.stop();
      micRef.current = null;
      playerRef.current?.close();
      playerRef.current = null;
      socketRef.current?.disconnect();
      socketRef.current = null;
    };
  }, [loadVoiceStatus, recoverPendingDrafts]);

  useEffect(() => {
    if (transcriptsEndRef.current && typeof transcriptsEndRef.current.scrollIntoView === 'function') {
      transcriptsEndRef.current.scrollIntoView({ behavior: 'smooth', block: 'end' });
    }
  }, [transcripts.length, clarification, stagedProposal]);

  // Updates displayed elapsed processing time cleanly without simulating or advancing backend state
  useEffect(() => {
    const active =
      processingStatus?.state === 'PROCESSING' || processingStatus?.state === 'TOOL_RUNNING';
    if (!active) {
      setElapsedMs(0);
      return;
    }
    const startedAt = processingStatus.startedAtMs;
    setElapsedMs(Math.max(0, Date.now() - startedAt));
    const timer = window.setInterval(() => {
      setElapsedMs(Math.max(0, Date.now() - startedAt));
    }, 250);
    return () => window.clearInterval(timer);
  }, [processingStatus?.state, processingStatus?.startedAtMs]);

  const upsertTranscript = useCallback(
    (role: 'user' | 'assistant', text: string, isFinal: boolean) => {
      setTranscripts((prev) => {
        // Mark any trailing unfinalized message of the opposite role as final on speaker transition
        const normalized = prev.map((item, idx) =>
          idx === prev.length - 1 && item.role !== role && !item.isFinal
            ? { ...item, text: item.text.trim(), isFinal: true }
            : item
        );

        const last = normalized[normalized.length - 1];
        if (role === 'assistant') {
          if (last && last.role === 'assistant' && !last.isFinal) {
            const copy = [...normalized];
            copy[copy.length - 1] = {
              ...last,
              text: mergeAssistantTranscriptDelta(last.text, text, isFinal),
              isFinal,
            };
            return copy;
          }
          const initial = mergeAssistantTranscriptDelta('', text, isFinal);
          if (!initial) {
            return normalized;
          }
          return [
            ...normalized,
            {
              id: `assistant-${Date.now()}-${normalized.length}`,
              role: 'assistant',
              text: initial,
              isFinal,
            },
          ];
        }

        // Preserve existing coherent user transcript behavior
        const trimmed = text.trim();
        if (!trimmed) {
          if (isFinal && last && last.role === 'user' && !last.isFinal) {
            const copy = [...normalized];
            copy[copy.length - 1] = { ...last, isFinal: true };
            return copy;
          }
          return normalized;
        }
        if (last && last.role === 'user' && !last.isFinal) {
          let merged = trimmed;
          if (!trimmed.startsWith(last.text)) {
            const needsSpace =
              !/\s$/.test(last.text) && !/^\s/.test(text) && !/^[,.\?!]/.test(trimmed);
            merged = last.text.endsWith(trimmed)
              ? last.text
              : `${last.text}${needsSpace ? ' ' : ''}${trimmed}`;
          }
          const copy = [...normalized];
          copy[copy.length - 1] = { ...last, text: merged, isFinal };
          return copy;
        }
        return [
          ...normalized,
          {
            id: `user-${Date.now()}-${normalized.length}`,
            role: 'user',
            text: trimmed,
            isFinal,
          },
        ];
      });
    },
    []
  );

  const handleServerEvent = useCallback(
    (event: VoiceServerEvent) => {
      if (!mountedRef.current) {
        return;
      }
      switch (event.type) {
        case 'session_started':
          setClarification(null);
          setStagedProposal(null);
          processingStartedAtRef.current = Date.now();
          setProcessingStatus(null);
          setPipelineState('connecting');
          break;
        case 'session_ready':
          setError(null);
          processingStartedAtRef.current = null;
          setProcessingStatus({
            state: 'LISTENING',
            message: 'Sunne ke liye taiyar hoon...',
            startedAtMs: Date.now(),
          });
          setPipelineState('listening');
          void recoverPendingDrafts();
          break;
        case 'user_transcript':
          if (event.text) {
            upsertTranscript('user', event.text, Boolean(event.isFinal));
            if (event.isFinal) {
              userSpeakingRef.current = false;
            } else if (micActiveRef.current) {
              userSpeakingRef.current = true;
              setPipelineState('listening');
            }
          }
          break;
        case 'assistant_transcript':
          upsertTranscript('assistant', event.text ?? '', Boolean(event.isFinal));
          if (event.isFinal) {
            setPipelineState('listening');
          }
          break;
        case 'audio_output':
          if (event.data) {
            if (!playerRef.current) {
              playerRef.current = new PcmAudioPlayer((playing) => {
                if (!mountedRef.current) return;
                if (!playing) {
                  setPipelineState((curr) => (curr === 'speaking' ? 'listening' : curr));
                }
              });
            }
            userSpeakingRef.current = false;
            processingStartedAtRef.current = null;
            setPipelineState('speaking');
            playerRef.current.enqueuePcm16(
              event.data,
              event.sampleRate || voiceStatus?.outputSampleRateHz || 24000
            );
          }
          break;
        case 'processing_status': {
          const nextState = (event.status as ProcessingBannerState) || 'PROCESSING';
          // Never drop out of Listening into Thinking while the shopkeeper is actively speaking
          if (nextState === 'PROCESSING' && userSpeakingRef.current) {
            break;
          }
          if (nextState === 'PROCESSING' || nextState === 'TOOL_RUNNING') {
            if (!processingStartedAtRef.current) {
              processingStartedAtRef.current = Date.now();
            }
          } else if (nextState !== 'TOOL_COMPLETED') {
            processingStartedAtRef.current = null;
          }
          const msg =
            nextState === 'TOOL_RUNNING'
              ? friendlyToolMessage(event.toolName, event.message || event.summary)
              : event.message || event.summary || 'Processing request...';
          setProcessingStatus({
            state: nextState,
            message: msg,
            toolName: event.toolName,
            latencyMs: event.latencyMs,
            startedAtMs: processingStartedAtRef.current ?? Date.now(),
          });
          if (nextState === 'PROCESSING' || nextState === 'TOOL_RUNNING') {
            setPipelineState('thinking');
          } else if (nextState === 'SPEAKING') {
            setPipelineState('speaking');
          } else if (nextState === 'LISTENING' || nextState === 'WAITING_FOR_CONFIRMATION') {
            setPipelineState('listening');
          }
          break;
        }
        case 'tool_execution_started':
          if (!processingStartedAtRef.current) {
            processingStartedAtRef.current = Date.now();
          }
          setPipelineState('thinking');
          setProcessingStatus({
            state: 'TOOL_RUNNING',
            toolName: event.toolName,
            message: friendlyToolMessage(event.toolName),
            startedAtMs: processingStartedAtRef.current,
          });
          setTranscripts((prev) => [
            ...prev,
            {
              id: `tool-start-${event.callId || Date.now()}`,
              role: 'tool',
              toolName: event.toolName,
              status: 'RUNNING',
              text: friendlyToolMessage(event.toolName),
              isFinal: false,
            },
          ]);
          break;
        case 'tool_execution_completed':
          setProcessingStatus({
            state: 'TOOL_COMPLETED',
            toolName: event.toolName,
            latencyMs: event.latencyMs,
            message: `${event.toolName ?? 'Tool'} complete`,
            startedAtMs: processingStartedAtRef.current ?? Date.now(),
          });
          setTranscripts((prev) => [
            ...prev.filter((item) => item.id !== `tool-start-${event.callId || ''}`),
            {
              id: `tool-done-${event.callId || Date.now()}-${prev.length}`,
              role: 'tool',
              toolName: event.toolName,
              status: event.status,
              latencyMs: event.latencyMs,
              text: `${event.toolName ?? 'Tool'}: ${event.summary ?? event.status ?? 'Done'}`,
              isFinal: true,
            },
          ]);
          break;
        case 'clarification_required':
          if (event.draftId && Array.isArray(event.matches)) {
            processingStartedAtRef.current = null;
            setStagedProposal(null);
            setClarification({
              draftId: event.draftId,
              query: event.query ?? '',
              requestedQuantity: event.requestedQuantity ?? 1,
              matches: event.matches,
            });
            setProcessingStatus({
              state: 'WAITING_FOR_CONFIRMATION',
              message: 'Aapki confirmation ka intezaar hai...',
              startedAtMs: Date.now(),
            });
          }
          break;
        case 'transaction_draft_ready':
          if (event.proposal) {
            processingStartedAtRef.current = null;
            setClarification(null);
            setStagedProposal(event.proposal);
            setProcessingStatus({
              state: 'WAITING_FOR_CONFIRMATION',
              message: 'Aapki confirmation ka intezaar hai...',
              startedAtMs: Date.now(),
            });
          }
          break;
        case 'draft_cancelled':
          processingStartedAtRef.current = null;
          setClarification(null);
          setStagedProposal(null);
          setProcessingStatus({
            state: 'LISTENING',
            message: 'Draft cancel hua — agla request bolein.',
            startedAtMs: Date.now(),
          });
          break;
        case 'session_interrupted':
          playerRef.current?.stopAll();
          processingStartedAtRef.current = null;
          upsertTranscript('assistant', '', true);
          setProcessingStatus({
            state: 'LISTENING',
            message: 'Sunne ke liye taiyar hoon...',
            startedAtMs: Date.now(),
          });
          setPipelineState('interrupted');
          break;
        case 'telemetry_update':
          setSessionTelemetry({
            usageAvailable: Boolean(event.usageAvailable),
            modalityBreakdownAvailable: Boolean(event.modalityBreakdownAvailable),
            costEstimateAvailable: event.costEstimateAvailable,
            costEstimateType: event.costEstimateType,
            totalTokens: event.totalTokens ?? null,
            inputTokens: event.inputTokens ?? null,
            outputTokens: event.outputTokens ?? null,
            textInputTokens: event.textInputTokens ?? null,
            audioInputTokens: event.audioInputTokens ?? null,
            textOutputTokens: event.textOutputTokens ?? null,
            audioOutputTokens: event.audioOutputTokens ?? null,
            estimatedCostInr: event.estimatedCostInr ?? null,
            estimatedCostLowerInr: event.estimatedCostLowerInr ?? null,
            estimatedCostUpperInr: event.estimatedCostUpperInr ?? null,
            firstResponseLatencyMs: event.firstResponseLatencyMs ?? null,
            sessionDurationMs: event.sessionDurationMs ?? null,
          });
          break;
        case 'session_ended':
          if (event.usageAvailable) {
            setSessionTelemetry({
              usageAvailable: true,
              modalityBreakdownAvailable: Boolean(event.modalityBreakdownAvailable),
              costEstimateAvailable: event.costEstimateAvailable,
              costEstimateType: event.costEstimateType,
              totalTokens: event.totalTokens ?? null,
              inputTokens: event.inputTokens ?? null,
              outputTokens: event.outputTokens ?? null,
              textInputTokens: event.textInputTokens ?? null,
              audioInputTokens: event.audioInputTokens ?? null,
              textOutputTokens: event.textOutputTokens ?? null,
              audioOutputTokens: event.audioOutputTokens ?? null,
              estimatedCostInr: event.estimatedCostInr ?? null,
              estimatedCostLowerInr: event.estimatedCostLowerInr ?? null,
              estimatedCostUpperInr: event.estimatedCostUpperInr ?? null,
              firstResponseLatencyMs: event.firstResponseLatencyMs ?? null,
              sessionDurationMs: event.sessionDurationMs ?? null,
            });
          }
          micRef.current?.stop();
          micActiveRef.current = false;
          userSpeakingRef.current = false;
          processingStartedAtRef.current = null;
          setMicActive(false);
          setSilenceGated(false);
          setMicLevel(0);
          setProcessingStatus(null);
          setPipelineState('disconnected');
          break;
        case 'error':
          processingStartedAtRef.current = null;
          userSpeakingRef.current = false;
          setError(event.message || 'Voice pipeline error occurred.');
          setProcessingStatus({
            state: 'ERROR',
            message: event.message || 'Unable to reach the server. Please try again in a moment.',
            startedAtMs: Date.now(),
          });
          if (!event.recoverable) {
            micRef.current?.stop();
            micActiveRef.current = false;
            userSpeakingRef.current = false;
            setMicActive(false);
            setSilenceGated(false);
            setPipelineState('disconnected');
          }
          break;
      }
    },
    [recoverPendingDrafts, upsertTranscript, voiceStatus?.outputSampleRateHz]
  );

  const ensureSocketConnected = useCallback(async (): Promise<VoiceSocketClient> => {
    if (socketRef.current?.isOpen()) {
      return socketRef.current;
    }

    socketRef.current?.disconnect();
    const client = new VoiceSocketClient();
    socketRef.current = client;
    setPipelineState('connecting');
    setProcessingStatus({
      state: 'PROCESSING',
      message: 'Gemini Live se connect ho raha hoon...',
      startedAtMs: Date.now(),
    });
    setError(null);

    let wsTicket: string;
    try {
      const ticketRes = await authApi.createVoiceWsTicket();
      wsTicket = ticketRes.ticket;
    } catch (err) {
      const msg = getErrorMessage(err);
      if (mountedRef.current) {
        setError(msg);
        setProcessingStatus({
          state: 'ERROR',
          message: msg,
          startedAtMs: Date.now(),
        });
        setPipelineState('disconnected');
      }
      throw new Error(msg);
    }

    if (!mountedRef.current) {
      throw new Error('Voice session cancelled');
    }

    return new Promise((resolve, reject) => {
      let settled = false;
      client.connect(normalizeSupportedCode(language), wsTicket, {
        onEvent: (event) => {
          handleServerEvent(event);
          if (!settled && event.type === 'session_ready') {
            settled = true;
            resolve(client);
          } else if (!settled && event.type === 'error' && !event.recoverable) {
            settled = true;
            reject(new Error(event.message || 'Failed to start Gemini Live session.'));
          }
        },
        onError: (msg) => {
          if (!mountedRef.current) return;
          setError(msg);
          setProcessingStatus({
            state: 'ERROR',
            message: msg || 'Voice WebSocket connection failed.',
            startedAtMs: Date.now(),
          });
          setPipelineState('disconnected');
          if (!settled) {
            settled = true;
            reject(new Error(msg));
          }
        },
        onClose: (reason) => {
          if (!mountedRef.current) return;
          micRef.current?.stop();
          micActiveRef.current = false;
          userSpeakingRef.current = false;
          processingStartedAtRef.current = null;
          setMicActive(false);
          setSilenceGated(false);
          setMicLevel(0);
          setPipelineState('disconnected');
          if (reason && !reason.includes('1000') && !reason.includes('Client disconnected')) {
            setProcessingStatus({
              state: 'ERROR',
              message: reason || 'Unable to reach the server. Please try again in a moment.',
              startedAtMs: Date.now(),
            });
          } else {
            setProcessingStatus(null);
          }
          if (!settled) {
            settled = true;
            reject(new Error(reason || 'Voice connection closed before ready.'));
          }
        },
      });
    });
  }, [handleServerEvent, language]);

  async function handleStartMic() {
    if (micActive || pipelineState === 'connecting') {
      return;
    }
    if (voiceStatus && !voiceStatus.geminiConfigured) {
      setError('Gemini Live API Key is not configured yet. Configure GEMINI_API_KEY to start a live session.');
      return;
    }

    setError(null);
    try {
      const client = await ensureSocketConnected();
      const capture = new MicrophoneCapture();
      micRef.current = capture;
      bargeInFramesRef.current = 0;

      const sampleRate = voiceStatus?.inputSampleRateHz ?? 16000;
      await capture.start(
        sampleRate,
        (base64Pcm, rms) => {
          if (!mountedRef.current) {
            return;
          }
          setMicLevel(Math.min(1, rms * 8));

          // Barge-in energy threshold while assistant audio is playing
          if (playerRef.current?.isPlaying()) {
            if (rms > 0.045) {
              bargeInFramesRef.current += 1;
              if (bargeInFramesRef.current >= 2) {
                bargeInFramesRef.current = 0;
                playerRef.current.stopAll();
                client.sendInterrupt();
                setPipelineState('interrupted');
              }
            } else {
              bargeInFramesRef.current = 0;
            }
          }

          client.sendAudioChunk(base64Pcm, `audio/pcm;rate=${sampleRate}`);
        },
        {
          enableSilenceGate: true,
          onSilenceGateChange: (gated) => {
            if (mountedRef.current) {
              setSilenceGated(gated);
            }
          },
          onSpeechStart: () => {
            userSpeakingRef.current = true;
            if (mountedRef.current && !playerRef.current?.isPlaying()) {
              setPipelineState('listening');
              setProcessingStatus((prev) =>
                prev?.state === 'TOOL_RUNNING'
                  ? prev
                  : {
                      state: 'LISTENING',
                      message: 'Sun raha hoon...',
                      startedAtMs: Date.now(),
                    }
              );
            }
          },
          onUtteranceEnd: () => {
            userSpeakingRef.current = false;
            if (!mountedRef.current) return;
            if (client.isOpen()) {
              client.sendSpeechEnded();
            }
            if (!playerRef.current?.isPlaying()) {
              processingStartedAtRef.current = Date.now();
              setPipelineState('thinking');
              setProcessingStatus({
                state: 'PROCESSING',
                message: 'Aapki request samajh raha hoon...',
                startedAtMs: processingStartedAtRef.current,
              });
            }
          },
          isAssistantPlaying: () => Boolean(playerRef.current?.isPlaying()),
          bargeInRmsThreshold: 0.045,
        }
      );

      if (mountedRef.current) {
        micActiveRef.current = true;
        userSpeakingRef.current = false;
        setMicActive(true);
        setSilenceGated(false);
        setPipelineState('listening');
      }
    } catch (err) {
      micRef.current?.stop();
      micRef.current = null;
      micActiveRef.current = false;
      userSpeakingRef.current = false;
      setMicActive(false);
      setSilenceGated(false);
      setMicLevel(0);
      if (err instanceof MicrophoneError) {
        setError(err.message);
      } else {
        setError(getErrorMessage(err));
      }
      if (!socketRef.current?.isOpen()) {
        setPipelineState('disconnected');
      }
    }
  }

  function handleStopSession() {
    micRef.current?.stop();
    micRef.current = null;
    micActiveRef.current = false;
    userSpeakingRef.current = false;
    processingStartedAtRef.current = null;
    setMicActive(false);
    setSilenceGated(false);
    setMicLevel(0);
    setProcessingStatus(null);
    playerRef.current?.stopAll();
    socketRef.current?.disconnect();
    socketRef.current = null;
    setPipelineState('disconnected');
  }

  function handleInterrupt() {
    processingStartedAtRef.current = null;
    playerRef.current?.stopAll();
    socketRef.current?.sendInterrupt();
    setPipelineState('interrupted');
  }

  async function handleTextSubmit(e: FormEvent) {
    e.preventDefault();
    const trimmed = textInput.trim();
    if (!trimmed) {
      return;
    }
    if (voiceStatus && !voiceStatus.geminiConfigured) {
      setError('Gemini Live API Key is not configured yet. Configure GEMINI_API_KEY to send turns.');
      return;
    }
    setError(null);
    try {
      const client = await ensureSocketConnected();
      upsertTranscript('user', trimmed, true);
      processingStartedAtRef.current = Date.now();
      client.sendTextTurn(trimmed);
      setTextInput('');
      setPipelineState('thinking');
      setProcessingStatus({
        state: 'PROCESSING',
        message: 'Aapki request samajh raha hoon...',
        startedAtMs: processingStartedAtRef.current,
      });
    } catch (err) {
      setError(getErrorMessage(err));
    }
  }

  async function handleInlineVariantSelect(product: ProductResponse) {
    if (!clarification || selectingVariantId) {
      return;
    }
    setSelectingVariantId(product.id);
    setError(null);
    try {
      const updated = await voiceApi.selectProduct(clarification.draftId, {
        productId: product.id,
        quantity: clarification.requestedQuantity,
        paymentMode: 'UPI',
      });
      socketRef.current?.sendClarificationSelected(clarification.draftId, product.id);
      const proposal = updated.structuredPayload as unknown as ProposedTransaction;
      setClarification(null);
      setStagedProposal(null);
      navigate(`/voice/confirm?draftId=${encodeURIComponent(updated.id)}`, {
        state: { proposal },
      });
    } catch (err) {
      setError(getErrorMessage(err));
    } finally {
      setSelectingVariantId(null);
    }
  }

  async function handleCancelStagedDraft() {
    const draftId = stagedProposal?.draftId ?? clarification?.draftId;
    if (!draftId) {
      setStagedProposal(null);
      setClarification(null);
      return;
    }
    try {
      await voiceApi.cancelDraft(draftId, 'Cancelled from Voice Assistant');
      setStagedProposal(null);
      setClarification(null);
    } catch (err) {
      setError(getErrorMessage(err));
    }
  }

  const isConnected = pipelineState !== 'disconnected';

  return (
    <div className="h-dvh overflow-hidden bg-light-surface text-light-on-surface">
      <div className="h-full max-w-md md:max-w-2xl mx-auto flex flex-col bg-light-surface overflow-hidden">
        {/* Contextual Voice Header */}
        <header className="shrink-0 z-30 bg-light-surface-container-lowest border-b border-light-outline-variant px-4 py-2.5 flex items-center justify-between gap-2">
          <Link
            to="/"
            aria-label="Back to Home Dashboard"
            className="w-11 h-11 rounded-full bg-light-surface-container-low text-light-on-surface flex items-center justify-center hover:bg-light-surface-container transition-colors duration-state-change"
          >
            <span className="material-symbols-outlined text-[22px]" aria-hidden="true">
              arrow_back
            </span>
          </Link>

          <div className="flex items-center gap-2 flex-wrap justify-end">
            {voiceStatus && !voiceStatus.geminiConfigured ? (
              <StatusBadge tone="error" icon="key_off">
                Gemini Key Missing
              </StatusBadge>
            ) : (
              <StatusBadge
                tone={
                  pipelineState === 'disconnected'
                    ? 'neutral'
                    : pipelineState === 'interrupted'
                      ? 'warning'
                      : 'success'
                }
                icon={isConnected ? 'graphic_eq' : 'mic_none'}
              >
                {pipelineState === 'disconnected'
                  ? 'Ready • Gemini Live'
                  : pipelineState.charAt(0).toUpperCase() + pipelineState.slice(1)}
              </StatusBadge>
            )}

            <label className="inline-flex items-center gap-1 min-h-[36px] px-3 py-1 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface">
              <span className="material-symbols-outlined text-[16px]" aria-hidden="true">
                translate
              </span>
              <select
                aria-label="Voice language"
                value={normalizeSupportedCode(language)}
                disabled={isConnected}
                onChange={(e) => setLanguage(normalizeSupportedCode(e.target.value))}
                className="bg-transparent font-label text-label-sm focus:outline-none"
              >
                {languages.map((opt) => (
                  <option key={opt.code} value={opt.code}>
                    {opt.label}
                  </option>
                ))}
              </select>
            </label>
          </div>
        </header>

        {/* Pinned Voice Pipeline & Live Processing Status Region (always visible while messages scroll) */}
        <section
          aria-label="Pinned voice status"
          className="shrink-0 z-20 bg-light-surface/95 backdrop-blur-sm border-b border-light-outline-variant px-4 py-2.5 flex flex-col gap-2"
        >
          {/* Voice State Indicator Pills */}
          <div className="flex flex-col items-center gap-1.5">
            <div
              role="status"
              aria-label="Voice pipeline state"
              className="inline-flex p-1 rounded-full bg-light-surface-container border border-light-outline-variant gap-1 flex-wrap justify-center"
            >
              {(
                [
                  { id: 'listening', label: 'Listening' },
                  { id: 'thinking', label: 'Thinking' },
                  { id: 'speaking', label: 'Speaking' },
                  { id: 'interrupted', label: 'Interrupted' },
                ] as const
              ).map((item) => {
                const active = pipelineState === item.id;
                return (
                  <span
                    key={item.id}
                    className={`px-3 py-1 rounded-full font-label text-label-sm transition-colors duration-state-change ${
                      active
                        ? 'bg-light-primary text-light-on-primary'
                        : 'text-light-on-surface-variant opacity-75'
                    }`}
                  >
                    {item.label}
                  </span>
                );
              })}
            </div>
            {voiceStatus ? (
              <span className="font-mono text-mono-sm text-light-outline">
                Model: {voiceStatus.modelId} • Language: {languageDisplayLabel(language, languages)}
              </span>
            ) : null}
          </div>

          {/* Live Event-Driven Processing Status Indicator */}
          {processingStatus ? (
            <div
              role="status"
              aria-live="polite"
              aria-label="Live voice processing status"
              className={`rounded-lg border px-3 py-2.5 flex items-center justify-between gap-3 ${
                processingStatus.state === 'ERROR'
                  ? 'bg-light-error-container text-light-on-error-container border-light-error/30'
                  : processingStatus.state === 'WAITING_FOR_CONFIRMATION'
                    ? 'bg-warning-container text-on-warning-container border-light-outline-variant'
                    : processingStatus.state === 'TOOL_COMPLETED'
                      ? 'bg-success-container text-on-success-container border-light-outline-variant'
                      : 'bg-light-surface-container-low text-light-on-surface border-light-outline-variant'
              }`}
            >
              <div className="flex items-center gap-2.5 min-w-0">
                <span
                  className={`material-symbols-outlined text-[20px] shrink-0 ${
                    processingStatus.state === 'PROCESSING' || processingStatus.state === 'TOOL_RUNNING'
                      ? 'animate-spin text-light-primary'
                      : ''
                  }`}
                  aria-hidden="true"
                >
                  {processingStatus.state === 'PROCESSING' || processingStatus.state === 'TOOL_RUNNING'
                    ? 'progress_activity'
                    : processingStatus.state === 'TOOL_COMPLETED'
                      ? 'check_circle'
                      : processingStatus.state === 'WAITING_FOR_CONFIRMATION'
                        ? 'fact_check'
                        : processingStatus.state === 'SPEAKING'
                          ? 'graphic_eq'
                          : processingStatus.state === 'ERROR'
                            ? 'error'
                            : 'mic'}
                </span>
                <div className="flex flex-col min-w-0">
                  <span className="font-label text-label-lg truncate">{processingStatus.message}</span>
                  {(processingStatus.state === 'PROCESSING' || processingStatus.state === 'TOOL_RUNNING') && (
                    <span className="font-mono text-mono-sm text-light-outline">
                      Processing • {(elapsedMs / 1000).toFixed(1)}s
                    </span>
                  )}
                  {processingStatus.state === 'TOOL_COMPLETED' && typeof processingStatus.latencyMs === 'number' && (
                    <span className="font-mono text-mono-sm opacity-80">
                      Completed in {processingStatus.latencyMs}ms
                    </span>
                  )}
                </div>
              </div>
              {processingStatus.state === 'ERROR' && !isConnected ? (
                <button
                  type="button"
                  onClick={() => void handleStartMic()}
                  className="min-h-[36px] px-3 rounded-full bg-light-surface-container-lowest text-light-error border border-light-outline-variant font-label text-label-sm shrink-0"
                >
                  Reconnect
                </button>
              ) : null}
            </div>
          ) : null}
        </section>

        {/* Main Workspace: Single Scrolling Conversation Stream + Pinned Bottom Voice Controls */}
        <main className="flex-1 min-h-0 flex flex-col overflow-hidden">
          {/* Live Conversation Transcript Stream (scrolls independently beneath pinned status) */}
          <section
            aria-label="Live conversation transcript"
            className="flex-1 min-h-0 overflow-y-auto px-4 py-3 flex flex-col gap-3"
          >
            {statusLoading ? <LoadingCard message="Checking Gemini Live voice gateway..." /> : null}

            {voiceStatus && !voiceStatus.geminiConfigured ? (
              <div
                role="alert"
                className="rounded-lg bg-warning-container text-on-warning-container p-4 flex items-start gap-3"
              >
                <span className="material-symbols-outlined text-[22px] shrink-0 mt-0.5" aria-hidden="true">
                  warning
                </span>
                <div className="flex flex-col gap-1">
                  <span className="font-label text-label-lg">
                    Gemini Live API Key Not Configured on Backend
                  </span>
                  <p className="font-body text-body-md">
                    Set <code>GEMINI_API_KEY</code> in the backend environment and restart Spring Boot to start live
                    voice sessions ({voiceStatus.modelId}). Manual flows below remain fully operational.
                  </p>
                </div>
              </div>
            ) : null}

            {error ? (
              <ErrorBanner
                message={error}
                onRetry={() => {
                  setError(null);
                  void loadVoiceStatus();
                }}
              />
            ) : null}

            {transcripts.length === 0 ? (
              <div className="rounded-lg bg-light-surface-container-low border border-light-outline-variant p-5 flex flex-col items-center text-center gap-2 my-auto">
                <span className="material-symbols-outlined text-light-primary text-[32px]" aria-hidden="true">
                  record_voice_over
                </span>
                <h2 className="font-title text-title-md text-light-on-surface">
                  Speak naturally in Hindi, Hinglish, English, Punjabi, Gujarati &amp; more
                </h2>
                <p className="font-body text-body-md text-light-on-surface-variant max-w-sm">
                  Try saying &quot;Do Maggi add kar do&quot;, &quot;Naya product Parle G ₹10 add karo&quot;, or
                  &quot;Naya customer add karo&quot;. Gemini stages drafts and never saves without your confirmation tap.
                </p>
              </div>
            ) : (
              transcripts.map((entry) => {
                if (entry.role === 'user') {
                  return (
                    <div
                      key={entry.id}
                      className="self-end max-w-[85%] rounded-lg rounded-br-sm bg-light-primary text-light-on-primary px-4 py-3 flex flex-col gap-1"
                    >
                      <span className="font-label text-label-sm text-light-inverse-primary">
                        {store?.ownerName ?? 'Shopkeeper'}
                      </span>
                      <p className="font-body text-body-lg text-pretty">{entry.text}</p>
                    </div>
                  );
                }
                if (entry.role === 'tool') {
                  return (
                    <div
                      key={entry.id}
                      className="self-center inline-flex items-center gap-2 px-3 py-1.5 rounded-full bg-light-surface-container-low border border-light-outline-variant"
                    >
                      <span
                        className={`material-symbols-outlined text-[16px] ${
                          entry.status === 'RUNNING' ? 'animate-spin text-light-primary' : 'text-light-secondary'
                        }`}
                        aria-hidden="true"
                      >
                        {entry.status === 'RUNNING' ? 'sync' : 'verified'}
                      </span>
                      <span className="font-mono text-mono-sm text-light-on-surface-variant">
                        {entry.text}
                        {typeof entry.latencyMs === 'number' ? ` (${entry.latencyMs}ms)` : ''}
                      </span>
                    </div>
                  );
                }
                return (
                  <div
                    key={entry.id}
                    className="self-start max-w-[88%] rounded-lg rounded-bl-sm bg-light-surface-container-lowest border border-light-outline-variant px-4 py-3 flex flex-col gap-1.5"
                  >
                    <div className="flex items-center gap-1.5">
                      <span className="material-symbols-outlined text-light-primary text-[18px]" aria-hidden="true">
                        graphic_eq
                      </span>
                      <span className="font-label text-label-sm text-light-primary">VyaparVoice AI</span>
                    </div>
                    <p className="font-body text-body-lg text-light-on-surface text-pretty">{entry.text}</p>
                  </div>
                );
              })
            )}

            {/* Inline Ambiguous Variant Clarification Card */}
            {clarification ? (
              <section
                aria-label="Product variant clarification required"
                className="rounded-lg bg-warning-container/40 border border-light-outline-variant p-4 flex flex-col gap-3"
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="material-symbols-outlined text-light-primary text-[20px]" aria-hidden="true">
                      manage_search
                    </span>
                    <h2 className="font-title text-title-md text-light-on-surface">
                      Clarify Variant for &quot;{clarification.query}&quot;
                    </h2>
                  </div>
                  <StatusBadge tone="warning">{clarification.matches.length} Matches</StatusBadge>
                </div>
                <p className="font-body text-body-md text-light-on-surface-variant">
                  Multiple variants match. Tap the exact SKU or say which one you want:
                </p>
                <div className="flex flex-col gap-2">
                  {clarification.matches.map((match) => (
                    <button
                      key={match.id}
                      type="button"
                      disabled={selectingVariantId !== null || match.stockQty <= 0}
                      onClick={() => void handleInlineVariantSelect(match)}
                      className="w-full text-left rounded-md bg-light-surface-container-lowest border border-light-outline-variant hover:border-light-primary p-3 flex items-center justify-between gap-2 disabled:opacity-60"
                    >
                      <div className="flex flex-col">
                        <span className="font-label text-label-lg text-light-on-surface">{match.name}</span>
                        <span className="font-mono text-mono-sm text-light-outline">
                          {match.sku} • {match.stockQty} {match.unitLabel} in stock
                        </span>
                      </div>
                      <span className="font-title text-title-md text-light-primary tabular-nums">
                        {formatInr(match.unitPriceInr)}
                      </span>
                    </button>
                  ))}
                </div>
                <Link
                  to={`/voice/clarify?draftId=${encodeURIComponent(clarification.draftId)}&q=${encodeURIComponent(
                    clarification.query
                  )}`}
                  state={{ clarification }}
                  className="font-label text-label-sm text-light-primary underline self-end"
                >
                  Open Full Clarification Screen
                </Link>
              </section>
            ) : null}

            {/* Staged Draft Ready for Explicit UI Confirmation */}
            {stagedProposal ? (
              <section
                aria-label="Proposed transaction draft"
                className="rounded-lg bg-light-surface-container-lowest border-2 border-light-primary p-4 flex flex-col gap-3"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-title text-title-md text-light-on-surface">
                    Draft Ready • {stagedProposal.kind.replace('_', ' ')}
                  </span>
                  <StatusBadge tone="warning" icon="edit_note">
                    Awaiting confirmation
                  </StatusBadge>
                </div>
                <dl className="rounded-md bg-light-surface-container-low border border-light-outline-variant p-3 flex flex-col gap-1.5 text-body-md">
                  {stagedProposal.kind === 'SALE' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Customer</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.customerLabel}</dd>
                      </div>
                      {stagedProposal.items.map((item) => (
                        <div key={item.productId} className="flex justify-between gap-2">
                          <dt className="text-light-on-surface-variant">Product</dt>
                          <dd className="font-label text-light-on-surface">
                            {item.productName} × {item.quantity}
                          </dd>
                        </div>
                      ))}
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Payment Mode</dt>
                        <dd className="font-label text-light-on-surface">
                          {stagedProposal.paymentMode === 'UDHAAR' ? 'Udhaar' : stagedProposal.paymentMode}
                        </dd>
                      </div>
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Total</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.estimatedTotalInr)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'PAYMENT' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Customer</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.customerName}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Payment Mode</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.paymentMode}</dd>
                      </div>
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Amount</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.paymentAmount)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'CREDIT' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Customer</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.customerName}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Payment Mode</dt>
                        <dd className="font-label text-light-on-surface">Udhaar</dd>
                      </div>
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Credit Amount</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.creditAmount)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'PURCHASE_ORDER' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Supplier</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.supplierName}</dd>
                      </div>
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Estimated Total</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.estimatedTotalInr)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'CREATE_PRODUCT' || stagedProposal.kind === 'UPDATE_PRODUCT' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Product</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.name}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">SKU • Unit</dt>
                        <dd className="font-mono text-light-on-surface">
                          {stagedProposal.sku} • {stagedProposal.unitLabel}
                        </dd>
                      </div>
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Price</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.unitPriceInr)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'CREATE_CUSTOMER' || stagedProposal.kind === 'UPDATE_CUSTOMER' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Customer</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.name}</dd>
                      </div>
                      {stagedProposal.shopName ? (
                        <div className="flex justify-between gap-2">
                          <dt className="text-light-on-surface-variant">Shop</dt>
                          <dd className="font-label text-light-on-surface">{stagedProposal.shopName}</dd>
                        </div>
                      ) : null}
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Credit Limit</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.creditLimitInr)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'CREATE_SUPPLIER' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Supplier</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.name}</dd>
                      </div>
                      {stagedProposal.contactName ? (
                        <div className="flex justify-between gap-2">
                          <dt className="text-light-on-surface-variant">Contact</dt>
                          <dd className="font-label text-light-on-surface">{stagedProposal.contactName}</dd>
                        </div>
                      ) : null}
                    </>
                  ) : stagedProposal.kind === 'CANCEL_SALE' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Bill</dt>
                        <dd className="font-mono text-light-on-surface">{stagedProposal.billNumber}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Reason</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.reason}</dd>
                      </div>
                      <div className="flex justify-between gap-2 pt-1 border-t border-light-outline-variant">
                        <dt className="text-light-on-surface-variant">Reversal Total</dt>
                        <dd className="font-title text-title-md text-light-primary tabular-nums">
                          {formatInr(stagedProposal.totalAmountInr)}
                        </dd>
                      </div>
                    </>
                  ) : stagedProposal.kind === 'APPROVAL_DECISION' ? (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Request</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.title}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Decision</dt>
                        <dd className="font-label text-light-primary">{stagedProposal.decision}</dd>
                      </div>
                    </>
                  ) : (
                    <>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Product</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.productName}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt className="text-light-on-surface-variant">Quantity Change</dt>
                        <dd className="font-label text-light-on-surface">{stagedProposal.quantityDelta}</dd>
                      </div>
                    </>
                  )}
                </dl>
                <p className="font-body text-body-md text-light-on-surface-variant">{stagedProposal.sourceLabel}</p>
                <div className="flex flex-wrap gap-2">
                  <button
                    type="button"
                    onClick={() => {
                      const target = stagedProposal;
                      setStagedProposal(null);
                      navigate(
                        target.draftId
                          ? `/voice/confirm?draftId=${encodeURIComponent(target.draftId)}`
                          : '/voice/confirm',
                        { state: { proposal: target } }
                      );
                    }}
                    className="flex-1 min-h-[48px] px-5 rounded-full bg-light-primary text-light-on-primary inline-flex items-center justify-center font-label text-label-lg"
                  >
                    Review &amp; Confirm Transaction
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleCancelStagedDraft()}
                    className="min-h-[48px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface font-label text-label-lg"
                  >
                    Cancel Draft
                  </button>
                </div>
              </section>
            ) : null}

            <div ref={transcriptsEndRef} />
          </section>

          {/* Session Telemetry Strip */}
          {sessionTelemetry ? (
            <div className="shrink-0 mx-4 mb-2 rounded-md bg-light-surface-container-low border border-light-outline-variant px-3 py-1.5 flex items-center justify-between gap-2 flex-wrap">
              <span className="font-mono text-mono-sm text-light-on-surface-variant">
                Tokens:{' '}
                {sessionTelemetry.usageAvailable && sessionTelemetry.totalTokens != null
                  ? sessionTelemetry.totalTokens.toLocaleString('en-IN')
                  : 'Unavailable'}
                {sessionTelemetry.modalityBreakdownAvailable
                  ? ` (T:${sessionTelemetry.textInputTokens ?? 0}/${sessionTelemetry.textOutputTokens ?? 0}, A:${sessionTelemetry.audioInputTokens ?? 0}/${sessionTelemetry.audioOutputTokens ?? 0})`
                  : sessionTelemetry.inputTokens != null && sessionTelemetry.outputTokens != null
                    ? ` (In:${sessionTelemetry.inputTokens}, Out:${sessionTelemetry.outputTokens})`
                    : ''}
              </span>
              <span className="font-mono text-mono-sm text-light-on-surface-variant">
                Est. Cost:{' '}
                {!sessionTelemetry.usageAvailable || sessionTelemetry.costEstimateAvailable === false
                  ? 'Unavailable'
                  : sessionTelemetry.costEstimateType === 'RANGE' &&
                      sessionTelemetry.estimatedCostLowerInr != null &&
                      sessionTelemetry.estimatedCostUpperInr != null
                    ? `${formatInr(sessionTelemetry.estimatedCostLowerInr)}–${formatInr(
                        sessionTelemetry.estimatedCostUpperInr
                      )} (est. range)`
                    : sessionTelemetry.estimatedCostInr != null
                      ? `${formatInr(sessionTelemetry.estimatedCostInr)} (est.)`
                      : 'Unavailable'}
              </span>
              {sessionTelemetry.firstResponseLatencyMs != null ? (
                <span className="font-mono text-mono-sm text-light-on-surface-variant">
                  First Audio: {sessionTelemetry.firstResponseLatencyMs}ms
                </span>
              ) : null}
            </div>
          ) : null}

          {/* Voice Microphone Dock + Text Turn Fallback (always pinned cleanly at bottom) */}
          <section
            aria-label="Voice controls"
            className="shrink-0 mx-4 mb-[max(0.75rem,env(safe-area-inset-bottom))] rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-3 sm:p-4 flex flex-col gap-2.5"
          >
            <div className="flex items-center justify-between gap-3">
              {!isConnected ? (
                <button
                  type="button"
                  disabled={Boolean(voiceStatus && !voiceStatus.geminiConfigured)}
                  onClick={() => void handleStartMic()}
                  className="flex-1 min-h-[48px] sm:min-h-[56px] px-5 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container disabled:bg-light-surface-container-high disabled:text-light-outline flex items-center justify-center gap-2 font-label text-label-lg transition-colors duration-state-change"
                >
                  <span className="material-symbols-outlined text-[24px]" aria-hidden="true">
                    mic
                  </span>
                  Start Live Voice
                </button>
              ) : (
                <button
                  type="button"
                  onClick={handleStopSession}
                  className="flex-1 min-h-[48px] sm:min-h-[56px] px-5 rounded-full bg-light-error text-white flex items-center justify-center gap-2 font-label text-label-lg"
                >
                  <span className="material-symbols-outlined text-[24px]" aria-hidden="true">
                    stop_circle
                  </span>
                  {micActive ? 'Stop Listening' : 'Disconnect Voice'}
                </button>
              )}

              {pipelineState === 'speaking' || pipelineState === 'thinking' ? (
                <button
                  type="button"
                  onClick={handleInterrupt}
                  className="min-h-[48px] sm:min-h-[56px] px-4 rounded-full bg-warning-container text-on-warning-container flex items-center justify-center gap-1.5 font-label text-label-lg"
                >
                  <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
                    pan_tool
                  </span>
                  Interrupt
                </button>
              ) : null}
            </div>

            {micActive ? (
              <div className="flex items-center gap-2" aria-label="Microphone input level">
                <span className="font-label text-label-sm text-light-primary">
                  Mic Active{silenceGated ? ' (Silence Gated)' : ''}
                </span>
                <div className="flex-1 h-2 rounded-full bg-light-surface-container overflow-hidden">
                  <div
                    className="h-full bg-light-primary transition-all duration-75"
                    style={{ width: `${Math.round(micLevel * 100)}%` }}
                  />
                </div>
              </div>
            ) : null}

            <form onSubmit={(e) => void handleTextSubmit(e)} className="flex gap-2">
              <input
                type="text"
                aria-label="Send Hinglish or Hindi text turn to Gemini Live"
                value={textInput}
                disabled={Boolean(voiceStatus && !voiceStatus.geminiConfigured)}
                onChange={(e) => setTextInput(e.target.value)}
                placeholder="Type Hindi / Hinglish command (fallback)..."
                className="flex-1 min-h-[44px] px-4 rounded-full bg-light-surface-container-low border border-light-outline-variant text-body-md text-light-on-surface placeholder:text-light-outline disabled:opacity-60"
              />
              <button
                type="submit"
                disabled={!textInput.trim() || Boolean(voiceStatus && !voiceStatus.geminiConfigured)}
                className="min-h-[44px] px-4 rounded-full bg-light-surface-container border border-light-outline-variant text-light-on-surface font-label text-label-lg disabled:opacity-50"
              >
                Send
              </button>
            </form>

            {/* Quick Manual Links */}
            <div className="flex flex-wrap gap-2 pt-0.5">
              <Link
                to="/voice/clarify?q=Maggi"
                className="min-h-[34px] px-3 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface inline-flex items-center gap-1 font-label text-label-sm"
              >
                Clarify Product
              </Link>
              <Link
                to="/sales?new=1"
                className="min-h-[34px] px-3 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface inline-flex items-center gap-1 font-label text-label-sm"
              >
                Manual Sale
              </Link>
              <Link
                to="/udhaar"
                className="min-h-[34px] px-3 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface inline-flex items-center gap-1 font-label text-label-sm"
              >
                Udhaar Ledger
              </Link>
            </div>
          </section>
        </main>
      </div>
    </div>
  );
}
