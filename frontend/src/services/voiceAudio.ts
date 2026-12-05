export function computeRms(samples: Float32Array): number {
  if (samples.length === 0) return 0;
  let sum = 0;
  for (let i = 0; i < samples.length; i += 1) {
    sum += samples[i] * samples[i];
  }
  return Math.sqrt(sum / samples.length);
}

export function float32ToPcm16Bytes(
  input: Float32Array,
  inputSampleRate: number,
  targetSampleRate = 16000
): Uint8Array {
  let resampled: Float32Array;
  if (inputSampleRate === targetSampleRate || inputSampleRate <= 0) {
    resampled = input;
  } else {
    const ratio = inputSampleRate / targetSampleRate;
    const outputLength = Math.max(1, Math.floor(input.length / ratio));
    resampled = new Float32Array(outputLength);
    for (let i = 0; i < outputLength; i += 1) {
      const srcIndex = i * ratio;
      const idx0 = Math.floor(srcIndex);
      const idx1 = Math.min(idx0 + 1, input.length - 1);
      const frac = srcIndex - idx0;
      resampled[i] = input[idx0] * (1 - frac) + input[idx1] * frac;
    }
  }

  const buffer = new ArrayBuffer(resampled.length * 2);
  const view = new DataView(buffer);
  for (let i = 0; i < resampled.length; i += 1) {
    const clamped = Math.max(-1, Math.min(1, resampled[i]));
    const intSample = clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff;
    view.setInt16(i * 2, intSample, true);
  }
  return new Uint8Array(buffer);
}

export function bytesToBase64(bytes: Uint8Array): string {
  let binary = '';
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    const slice = bytes.subarray(i, i + chunkSize);
    binary += String.fromCharCode(...slice);
  }
  return btoa(binary);
}

export function base64ToPcm16Float32(base64: string): Float32Array {
  const binary = atob(base64);
  const byteLen = binary.length;
  const bytes = new Uint8Array(byteLen);
  for (let i = 0; i < byteLen; i += 1) {
    bytes[i] = binary.charCodeAt(i);
  }
  const sampleCount = Math.floor(byteLen / 2);
  const floats = new Float32Array(sampleCount);
  const view = new DataView(bytes.buffer);
  for (let i = 0; i < sampleCount; i += 1) {
    floats[i] = view.getInt16(i * 2, true) / 32768;
  }
  return floats;
}

export class MicrophoneError extends Error {
  readonly code: 'PERMISSION_DENIED' | 'UNAVAILABLE_DEVICE' | 'UNSUPPORTED_BROWSER';

  constructor(code: 'PERMISSION_DENIED' | 'UNAVAILABLE_DEVICE' | 'UNSUPPORTED_BROWSER', message: string) {
    super(message);
    this.code = code;
  }
}

export interface VoiceAudioGateOptions {
  minSpeechRms?: number;
  hangoverMs?: number;
  preRollFrames?: number;
  noiseMultiplier?: number;
}

/**
 * Adaptive speech gate with pre-speech ring buffer and trailing hangover window.
 * Drops sustained dead silence without clipping word openings or mid-sentence pauses.
 */
export class VoiceAudioGate {
  private readonly minSpeechRms: number;
  private readonly hangoverMs: number;
  private readonly preRollFrames: number;
  private readonly noiseMultiplier: number;
  private noiseFloor = 0.006;
  private lastSpeechAt = -Infinity;
  private hasSpokenInUtterance = false;
  private preRollBuffer: Array<{ base64Pcm: string; rms: number }> = [];

  constructor(options: VoiceAudioGateOptions = {}) {
    this.minSpeechRms = options.minSpeechRms ?? 0.014;
    this.hangoverMs = options.hangoverMs ?? 800;
    this.preRollFrames = options.preRollFrames ?? 4;
    this.noiseMultiplier = options.noiseMultiplier ?? 2.4;
  }

