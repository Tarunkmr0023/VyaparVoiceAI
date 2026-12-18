import { useId, useState } from 'react';

interface PasswordInputProps {
  label: string;
  name?: string;
  autoComplete?: string;
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
}

export function PasswordInput({
  label,
  name = 'password',
  autoComplete,
  value,
  onChange,
  placeholder,
}: PasswordInputProps) {
  const inputId = useId();
  const [visible, setVisible] = useState(false);

  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={inputId} className="font-label text-label-lg text-light-on-surface">
        {label}
      </label>
      <div className="relative flex items-center">
        <input
          id={inputId}
          type={visible ? 'text' : 'password'}
          name={name}
          autoComplete={autoComplete}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          placeholder={placeholder}
          className="w-full min-h-[48px] pl-4 pr-12 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant text-body-lg text-light-on-surface"
        />
        <button
          type="button"
          onClick={() => setVisible((prev) => !prev)}
          aria-label={visible ? 'Mask typed input' : 'Reveal typed input'}
          aria-pressed={visible}
          title={visible ? 'Hide password' : 'Show password'}
          className="absolute right-1.5 min-w-[40px] min-h-[40px] px-2 rounded-md text-light-on-surface-variant hover:bg-light-surface-container flex items-center justify-center transition-colors duration-state-change"
        >
          <span className="material-symbols-outlined text-[20px]" aria-hidden="true">
            {visible ? 'visibility_off' : 'visibility'}
          </span>
        </button>
      </div>
    </div>
  );
}
