/**
 * Merges a streaming assistant transcript delta into an existing open bubble without
 * stripping meaningful leading/trailing word-boundary spaces or splitting subwords.
 */
export function mergeAssistantTranscriptDelta(
  existing: string,
  incoming: string,
  isFinal: boolean
): string {
  if (!existing) {
    const initial = incoming.replace(/^\s+/, '');
    return isFinal ? initial.trim() : initial;
  }

  if (!incoming) {
    return isFinal ? existing.trim() : existing;
  }

  // Handle pure whitespace deltas (e.g., " ") without collapsing or double-spacing
  if (/^\s+$/.test(incoming)) {
    const next = /\s$/.test(existing) ? existing : `${existing}${incoming}`;
    return isFinal ? next.trim() : next;
  }

  // Handle cumulative replacement strings from server without duplicating earlier text
  if (incoming.length >= existing.length && incoming.startsWith(existing)) {
    return isFinal ? incoming.trim() : incoming;
  }

  // Ignore shorter stale cumulative prefix replays
  if (existing.length > incoming.length && existing.startsWith(incoming) && !/^\s/.test(incoming)) {
    return isFinal ? existing.trim() : existing;
  }

  // Prevent exact repeated delta emissions (ignoring single-character tokens)
  if (incoming.length > 1 && existing.endsWith(incoming)) {
    return isFinal ? existing.trim() : existing;
  }

  const merged = `${existing}${incoming}`;
  return isFinal ? merged.trim() : merged;
}
