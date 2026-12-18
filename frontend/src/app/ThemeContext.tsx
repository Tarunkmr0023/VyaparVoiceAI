import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';

export const DEFAULT_THEME_COLOR = '#005C55';
export const DEFAULT_THEME_MODE: ThemeMode = 'light';
export const THEME_COLOR_STORAGE_KEY = 'vyaparvoice_theme_color';
export const THEME_MODE_STORAGE_KEY = 'vyaparvoice_theme_mode';

export type ThemeMode = 'light' | 'dark';

export interface ThemePreset {
  name: string;
  hex: string;
}

export const THEME_COLOR_PRESETS: readonly ThemePreset[] = [
  { name: 'Vyapar Teal', hex: '#005C55' },
  { name: 'Royal Blue', hex: '#1D4ED8' },
  { name: 'Deep Indigo', hex: '#4338CA' },
  { name: 'Royal Purple', hex: '#7E22CE' },
  { name: 'Crimson Red', hex: '#B91C1C' },
  { name: 'Marigold Orange', hex: '#C2410C' },
];

export interface ThemeCssVariables {
  primaryRgb: string;
  onPrimaryRgb: string;
  primaryContainerRgb: string;
  onPrimaryContainerRgb: string;
  inversePrimaryRgb: string;
}

const LIGHT_SURFACE_VARS: Record<string, string> = {
  '--color-success-rgb': '21 128 61',
  '--color-on-success-rgb': '255 255 255',
  '--color-success-container-rgb': '220 252 231',
  '--color-on-success-container-rgb': '20 83 45',
  '--color-warning-rgb': '180 83 9',
  '--color-on-warning-rgb': '255 255 255',
  '--color-warning-container-rgb': '254 243 199',
  '--color-on-warning-container-rgb': '120 53 15',
  '--color-secondary-rgb': '144 77 0',
  '--color-on-secondary-rgb': '255 255 255',
  '--color-secondary-container-rgb': '255 220 195',
  '--color-on-secondary-container-rgb': '77 38 0',
  '--color-tertiary-rgb': '127 64 37',
  '--color-on-tertiary-rgb': '255 255 255',
  '--color-tertiary-container-rgb': '255 219 206',
  '--color-on-tertiary-container-rgb': '55 14 0',
  '--color-error-rgb': '186 26 26',
  '--color-on-error-rgb': '255 255 255',
  '--color-error-container-rgb': '255 218 214',
  '--color-on-error-container-rgb': '147 0 10',
  '--color-background-rgb': '247 250 248',
  '--color-on-background-rgb': '24 28 28',
  '--color-surface-rgb': '247 250 248',
  '--color-surface-dim-rgb': '215 219 217',
  '--color-surface-bright-rgb': '255 255 255',
  '--color-surface-container-lowest-rgb': '255 255 255',
  '--color-surface-container-low-rgb': '241 244 243',
  '--color-surface-container-rgb': '235 239 237',
  '--color-surface-container-high-rgb': '229 233 231',
  '--color-surface-container-highest-rgb': '224 227 225',
  '--color-on-surface-rgb': '24 28 28',
  '--color-surface-variant-rgb': '217 229 226',
  '--color-on-surface-variant-rgb': '62 73 71',
  '--color-outline-rgb': '110 121 119',
  '--color-outline-variant-rgb': '189 201 198',
  '--color-inverse-surface-rgb': '45 49 48',
  '--color-inverse-on-surface-rgb': '238 241 240',
};

const DARK_SURFACE_VARS: Record<string, string> = {
  '--color-success-rgb': '74 222 128',
  '--color-on-success-rgb': '5 46 22',
  '--color-success-container-rgb': '20 83 45',
  '--color-on-success-container-rgb': '220 252 231',
  '--color-warning-rgb': '251 191 36',
  '--color-on-warning-rgb': '69 26 3',
  '--color-warning-container-rgb': '120 53 15',
  '--color-on-warning-container-rgb': '254 243 199',
  '--color-secondary-rgb': '251 146 60',
  '--color-on-secondary-rgb': '67 20 7',
  '--color-secondary-container-rgb': '92 43 10',
  '--color-on-secondary-container-rgb': '255 220 195',
  '--color-tertiary-rgb': '244 162 126',
  '--color-on-tertiary-rgb': '55 14 0',
  '--color-tertiary-container-rgb': '92 43 23',
  '--color-on-tertiary-container-rgb': '255 219 206',
  '--color-error-rgb': '248 113 113',
  '--color-on-error-rgb': '69 10 10',
  '--color-error-container-rgb': '127 29 29',
  '--color-on-error-container-rgb': '254 226 226',
  '--color-background-rgb': '15 20 19',
  '--color-on-background-rgb': '236 241 240',
  '--color-surface-rgb': '15 20 19',
  '--color-surface-dim-rgb': '11 15 14',
  '--color-surface-bright-rgb': '30 37 36',
  '--color-surface-container-lowest-rgb': '23 29 28',
  '--color-surface-container-low-rgb': '30 37 36',
  '--color-surface-container-rgb': '37 45 44',
  '--color-surface-container-high-rgb': '45 54 53',
  '--color-surface-container-highest-rgb': '53 63 61',
  '--color-on-surface-rgb': '236 241 240',
  '--color-surface-variant-rgb': '40 51 49',
  '--color-on-surface-variant-rgb': '182 196 193',
  '--color-outline-rgb': '136 150 147',
  '--color-outline-variant-rgb': '53 66 64',
  '--color-inverse-surface-rgb': '226 231 230',
  '--color-inverse-on-surface-rgb': '24 28 28',
};

