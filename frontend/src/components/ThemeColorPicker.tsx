import { useState } from 'react';
import {
  DEFAULT_THEME_COLOR,
  THEME_COLOR_PRESETS,
  useTheme,
} from '../app/ThemeContext';

interface ThemeModeToggleProps {
  variant?: 'icon' | 'sidebar' | 'pill';
}

export function ThemeModeToggle({ variant = 'icon' }: ThemeModeToggleProps) {
  const { isDarkMode, toggleThemeMode } = useTheme();
  const label = isDarkMode ? 'Switch to light mode' : 'Switch to dark mode';

  if (variant === 'sidebar') {
    return (
      <button
        type="button"
        role="switch"
        aria-checked={isDarkMode}
        aria-label="Toggle dark mode"
        onClick={toggleThemeMode}
        className="w-full min-h-[44px] px-4 py-2 rounded-lg bg-light-surface-container-lowest border border-light-outline-variant flex items-center justify-between gap-2 font-label text-label-lg text-light-on-surface-variant hover:bg-light-surface-container-low transition-colors duration-state-change"
      >
        <span className="flex items-center gap-2">
          <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
            {isDarkMode ? 'dark_mode' : 'light_mode'}
          </span>
          <span>{isDarkMode ? 'Dark Mode' : 'Light Mode'}</span>
        </span>
        <span
          aria-hidden="true"
          className={`w-9 h-5 rounded-full p-0.5 transition-colors flex items-center ${
            isDarkMode ? 'bg-light-primary justify-end' : 'bg-light-outline-variant justify-start'
          }`}
        >
          <span className="w-4 h-4 rounded-full bg-light-surface-container-lowest shadow-sm" />
        </span>
      </button>
    );
  }

  if (variant === 'pill') {
    return (
      <button
        type="button"
        role="switch"
        aria-checked={isDarkMode}
        aria-label="Toggle dark mode"
        onClick={toggleThemeMode}
        className="inline-flex items-center gap-2 min-h-[38px] px-3.5 py-1.5 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm text-light-on-surface hover:bg-light-surface-container transition-colors duration-state-change"
      >
        <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
          {isDarkMode ? 'dark_mode' : 'light_mode'}
        </span>
        <span>{isDarkMode ? 'Dark Mode' : 'Light Mode'}</span>
      </button>
    );
  }

  return (
    <button
      type="button"
      role="switch"
      aria-checked={isDarkMode}
      aria-label={label}
      title={label}
      onClick={toggleThemeMode}
      className="inline-flex items-center justify-center w-10 h-10 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface hover:bg-light-surface-container transition-colors duration-state-change"
    >
      <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
        {isDarkMode ? 'light_mode' : 'dark_mode'}
      </span>
    </button>
  );
}

interface ThemeColorPickerProps {
  variant?: 'inline' | 'popover' | 'sidebar';
}

export function ThemeColorPicker({ variant = 'inline' }: ThemeColorPickerProps) {
  const { themeColor, setThemeColor, resetThemeColor, isCustomTheme } = useTheme();
  const [open, setOpen] = useState(false);

  const controls = (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-2">
        {THEME_COLOR_PRESETS.map((preset) => {
          const active = themeColor.toUpperCase() === preset.hex.toUpperCase();
          return (
            <button
              key={preset.hex}
              type="button"
              aria-label={`Use ${preset.name} theme (${preset.hex})`}
              aria-pressed={active}
              title={preset.name}
              onClick={() => setThemeColor(preset.hex)}
              style={{ backgroundColor: preset.hex }}
              className={`w-7 h-7 rounded-full border-2 transition-transform ${
                active ? 'border-light-on-surface scale-110 ring-2 ring-offset-1 ring-light-primary' : 'border-white shadow-sm hover:scale-105'
              }`}
            />
          );
        })}

        <label className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full bg-light-surface-container-low border border-light-outline-variant cursor-pointer">
          <input
            type="color"
            aria-label="Choose custom website theme color"
            value={themeColor}
            onChange={(e) => setThemeColor(e.target.value)}
            className="w-6 h-6 p-0 border-0 bg-transparent cursor-pointer rounded-full"
          />
          <span className="font-mono text-mono-sm text-light-on-surface uppercase">{themeColor}</span>
        </label>

        {isCustomTheme ? (
          <button
            type="button"
            onClick={resetThemeColor}
            aria-label="Reset website theme color"
            className="min-h-[30px] px-2.5 rounded-full bg-light-surface-container-low border border-light-outline-variant font-label text-label-sm text-light-on-surface-variant hover:text-light-on-surface"
          >
            Reset ({DEFAULT_THEME_COLOR})
          </button>
        ) : null}
      </div>
    </div>
  );

  if (variant === 'inline') {
    return (
      <div className="flex flex-col gap-1.5">
        <div className="flex items-center justify-between gap-2 flex-wrap">
          <span className="font-label text-label-md text-light-on-surface">Website theme &amp; color</span>
          <ThemeModeToggle variant="pill" />
        </div>
        {controls}
      </div>
    );
  }

  return (
    <div className="relative">
      {variant === 'sidebar' ? (
        <button
          type="button"
          onClick={() => setOpen((v) => !v)}
          aria-expanded={open}
          aria-label="Website theme color"
          className="w-full min-h-[44px] px-4 py-2 rounded-lg bg-light-surface-container-lowest border border-light-outline-variant flex items-center justify-between gap-2 font-label text-label-lg text-light-on-surface-variant hover:bg-light-surface-container-low transition-colors duration-state-change"
        >
          <span className="flex items-center gap-2">
            <span
              className="w-4 h-4 rounded-full border border-light-outline-variant shrink-0"
              style={{ backgroundColor: themeColor }}
              aria-hidden="true"
            />
            <span>Theme Color</span>
          </span>
          <span className="material-symbols-outlined text-[18px]" aria-hidden="true">
            palette
          </span>
        </button>
      ) : (
        <button
          type="button"
          onClick={() => setOpen((v) => !v)}
          aria-expanded={open}
          aria-label="Website theme color"
          title="Change website color"
          className="inline-flex items-center justify-center w-10 h-10 rounded-full bg-light-surface-container-low border border-light-outline-variant text-light-on-surface hover:bg-light-surface-container transition-colors duration-state-change"
        >
          <span
            className="w-5 h-5 rounded-full border border-white shadow-sm"
            style={{ backgroundColor: themeColor }}
            aria-hidden="true"
          />
        </button>
      )}

      {open ? (
        <div
          role="dialog"
          aria-label="Choose website theme color"
          className={`z-50 mt-2 w-72 rounded-lg bg-light-surface-container-lowest border border-light-outline-variant shadow-lg p-3 flex flex-col gap-2 ${
            variant === 'sidebar' ? 'left-0 bottom-12 absolute' : 'right-0 top-11 absolute'
          }`}
        >
          <div className="flex items-center justify-between gap-2">
            <span className="font-label text-label-lg text-light-on-surface">Website Theme Color</span>
            <button
              type="button"
              aria-label="Close color picker"
              onClick={() => setOpen(false)}
              className="w-7 h-7 rounded-full bg-light-surface-container-low flex items-center justify-center"
            >
              <span className="material-symbols-outlined text-[16px]" aria-hidden="true">
                close
              </span>
            </button>
          </div>
          {controls}
        </div>
      ) : null}
    </div>
  );
}
