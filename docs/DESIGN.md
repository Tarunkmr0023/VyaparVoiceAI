# VyaparVoice AI — Design System Specification

> **Source of Truth:** Visual tokens and Tailwind utility scales defined in `frontend/tailwind.config.ts` and `frontend/src/styles/index.css`.
> **Preservation Rule:** All screens and React components implement this kirana-focused visual system, currency/number formatting, and bilingual Hinglish copy conventions rather than generic enterprise templates.

---

## 1. Visual Theme & Atmosphere

**VyaparVoice AI** is a warm, trustworthy, voice-first mobile retail assistant designed for Indian kirana store owners, small retailers, and local distributors. Shopkeepers use it on Android phones, tablets, and desktop counters—often one-handed.

- **Canvas & Contrast:** Crisp white (`#FFFFFF`) cards resting on a soft neutral-mint canvas (`#F7FAF8`) separated by `1px` `outline-variant` (`#BDC9C6`) hairlines rather than heavy drop shadows.
- **Primary Accent:** Deep **Vyapar Teal** (`#005C55` / `#0F766E`) anchors the Voice Assistant microphone action, primary CTAs, active tabs, and navigation highlights.
- **Secondary Accent:** Warm **Saffron Amber** (`#904D00` / container `#FFDCC3`) highlights pending *udhaar* (customer credit), low-stock alerts, and owner approval badges.
- **Voice & Content Strategy:**
  - Warm, respectful *munim* (store accountant) tone in natural **Hindi, Hinglish, and English**.
  - Always use **Udhaar** (never "Accounts Receivable"), **Kirana / Store** (never "Tenant"), **Purchase Order / PO**, and **Approval**.
  - Action-oriented button labels naming the outcome (`Confirm ₹500 Payment`, `Approve Order`, `Start Live Voice`).
  - Sentence case for headings, labels, and assistant replies; Title Case for store names, customer names, and product titles.
  - All INR (`₹`) amounts use Indian comma grouping (`en-IN`, e.g., `₹1,200`, `₹14,850`) and `tabular-nums`.

---

## 2. Color Tokens

Defined in `frontend/tailwind.config.ts`:

### Semantic Status Tokens
| Token | Hex | On-Token | Container | On-Container | Usage |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `success` | `#15803D` | `#FFFFFF` | `#DCFCE7` | `#14532D` | Recorded payments, online dot, confirmed actions |
| `warning` | `#B45309` | `#FFFFFF` | `#FEF3C7` | `#78350F` | Low stock alerts, approval needed badges |
| `light-error` | `#BA1A1A` | `#FFFFFF` | `#FFDAD6` | `#93000A` | Failed voice/AI actions, out-of-stock alerts, rejections |

### Active Light Theme Tokens
| Role | Token | Hex |
| :--- | :--- | :--- |
| Primary | `light-primary` | `#005C55` |
| On Primary | `light-on-primary` | `#FFFFFF` |
| Primary Container | `light-primary-container` | `#0F766E` |
| On Primary Container | `light-on-primary-container` | `#FFFFFF` |
| Secondary | `light-secondary` | `#904D00` |
| On Secondary | `light-on-secondary` | `#FFFFFF` |
| Secondary Container | `light-secondary-container` | `#FFDCC3` |
| On Secondary Container | `light-on-secondary-container` | `#4D2600` |
| Tertiary | `light-tertiary` | `#7F4025` |
| On Tertiary | `light-on-tertiary` | `#FFFFFF` |
| Tertiary Container | `light-tertiary-container` | `#FFDBCE` |
| On Tertiary Container | `light-on-tertiary-container` | `#370E00` |
| Background | `light-background` | `#F7FAF8` |
| On Background | `light-on-background` | `#181C1C` |
| Surface | `light-surface` | `#F7FAF8` |
| Surface Dim | `light-surface-dim` | `#D7DBD9` |
| Surface Bright | `light-surface-bright` | `#FFFFFF` |
| Surface Container Lowest | `light-surface-container-lowest` | `#FFFFFF` |
| Surface Container Low | `light-surface-container-low` | `#F1F4F3` |
| Surface Container | `light-surface-container` | `#EBEFED` |
| Surface Container High | `light-surface-container-high` | `#E5E9E7` |
| Surface Container Highest | `light-surface-container-highest` | `#E0E3E1` |
| Surface Variant | `light-surface-variant` | `#D9E5E2` |
| On Surface | `light-on-surface` | `#181C1C` |
| On Surface Variant | `light-on-surface-variant` | `#3E4947` |
| Outline | `light-outline` | `#6E7977` |
| Outline Variant | `light-outline-variant` | `#BDC9C6` |
| Inverse Surface | `light-inverse-surface` | `#2D3130` |
| Inverse On Surface | `light-inverse-on-surface` | `#EEF1F0` |
| Inverse Primary | `light-inverse-primary` | `#80D5CB` |

---

## 3. Typography

Loaded via Google Fonts in `frontend/index.html` and configured in `frontend/tailwind.config.ts`:
- **Display & Headings:** `Mulish` (`700`, `800`) — store titles, KPI totals, and screen headings.
- **UI & Transcripts:** `Instrument Sans` (`400`, `500`, `600`, `700`) — transactional copy, Hinglish transcripts, buttons, and metadata.
- **Code, SKUs & Telemetry:** `Spline Sans Mono` (`500`) — SKU codes (`SKU-1042`), order codes (`PO-204`), and AI latency/cost values (`280ms`, `₹0.18`).
- **Icons:** `Material Symbols Outlined` (`wght 100..700, FILL 0..1`).