export function normalizeHexColor(value: string | null | undefined): string | null {
  if (!value) return null;
  const trimmed = value.trim();
  const shortMatch = /^#?([0-9a-fA-F]{3})$/.exec(trimmed);
  if (shortMatch) {
    const [r, g, b] = shortMatch[1].split('');
    return `#${r}${r}${g}${g}${b}${b}`.toUpperCase();
  }
  const fullMatch = /^#?([0-9a-fA-F]{6})$/.exec(trimmed);
  if (fullMatch) {
    return `#${fullMatch[1].toUpperCase()}`;
  }
  return null;
}

function hexToRgbTuple(hex: string): [number, number, number] {
  const clean = hex.replace('#', '');
  return [
    parseInt(clean.slice(0, 2), 16),
    parseInt(clean.slice(2, 4), 16),
    parseInt(clean.slice(4, 6), 16),
  ];
}

function relativeLuminance([r, g, b]: [number, number, number]): number {
  const channel = (c: number) => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
}

function mixRgb(
  base: [number, number, number],
  target: [number, number, number],
  ratio: number
): [number, number, number] {
  return [
    Math.round(base[0] + (target[0] - base[0]) * ratio),
    Math.round(base[1] + (target[1] - base[1]) * ratio),
    Math.round(base[2] + (target[2] - base[2]) * ratio),
  ];
}

export function computeThemeCssVariables(hex: string): ThemeCssVariables {
  const normalized = normalizeHexColor(hex) ?? DEFAULT_THEME_COLOR;
  if (normalized === DEFAULT_THEME_COLOR) {
    return {
      primaryRgb: '0 92 85',
      onPrimaryRgb: '255 255 255',
      primaryContainerRgb: '15 118 110',
      onPrimaryContainerRgb: '255 255 255',
      inversePrimaryRgb: '128 213 203',
    };
  }

  const rgb = hexToRgbTuple(normalized);
  const lum = relativeLuminance(rgb);
  const isBright = lum > 0.42;
  const darkInk: [number, number, number] = [24, 28, 28];
  const whiteInk: [number, number, number] = [255, 255, 255];

  const onPrimary = isBright ? darkInk : whiteInk;
  const containerRgb = isBright ? mixRgb(rgb, darkInk, 0.14) : mixRgb(rgb, whiteInk, 0.14);
  const onContainer = relativeLuminance(containerRgb) > 0.42 ? darkInk : whiteInk;
  const inverseRgb = isBright ? mixRgb(rgb, darkInk, 0.52) : mixRgb(rgb, whiteInk, 0.56);

  return {
    primaryRgb: `${rgb[0]} ${rgb[1]} ${rgb[2]}`,
    onPrimaryRgb: `${onPrimary[0]} ${onPrimary[1]} ${onPrimary[2]}`,
    primaryContainerRgb: `${containerRgb[0]} ${containerRgb[1]} ${containerRgb[2]}`,
    onPrimaryContainerRgb: `${onContainer[0]} ${onContainer[1]} ${onContainer[2]}`,
    inversePrimaryRgb: `${inverseRgb[0]} ${inverseRgb[1]} ${inverseRgb[2]}`,
  };
}

export function applyThemeToDocument(hex: string, mode: ThemeMode): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  root.classList.toggle('dark', mode === 'dark');

  const vars = computeThemeCssVariables(hex);
  const style = root.style;
  style.setProperty('--color-primary-rgb', vars.primaryRgb);
  style.setProperty('--color-on-primary-rgb', vars.onPrimaryRgb);
  style.setProperty('--color-primary-container-rgb', vars.primaryContainerRgb);
  style.setProperty('--color-on-primary-container-rgb', vars.onPrimaryContainerRgb);
  style.setProperty('--color-inverse-primary-rgb', vars.inversePrimaryRgb);

  const surfaceVars = mode === 'dark' ? DARK_SURFACE_VARS : LIGHT_SURFACE_VARS;
  for (const [key, value] of Object.entries(surfaceVars)) {
    style.setProperty(key, value);
  }
}