  processFrame(
    base64Pcm: string,
    rms: number,
    nowMs: number,
    suppressDuringPlayback = false,
    bargeInRms = 0.045
  ): { framesToSend: Array<{ base64Pcm: string; rms: number }>; gated: boolean; speechStarted: boolean; speechEnded: boolean } {
    if (suppressDuringPlayback && rms < bargeInRms) {
      this.hasSpokenInUtterance = false;
      this.lastSpeechAt = -Infinity;
      this.preRollBuffer = [];
      return { framesToSend: [], gated: true, speechStarted: false, speechEnded: false };
    }

    const adaptiveThreshold = Math.max(this.minSpeechRms, this.noiseFloor * this.noiseMultiplier);
    const isSpeech = rms >= adaptiveThreshold;

    if (isSpeech) {
      const speechStarted = !this.hasSpokenInUtterance;
      this.lastSpeechAt = nowMs;
      this.hasSpokenInUtterance = true;
      const flushed = [...this.preRollBuffer, { base64Pcm, rms }];
      this.preRollBuffer = [];
      return { framesToSend: flushed, gated: false, speechStarted, speechEnded: false };
    }

    // Update adaptive background noise floor gently during quiet frames
    this.noiseFloor = Math.min(0.025, this.noiseFloor * 0.92 + rms * 0.08);

    if (nowMs - this.lastSpeechAt <= this.hangoverMs) {
      return { framesToSend: [{ base64Pcm, rms }], gated: false, speechStarted: false, speechEnded: false };
    }

    const speechEnded = this.hasSpokenInUtterance;
    this.hasSpokenInUtterance = false;

    if (this.preRollFrames > 0) {
      this.preRollBuffer.push({ base64Pcm, rms });
      if (this.preRollBuffer.length > this.preRollFrames) {
        this.preRollBuffer.shift();
      }
    }
    return { framesToSend: [], gated: true, speechStarted: false, speechEnded };
  }

  reset(): void {
    this.lastSpeechAt = -Infinity;
    this.hasSpokenInUtterance = false;
    this.preRollBuffer = [];
  }
}

export interface MicrophoneCaptureOptions {
  enableSilenceGate?: boolean;
  onSilenceGateChange?: (gated: boolean) => void;
  onSpeechStart?: () => void;
  onUtteranceEnd?: () => void;
  isAssistantPlaying?: () => boolean;
  bargeInRmsThreshold?: number;
}

export class MicrophoneCapture {
  private stream: MediaStream | null = null;
  private audioContext: AudioContext | null = null;
  private sourceNode: MediaStreamAudioSourceNode | null = null;
  private processorNode: ScriptProcessorNode | null = null;
  private active = false;

  async start(
    targetSampleRate: number,
    onChunk: (base64Pcm: string, rms: number) => void,
    options: MicrophoneCaptureOptions = {}
  ): Promise<void> {
    if (this.active) {
      return;
    }
    if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
      throw new MicrophoneError(
        'UNSUPPORTED_BROWSER',
        'Microphone capture is not supported in this browser environment.'
      );
    }

    let mediaStream: MediaStream;
    try {
      mediaStream = await navigator.mediaDevices.getUserMedia({
        audio: {
          channelCount: 1,
          echoCancellation: true,
          noiseSuppression: true,
          autoGainControl: true,
        },
      });
    } catch (err) {
      const name = err instanceof DOMException ? err.name : '';
      if (name === 'NotAllowedError' || name === 'PermissionDeniedError') {
        throw new MicrophoneError(
          'PERMISSION_DENIED',
          'Microphone permission was denied. Allow microphone access in browser settings to speak.'
        );
      }
      throw new MicrophoneError(
        'UNAVAILABLE_DEVICE',
        'No working microphone device was found or it is already in use.'
      );
    }

    const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    const ctx = new AudioCtx();
    if (ctx.state === 'suspended') {
      await ctx.resume();
    }

    const source = ctx.createMediaStreamSource(mediaStream);
    // ~85ms at 48kHz (4096) or ~128ms at 16kHz (2048) reduces WebSocket JSON framing overhead
    const bufferSize = ctx.sampleRate >= 44100 ? 4096 : 2048;
    const processor = ctx.createScriptProcessor(bufferSize, 1, 1);
    const gate = options.enableSilenceGate !== false ? new VoiceAudioGate() : null;
    let lastGatedState: boolean | null = null;

