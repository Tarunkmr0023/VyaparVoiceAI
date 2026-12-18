import type { LanguageOption } from '../types/api';

const inrFormatter = new Intl.NumberFormat('en-IN', {
  minimumFractionDigits: 0,
  maximumFractionDigits: 2,
});

export function formatInr(amount: number | null | undefined): string {
  if (amount === null || amount === undefined || Number.isNaN(amount)) {
    return '₹0';
  }
  return `₹${inrFormatter.format(amount)}`;
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) {
    return '—';
  }
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return '—';
  }
  return new Intl.DateTimeFormat('en-IN', {
    day: '2-digit',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date);
}

export const VOICE_LANGUAGES: readonly LanguageOption[] = [
  { code: 'hinglish', label: 'Hinglish' },
  { code: 'hi', label: 'हिंदी (Hindi)' },
  { code: 'en', label: 'English' },
  { code: 'pa', label: 'ਪੰਜਾਬੀ (Punjabi)' },
  { code: 'gu', label: 'ગુજરાતી (Gujarati)' },
  { code: 'mr', label: 'मराठी (Marathi)' },
  { code: 'bn', label: 'বাংলা (Bengali)' },
  { code: 'ta', label: 'தமிழ் (Tamil)' },
  { code: 'te', label: 'తెలుగు (Telugu)' },
  { code: 'kn', label: 'ಕನ್ನಡ (Kannada)' },
  { code: 'ml', label: 'മലയാളം (Malayalam)' },
];

export function languageDisplayLabel(
  lang: string | undefined,
  options: readonly LanguageOption[] = VOICE_LANGUAGES
): string {
  const normalized = lang?.trim().toLowerCase();
  const matched = options.find((item) => item.code.toLowerCase() === normalized);
  return matched ? matched.label : 'Hinglish';
}

export function createIdempotencyKey(prefix = 'vv'): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export const TEN_DIGIT_PHONE_ERROR =
  'Phone number must be exactly 10 digits without +91 or any prefix.';

export function parseOptionalTenDigitPhone(
  raw: string
): { valid: true; phone: string | undefined } | { valid: false; error: string } {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { valid: true, phone: undefined };
  }
  if (!/^\d{10}$/.test(trimmed)) {
    return { valid: false, error: TEN_DIGIT_PHONE_ERROR };
  }
  return { valid: true, phone: trimmed };
}

export function getLocalTodayIsoRange(referenceDate: Date = new Date()): {
  from: string;
  to: string;
  timeZone: string;
} {
  const start = new Date(
    referenceDate.getFullYear(),
    referenceDate.getMonth(),
    referenceDate.getDate(),
    0,
    0,
    0,
    0
  );
  const end = new Date(
    referenceDate.getFullYear(),
    referenceDate.getMonth(),
    referenceDate.getDate(),
    23,
    59,
    59,
    999
  );
  const timeZone =
    typeof Intl !== 'undefined' && typeof Intl.DateTimeFormat === 'function'
      ? Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Kolkata'
      : 'Asia/Kolkata';
  return {
    from: start.toISOString(),
    to: end.toISOString(),
    timeZone,
  };
}