| Token | Font Family | Size | Weight | Line Height | Letter Spacing |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `display-lg` | `Mulish` | `40px` | `800` | `46px` | `-0.5px` |
| `display-lg-mobile` | `Mulish` | `30px` | `800` | `36px` | `-0.25px` |
| `headline-lg` | `Mulish` | `28px` | `700` | `34px` | `-0.25px` |
| `headline-lg-mobile` | `Mulish` | `22px` | `700` | `28px` | `-0.15px` |
| `headline-md` | `Mulish` | `18px` | `700` | `24px` | `0px` |
| `title-md` | `Instrument Sans` | `16px` | `600` | `22px` | `0px` |
| `body-lg` | `Instrument Sans` | `16px` | `400` | `24px` | `0px` |
| `body-md` | `Instrument Sans` | `14px` | `400` | `20px` | `0px` |
| `label-lg` | `Instrument Sans` | `14px` | `600` | `20px` | `0.1px` |
| `label-sm` | `Instrument Sans` | `12px` | `600` | `16px` | `0.2px` |
| `mono-sm` | `Spline Sans Mono` | `12px` | `500` | `16px` | `0px` |

---

## 4. Spacing, Shapes, Elevation & Motion

### Spacing Scale (`8px` Base Rhythm)
| Token | Value | Usage |
| :--- | :--- | :--- |
| `gutter-xs` | `4px` | Tight icon-label pairs |
| `gutter-sm` | `8px` | Inner badge/chip spacing |
| `gutter-md` | `12px` | Card gaps (`gap-3`) |
| `gutter-lg` / `page-margin` | `16px` | Horizontal screen margins (`px-4`), card padding (`p-4`) |
| `gutter-xl` | `24px` | Major group spacing (`gap-6`) |
| `section` | `32px` | Section separation |

### Border Radii
| Token | Value | Usage |
| :--- | :--- | :--- |
| `sm` | `6px` | Compact chips / micro containers |
| `DEFAULT` | `10px` | General containers |
| `md` | `12px` | Text inputs and secondary tiles |
| `lg` | `16px` | Primary cards (`rounded-lg bg-light-surface-container-lowest border`) |
| `xl` | `24px` | Hero assistant surfaces / sheets |
| `full` | `9999px` | Primary pill buttons, search inputs, segmented tabs, status badges, floating mic button |

### Elevation & Depth
- Tonal layering (`#F7FAF8` canvas → `#FFFFFF` cards) + `1px` `outline-variant` (`#BDC9C6`) borders.
- Soft shadow is reserved for floating dock elements—specifically the raised center Voice Assistant microphone button (`w-14 h-14 -mt-6`) on mobile.

### Motion Tokens
| Token | Duration | Delay | Easing | Usage |
| :--- | :--- | :--- | :--- | :--- |
| `state-change` | `120ms` | `0ms` | `ease-out` | Button presses, tab switches, hover/active states |
| `surface-enter` | `240ms` | `0ms` | `cubic-bezier(0.2, 0, 0, 1)` | Voice listening indicators, confirmation banners |
| `surface-exit` | `160ms` | `0ms` | `cubic-bezier(0.3, 0, 1, 1)` | Dismissal transitions |

Respect `prefers-reduced-motion` and animate only `transform`, `opacity`, and `color`.

---

## 5. Canonical Component Patterns

1. **Badges (`StatusBadge.tsx`):** Pill badges (`rounded-full`, `neutral`, `primary`, `warning`, `success`, `error`) with optional leading Material Symbol (`14px`) and numeric notification counters (`tabular-nums`).
2. **State Banners (`StateBanner.tsx`):** `LoadingCard`, `ErrorBanner` (with optional retry), `SuccessBanner`, and `EmptyStateCard`.
3. **Buttons:** Minimum `44px`–`48px` tap targets (`rounded-full`) for primary teal CTAs (`bg-light-primary text-light-on-primary`), secondary outlined pills (`bg-light-surface-container-lowest border border-light-outline-variant`), and icon action buttons (`w-11 h-11`).
4. **Inputs & Search:** `min-h-[48px]` inputs (`rounded-md` for forms, `rounded-full` with leading `search` icon for catalog/customer search).
5. **Segmented Filter Tabs:** Pill-track containers (`rounded-full bg-light-surface-container border p-1`) with active pill `bg-light-primary text-light-on-primary` (used in Inventory `All Items` / `Low Stock` / `Out of Stock`, Sales status/mode filters, and Udhaar Credit/Payment switcher).

---

## 6. Responsive & Layout Rules

- **Mobile-First + Responsive Desktop Shell (`AppShell.tsx`):**
  - On viewports `< md`, screens render inside a `max-w-md mx-auto` single-column shell with sticky header and fixed 5-slot bottom navigation bar (`Home`, `Sales`, raised center `Voice` FAB, `Udhaar`, `Stock`) on main hub pages.
  - On `md+` screens, `AppShell` adapts cleanly to a centered `md:max-w-6xl` 2-column layout (`240px` sticky left navigation rail + fluid main content canvas), supporting split list/detail views on Inventory, Udhaar, and Sales.
- **Focused Task Screens:** `/login`, `/register`, `/setup`, `/voice`, `/voice/clarify`, `/voice/confirm`, `/purchase-orders`, `/approvals`, and `/activity` omit the bottom navigation bar and use a `FlowHeader` back button (`arrow_back`) or contextual header to prevent accidental navigation mid-flow.