    processor.onaudioprocess = (event) => {
      if (!this.active) return;
      const input = event.inputBuffer.getChannelData(0);
      const rms = computeRms(input);
      const pcmBytes = float32ToPcm16Bytes(input, ctx.sampleRate, targetSampleRate);
      if (pcmBytes.length === 0) return;

      const base64Pcm = bytesToBase64(pcmBytes);
      if (!gate) {
        onChunk(base64Pcm, rms);
        return;
      }

      const playing = options.isAssistantPlaying?.() ?? false;
      const { framesToSend, gated, speechStarted, speechEnded } = gate.processFrame(
        base64Pcm,
        rms,
        Date.now(),
        playing,
        options.bargeInRmsThreshold ?? 0.045
      );
      if (gated !== lastGatedState) {
        lastGatedState = gated;
        options.onSilenceGateChange?.(gated);
      }
      if (speechStarted) {
        options.onSpeechStart?.();
      }
      if (speechEnded) {
        options.onUtteranceEnd?.();
      }
      for (const frame of framesToSend) {
        onChunk(frame.base64Pcm, frame.rms);
      }
    };

    source.connect(processor);
    processor.connect(ctx.destination);

    this.stream = mediaStream;
    this.audioContext = ctx;
    this.sourceNode = source;
    this.processorNode = processor;
    this.active = true;
  }

  isActive(): boolean {
    return this.active;
  }

  stop(): void {
    this.active = false;
    if (this.processorNode) {
      this.processorNode.disconnect();
      this.processorNode.onaudioprocess = null;
      this.processorNode = null;
    }
    if (this.sourceNode) {
      this.sourceNode.disconnect();
      this.sourceNode = null;
    }
    if (this.stream) {
      this.stream.getTracks().forEach((track) => track.stop());
      this.stream = null;
    }
    if (this.audioContext) {
      void this.audioContext.close();
      this.audioContext = null;
    }
  }
}

export class PcmAudioPlayer {
  private audioContext: AudioContext | null = null;
  private nextStartTime = 0;
  private activeSources = new Set<AudioBufferSourceNode>();
  private playingCallback?: (playing: boolean) => void;

  constructor(onPlayingChange?: (playing: boolean) => void) {
    this.playingCallback = onPlayingChange;
  }

  enqueuePcm16(base64Pcm: string, sampleRate = 24000): void {
    if (typeof window === 'undefined') return;
    const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return;

    if (!this.audioContext) {
      this.audioContext = new AudioCtx({ sampleRate });
      this.nextStartTime = this.audioContext.currentTime;
    }
    if (this.audioContext.state === 'suspended') {
      void this.audioContext.resume();
    }

    const floats = base64ToPcm16Float32(base64Pcm);
    if (floats.length === 0) return;

    const buffer = this.audioContext.createBuffer(1, floats.length, sampleRate);
    buffer.getChannelData(0).set(floats);

    const source = this.audioContext.createBufferSource();
    source.buffer = buffer;
    source.connect(this.audioContext.destination);

    const startAt = Math.max(this.audioContext.currentTime, this.nextStartTime);
    this.nextStartTime = startAt + buffer.duration;
    this.activeSources.add(source);
    this.playingCallback?.(true);

    source.onended = () => {
      this.activeSources.delete(source);
      if (this.activeSources.size === 0) {
        this.playingCallback?.(false);
      }
    };

    source.start(startAt);
  }

  isPlaying(): boolean {
    return this.activeSources.size > 0;
  }

  stopAll(): void {
    for (const src of this.activeSources) {
      try {
        src.stop();
      } catch {
        // Ignore already stopped nodes
      }
    }
    this.activeSources.clear();
    if (this.audioContext) {
      this.nextStartTime = this.audioContext.currentTime;
    }
    this.playingCallback?.(false);
  }

  close(): void {
    this.stopAll();
    if (this.audioContext) {
      void this.audioContext.close();
      this.audioContext = null;
    }
  }
}
