# VyaparVoice AI — Design System Specification

> **Source of Truth:** VyaparVoice AI Design System tokens and layout rules defined in this document and `frontend/tailwind.config.ts`.
> **Preservation Rule:** All screens and React components must faithfully implement the visual system, tokens, copy conventions, and layouts documented below rather than falling back to a generic enterprise dashboard.

---

## 1. Visual Theme & Atmosphere

**VyaparVoice AI** is a warm, trustworthy, voice-first mobile retail assistant designed for Indian kirana store owners, small retailers, and local distributors. Shopkeepers use it on Android phones and tablets in bright, busy retail environments—often one-handed.

- **Canvas & Contrast:** Crisp white (`#FFFFFF`) cards resting on a soft neutral-mint canvas (`#F7FAF8`) separated by `1px` `outline-variant` (`#BDC9C6`) hairlines rather than heavy drop shadows.
- **Primary Accent:** Deep **Vyapar Teal** (`#005C55` / `#0F766E`) anchors the prominent Voice Assistant microphone action, primary CTAs, active tabs, and bottom navigation state.
- **Secondary Accent:** Warm **Saffron Amber** (`#904D00` / container `#FFDCC3`) highlights pending *udhaar* (customer credit), low-stock alerts, and owner approval badges.
- **Voice & Content Strategy:**
  - Warm, respectful *munim* (trusted store accountant) tone in natural **Hindi, Hinglish, and English**.
  - Always use **Udhaar** (never "Accounts Receivable"), **Kirana / Store** (never "Tenant"), **Purchase Order / PO**, and **Approval**.
  - Action-oriented button labels naming the outcome (`Confirm ₹500 Payment`, `Approve Order`, `Bolke Record Karein`).
  - Sentence case for headings, labels, and assistant replies; Title Case for store names, customer names, and product titles.
  - All INR (`₹`) amounts use Indian comma grouping (`₹1,200`, `₹14,850`) and `tabular-nums`.

---

## 2. Color Tokens

### Semantic Status Tokens
| Token | Hex | On-Token | Container | On-Container | Usage |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `success` | `#15803D` | `#FFFFFF` | `#DCFCE7` | `#14532D` | Recorded payments, online dot, confirmed actions |
| `warning` | `#B45309` | `#FFFFFF` | `#FEF3C7` | `#78350F` | Low stock alerts, approval needed badges |
| `error` (light) | `#BA1A1A` | `#FFFFFF` | `#FFDAD6` | `#93000A` | Failed voice/AI actions, rejections |

### Light Theme Tokens (Default Active UI)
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

### Dark Theme Tokens
| Role | Token | Hex |
| :--- | :--- | :--- |
| Primary / Container | `dark-primary` / `dark-primary-container` | `#80D5CB` / `#0F766E` |
| On Primary / Container | `dark-on-primary` / `dark-on-primary-container` | `#003733` / `#A3FAEF` |
| Secondary / Container | `dark-secondary` / `dark-secondary-container` | `#FFB77D` / `#6E3900` |
| On Secondary / Container | `dark-on-secondary` / `dark-on-secondary-container` | `#4D2600` / `#FFDCC3` |
| Tertiary / Container | `dark-tertiary` / `dark-tertiary-container` | `#FFB598` / `#72361B` |
| Error / Container | `dark-error` / `dark-error-container` | `#FFB4AB` / `#93000A` |
| Background / Surface | `dark-background` / `dark-surface` | `#101414` |
| Surface Containers | `lowest` / `low` / `default` / `high` / `highest` | `#0B0F0E` / `#181C1C` / `#1C2020` / `#262B2A` / `#313635` |
| On Surface / Variant | `dark-on-surface` / `dark-on-surface-variant` | `#E0E3E1` / `#BDC9C6` |
| Outline / Variant | `dark-outline` / `dark-outline-variant` | `#889391` / `#3E4947` |

---

## 3. Typography

- **Display & Headings:** `Mulish` (`700`, `800`) — friendly, geometric clarity for store titles, KPI totals, and screen headings.
- **UI & Transcripts:** `Instrument Sans` (`400`, `500`, `600`, `700`) — transactional copy, Hinglish voice transcripts, buttons, and metadata.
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
| `lg` | `16px` | Primary cards (`card-elevated`, `card-action`, `card-interactive`) |
| `xl` | `24px` | Hero assistant surfaces / sheets |
| `full` | `9999px` | Primary buttons, search pill inputs, segmented tabs, status badges, floating mic button |

### Elevation & Depth
- Tonal layering (`#F7FAF8` canvas → `#FFFFFF` cards) + `1px` `outline-variant` (`#BDC9C6`) borders.
- Soft shadow (`shadow-md`) is reserved for floating dock elements—specifically the raised center Voice Assistant microphone button (`w-14 h-14 -mt-6`) and hero/confirmation action surfaces.

### Motion Tokens
| Token | Duration | Delay | Easing | Usage |
| :--- | :--- | :--- | :--- | :--- |
| `state-change` | `120ms` | `0ms` | `ease-out` | Button presses, tab switches, hover/active states |
| `surface-enter` | `240ms` | `0ms` | `cubic-bezier(0.2, 0, 0, 1)` | Voice listening rings, confirmation sheets |
| `surface-exit` | `160ms` | `0ms` | `cubic-bezier(0.3, 0, 1, 1)` | Sheet/modal dismissal |