export function applyThemeColorToDocument(hex: string): void {
  applyThemeToDocument(hex, readStoredThemeMode());
}

function readStoredThemeColor(): string {
  try {
    if (typeof window !== 'undefined' && window.localStorage && typeof window.localStorage.getItem === 'function') {
      const saved = normalizeHexColor(window.localStorage.getItem(THEME_COLOR_STORAGE_KEY));
      if (saved) return saved;
    }
  } catch {
    // Ignore storage access errors
  }
  return DEFAULT_THEME_COLOR;
}

function readStoredThemeMode(): ThemeMode {
  try {
    if (typeof window !== 'undefined' && window.localStorage && typeof window.localStorage.getItem === 'function') {
      const saved = window.localStorage.getItem(THEME_MODE_STORAGE_KEY);
      if (saved === 'dark') return 'dark';
    }
  } catch {
    // Ignore storage access errors
  }
  return DEFAULT_THEME_MODE;
}

function persistThemeColor(hex: string): void {
  try {
    if (typeof window !== 'undefined' && window.localStorage) {
      if (hex === DEFAULT_THEME_COLOR && typeof window.localStorage.removeItem === 'function') {
        window.localStorage.removeItem(THEME_COLOR_STORAGE_KEY);
      } else if (typeof window.localStorage.setItem === 'function') {
        window.localStorage.setItem(THEME_COLOR_STORAGE_KEY, hex);
      }
    }
  } catch {
    // Ignore storage access errors
  }
}

function persistThemeMode(mode: ThemeMode): void {
  try {
    if (typeof window !== 'undefined' && window.localStorage) {
      if (mode === DEFAULT_THEME_MODE && typeof window.localStorage.removeItem === 'function') {
        window.localStorage.removeItem(THEME_MODE_STORAGE_KEY);
      } else if (typeof window.localStorage.setItem === 'function') {
        window.localStorage.setItem(THEME_MODE_STORAGE_KEY, mode);
      }
    }
  } catch {
    // Ignore storage access errors
  }
}

interface ThemeContextValue {
  themeColor: string;
  setThemeColor: (hex: string) => void;
  resetThemeColor: () => void;
  isCustomTheme: boolean;
  themeMode: ThemeMode;
  setThemeMode: (mode: ThemeMode) => void;
  toggleThemeMode: () => void;
  isDarkMode: boolean;
}

const ThemeContext = createContext<ThemeContextValue>({
  themeColor: DEFAULT_THEME_COLOR,
  setThemeColor: () => {},
  resetThemeColor: () => {},
  isCustomTheme: false,
  themeMode: DEFAULT_THEME_MODE,
  setThemeMode: () => {},
  toggleThemeMode: () => {},
  isDarkMode: false,
});

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [themeColor, setThemeColorState] = useState<string>(() => readStoredThemeColor());
  const [themeMode, setThemeModeState] = useState<ThemeMode>(() => readStoredThemeMode());

  useEffect(() => {
    applyThemeToDocument(themeColor, themeMode);
  }, [themeColor, themeMode]);

  const setThemeColor = useCallback(
    (nextHex: string) => {
      const normalized = normalizeHexColor(nextHex);
      if (!normalized) return;
      setThemeColorState(normalized);
      persistThemeColor(normalized);
      applyThemeToDocument(normalized, themeMode);
    },
    [themeMode]
  );

  const resetThemeColor = useCallback(() => {
    setThemeColorState(DEFAULT_THEME_COLOR);
    persistThemeColor(DEFAULT_THEME_COLOR);
    applyThemeToDocument(DEFAULT_THEME_COLOR, themeMode);
  }, [themeMode]);

  const setThemeMode = useCallback(
    (nextMode: ThemeMode) => {
      setThemeModeState(nextMode);
      persistThemeMode(nextMode);
      applyThemeToDocument(themeColor, nextMode);
    },
    [themeColor]
  );

  const toggleThemeMode = useCallback(() => {
    setThemeMode(themeMode === 'dark' ? 'light' : 'dark');
  }, [setThemeMode, themeMode]);

  return (
    <ThemeContext.Provider
      value={{
        themeColor,
        setThemeColor,
        resetThemeColor,
        isCustomTheme: themeColor !== DEFAULT_THEME_COLOR,
        themeMode,
        setThemeMode,
        toggleThemeMode,
        isDarkMode: themeMode === 'dark',
      }}
    >
      {children}
    </ThemeContext.Provider>
  );
}

export function useTheme() {
  return useContext(ThemeContext);
}
