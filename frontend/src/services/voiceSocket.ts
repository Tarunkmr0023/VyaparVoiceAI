import { getWebSocketBaseUrl } from '../config/apiConfig';
import type { VoiceServerEvent } from '../types/api';

export interface VoiceSocketCallbacks {
  onEvent: (event: VoiceServerEvent) => void;
  onClose: (reason: string) => void;
  onError: (message: string) => void;
}

export function buildVoiceWebSocketUrl(ticket?: string): string {
  const url = `${getWebSocketBaseUrl()}/api/v1/voice/live`;
  return ticket ? `${url}?ticket=${encodeURIComponent(ticket)}` : url;
}

export class VoiceSocketClient {
  private ws: WebSocket | null = null;
  private connecting = false;

  connect(language: string, ticket: string, callbacks: VoiceSocketCallbacks): void {
    if (this.ws && (this.ws.readyState === WebSocket.OPEN || this.ws.readyState === WebSocket.CONNECTING)) {
      return;
    }
    if (this.connecting) {
      return;
    }
    if (!ticket?.trim()) {
      callbacks.onError('Missing voice authentication ticket. Please retry.');
      return;
    }

    this.connecting = true;
    const ws = new WebSocket(buildVoiceWebSocketUrl(ticket));
    this.ws = ws;

    ws.onopen = () => {
      this.connecting = false;
      this.send({ type: 'start_session', language });
    };

    ws.onmessage = (msgEvent) => {
      try {
        const parsed = JSON.parse(String(msgEvent.data)) as VoiceServerEvent;
        callbacks.onEvent(parsed);
      } catch {
        callbacks.onError('Received malformed voice event from backend.');
      }
    };

    ws.onerror = () => {
      this.connecting = false;
      callbacks.onError('Unable to reach the server. Please try again in a moment.');
    };

    ws.onclose = (ev) => {
      this.connecting = false;
      this.ws = null;
      callbacks.onClose(ev.reason || `Connection closed (${ev.code})`);
    };
  }

  isOpen(): boolean {
    return this.ws !== null && this.ws.readyState === WebSocket.OPEN;
  }

  sendAudioChunk(data: string, mimeType = 'audio/pcm;rate=16000'): void {
    this.send({ type: 'audio_chunk', data, mimeType });
  }

  sendSpeechEnded(): void {
    this.send({ type: 'speech_ended' });
  }

  sendTextTurn(text: string): void {
    this.send({ type: 'text_input', text });
  }

  sendClarificationSelected(draftId: string, productId: string): void {
    this.send({ type: 'clarification_selected', draftId, productId });
  }

  sendInterrupt(): void {
    this.send({ type: 'interrupt' });
  }

  disconnect(): void {
    this.connecting = false;
    if (this.ws) {
      if (this.ws.readyState === WebSocket.OPEN) {
        this.send({ type: 'end_session' });
      }
      try {
        this.ws.close(1000, 'Client disconnected');
      } catch {
        // Ignore close errors
      }
      this.ws = null;
    }
  }

  private send(payload: Record<string, unknown>): void {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(payload));
    }
  }
}