Respect `prefers-reduced-motion` and animate only `transform`, `opacity`, and `color`.

---

## 5. Canonical Components

Standardized UI component patterns and Tailwind class recipes:
1. **Badge (`badge`)**
   - `badge-numeric`: `min-w-[24px] h-6 px-2 rounded-full bg-light-secondary text-light-on-secondary tabular-nums`
   - `badge-success`: `px-2.5 py-1 rounded-full bg-success-container text-on-success-container` + `check_circle` icon
   - `badge-warning`: `px-2.5 py-1 rounded-full bg-warning-container text-on-warning-container` + `warning` icon
   - `badge-error`: `px-2.5 py-1 rounded-full bg-light-error-container text-light-on-error-container` + `error` icon
   - `badge-dot`: `w-2.5 h-2.5 rounded-full bg-success` (`aria-label="Online"`)
2. **Button (`button`)**
   - `button-primary`: `min-h-[48px] px-6 py-3 rounded-full bg-light-primary text-light-on-primary hover:bg-light-primary-container active:scale-[0.98]`
   - `button-secondary`: `min-h-[48px] px-6 py-3 rounded-full bg-light-surface-container-lowest text-light-primary border border-light-outline-variant`
   - `button-primary-disabled`: `min-h-[48px] px-6 py-3 rounded-full bg-light-surface-container-high text-light-outline cursor-not-allowed`
   - `button-icon`: `w-11 h-11 rounded-full bg-light-surface-container-low text-light-on-surface`
   - `button-with-icon`: `min-h-[48px] px-5 py-3 rounded-full bg-light-primary text-light-on-primary gap-2`
   - `button-hero-inverted` (used on Home Dashboard teal hero card): white pill CTA (`bg-light-surface-container-lowest text-light-primary`)
3. **Card (`card`)**
   - `card-elevated`: `rounded-lg bg-light-surface-container-lowest border border-light-outline-variant p-4 flex flex-col gap-3`
   - `card-action`: `card-elevated` with header badge (`Approval Needed` / `Pending` / `Near Limit`) + `footer` dual action buttons (`Approve Order` / `Review` / `Record Payment` / `Remind`)
   - `card-interactive` / `card-interactive-2`: clickable row/KPI card with `hover:bg-light-surface-container-low` transition
4. **Input Field (`input-field`)**
   - `input-field-text`: `min-h-[48px] px-4 py-3 rounded-md bg-light-surface-container-lowest border border-light-outline-variant focus:border-light-primary focus:ring-1 focus:ring-light-primary`
   - `input-field-icon`: `min-h-[48px] pl-11 pr-4 py-3 rounded-full` search input with leading `search` Material Symbol
5. **Tabs (`tabs`)**
   - `tabs-horizontal`: pill-track segmented tabs (`p-1 rounded-full bg-light-surface-container border border-light-outline-variant`) with active pill `bg-light-primary text-light-on-primary`
   - `tabs-with-icon`: segmented tabs with `18px` Material Symbols (`edit_note` Drafts, `local_shipping` Ordered)

---

## 6. Responsive & Layout Rules

- **Primary Mobile Shell:** The primary mobile layout targets a `390px` phone width inside `<div class="min-h-screen max-w-md mx-auto flex flex-col bg-light-surface ...">`.
- **Desktop/Tablet Expansion (Design System Rule):** Keep the mobile-first single-column `max-w-md` shell as the core phone experience (or centered responsive shell / 2–3 column card grid at `md:`/`768px+` breakpoints per `DESIGN.md`: *"Fluid Grid on mobile (`390px` primary Android phone target, `16px` page margins, `12px` card gaps) that expands cleanly to a 2-column or 3-column grid on tablets (`768px+`)"*), without altering card anatomy, colors, typography, or minimum `48px` tap targets.
- **Sticky Top Shell & Fixed Bottom Navigation:**
  - Main hub screens (`Home Dashboard`, `Sales`, `Udhaar Ledger`, `Inventory`) include:
    - Sticky top header (`sticky top-0 z-30`): store badge (`storefront`, e.g., `Gupta Kirana`), greeting/subtitle, language chip (links to `Login / Store Setup`), and notification bell with numeric badge (`2` → `Approval Center`).
    - Fixed 5-column bottom navigation bar (`fixed bottom-0 left-0 right-0 max-w-md mx-auto z-30 grid grid-cols-5`, content `pb-24`):
      1. `Home` (`home`) → Home Dashboard
      2. `Sales` (`receipt_long`) → Sales
      3. Center raised FAB (`-mt-6 w-14 h-14 rounded-full bg-light-primary`) → Voice Assistant (`mic`)
      4. `Udhaar` (`menu_book`) → Udhaar Ledger
      5. `Stock` (`inventory_2`) → Inventory
  - Focused task/flow screens (`Login / Store Setup`, `Voice Assistant`, `Product Clarification`, `Transaction Confirmation`, `Purchase Orders`, `Approval Center`, `Activity & Analytics`) intentionally **omit** the bottom navigation bar and use a top back button (`arrow_back`) to prevent accidental navigation mid-flow.
