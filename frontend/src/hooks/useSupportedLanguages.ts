import { useEffect, useState } from 'react';
import { authApi } from '../services/vyaparApi';
import type { LanguageOption } from '../types/api';
import { VOICE_LANGUAGES } from '../utils/format';

function isValidLanguageOptions(data: unknown): data is LanguageOption[] {
  return (
    Array.isArray(data) &&
    data.length > 0 &&
    data.every(
      (item) =>
        Boolean(item) &&
        typeof item === 'object' &&
        typeof (item as LanguageOption).code === 'string' &&
        (item as LanguageOption).code.trim().length > 0 &&
        typeof (item as LanguageOption).label === 'string'
    )
  );
}

/**
 * Loads authoritative supported language options from backend SupportedLanguages.java
 * (/api/v1/auth/languages), falling back safely to VOICE_LANGUAGES if unavailable.
 */
export function useSupportedLanguages() {
  const [languages, setLanguages] = useState<readonly LanguageOption[]>(VOICE_LANGUAGES);

  useEffect(() => {
    let cancelled = false;
    authApi
      .languages()
      .then((res) => {
        if (!cancelled && isValidLanguageOptions(res)) {
          setLanguages(
            res.map((item) => ({
              code: item.code.trim().toLowerCase(),
              label: item.label,
            }))
          );
        }
      })
      .catch(() => {
        // Keep VOICE_LANGUAGES fallback silently so registration/settings remain usable offline
      });
    return () => {
      cancelled = true;
    };
  }, []);

  function normalizeSupportedCode(code: string | undefined): string {
    const normalized = code?.trim().toLowerCase();
    if (normalized && languages.some((item) => item.code === normalized)) {
      return normalized;
    }
    return languages[0]?.code ?? 'hinglish';
  }

  return {
    languages,
    normalizeSupportedCode,
  };
}
