---
name: Vibrant Kineticism (Bio-Digital)
colors:
  surface: '#001806'
  surface-dim: '#001806'
  surface-bright: '#1b4125'
  surface-container-lowest: '#001204'
  surface-container-low: '#00210b'
  surface-container: '#00260d'
  surface-container-high: '#0a3117'
  surface-container-highest: '#173c21'
  on-surface: '#c2edc6'
  on-surface-variant: '#bdcab5'
  inverse-surface: '#c2edc6'
  inverse-on-surface: '#12371d'
  outline: '#889481'
  outline-variant: '#3e4a3a'
  surface-tint: '#6adf5b'
  primary: '#6adf5b'
  on-primary: '#003a02'
  primary-container: '#2ea628'
  on-primary-container: '#003201'
  inverse-primary: '#006e06'
  secondary: '#71dc8c'
  on-secondary: '#003917'
  secondary-container: '#00843f'
  on-secondary-container: '#e6ffe5'
  tertiary: '#00dbea'
  on-tertiary: '#00363b'
  tertiary-container: '#00a0ab'
  on-tertiary-container: '#002f33'
  error: '#ffb4ab'
  on-error: '#690005'
  error-container: '#93000a'
  on-error-container: '#ffdad6'
  primary-fixed: '#86fd74'
  primary-fixed-dim: '#6adf5b'
  on-primary-fixed: '#002201'
  on-primary-fixed-variant: '#005303'
  secondary-fixed: '#8df9a6'
  secondary-fixed-dim: '#71dc8c'
  on-secondary-fixed: '#00210b'
  on-secondary-fixed-variant: '#005225'
  tertiary-fixed: '#82f3ff'
  tertiary-fixed-dim: '#00dbea'
  on-tertiary-fixed: '#002022'
  on-tertiary-fixed-variant: '#004f55'
  background: '#001806'
  on-background: '#c2edc6'
  surface-variant: '#173c21'
typography:
  display-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 3.5rem
    fontWeight: '800'
    lineHeight: '1.1'
    letterSpacing: -0.04em
  headline-md:
    fontFamily: Plus Jakarta Sans
    fontSize: 2rem
    fontWeight: '700'
    lineHeight: '1.2'
  body-md:
    fontFamily: Manrope
    fontSize: 1rem
    fontWeight: '400'
    lineHeight: '1.6'
  label-md:
    fontFamily: Manrope
    fontSize: 0.875rem
    fontWeight: '600'
    lineHeight: '1.4'
rounded:
  sm: 0.5rem
  DEFAULT: 1rem
  md: 1.5rem
  lg: 2rem
  xl: 3rem
  full: 9999px
spacing:
  base: 8px
  xs: 4px
  sm: 12px
  md: 24px
  lg: 40px
  xl: 64px
---

# Design System Strategy: Vibrant Kineticism

## 1. Overview & Creative North Star
The Creative North Star for this design system is **"Vibrant Kineticism."** 

To capture the Gen Z spirit, we are moving away from the static, sterile "SaaS" aesthetic. This system is designed to feel alive, editorial, and deeply layered. We achieve this through a high-contrast dark-mode foundation where a desaturated "Mossy Neutral" (#59805f) serves as a sophisticated canvas for "Forest Green" and "Electric Cyan" to pulse. 

By utilizing intentional asymmetry, overlapping glass elements, and a massive typography scale, we break the traditional "grid-block" feel of mobile web. The goal is a digital experience that feels less like a utility and more like a high-end techno-organic brand: bold, confident, and unapologetically premium.

---

## 2. Colors & Tonal Architecture
The palette is built on the concept of **Luminous Depth.** Instead of using flat colors to separate content, we use light and transparency.

### The Core Identities
*   **Rentals Context:** Uses the **Secondary** range (`#0c8943` Jade Green). This represents the "Object" and "Fluidity."
*   **Tasks Context:** Uses the **Primary** range (`#018e0c` Forest Green). This represents "Action" and "Energy."
*   **Highlight Accent:** Uses the **Tertiary** range (`#09eafa` Electric Cyan) for interactive focal points and status indicators.

### The "No-Line" Rule
**Explicit Instruction:** Designers are prohibited from using 1px solid borders for sectioning or container definition. Boundaries must be defined solely through:
1.  **Background Color Shifts:** Placing a lighter neutral card against a darker base background.
2.  **Tonal Transitions:** Using subtle gradients to suggest the end of one zone and the start of another.

### Surface Hierarchy & Nesting
Treat the UI as physical layers of "Smart Glass."
*   **Base:** `surface` — The bottom-most organic dark layer.
*   **Sections:** `surface-container-low` — For large grouped areas.
*   **Cards:** `surface-container-highest` — For interactive focal points.

### The "Glass & Gradient" Rule
For premium components (Hero cards, CTAs), use **Glassmorphism**:
*   **Background:** `surface-variant` at 60% opacity.
*   **Blur:** `backdrop-filter: blur(20px)`.
*   **Signature Texture:** Apply a linear gradient from `primary` to `primary-dim` (Green) or `tertiary` to `tertiary-dim` (Cyan) at 15% opacity to give the glass a "tinted" soul.

---

## 3. Typography: Editorial Authority
We use a dual-font approach to balance "Hype" with "Utility."

*   **Display & Headlines:** **Plus Jakarta Sans.** This is our voice. Use `display-lg` (3.5rem) for hero moments. The tight tracking and bold weights create an editorial, high-impact presence.
*   **Body & Labels:** **Manrope.** Chosen for its modern, geometric readability on mobile screens. 

**Hierarchy Strategy:** 
Use extreme scale contrast. A `display-sm` headline paired with a `body-sm` caption creates a sophisticated, spacious feel that guides the eye better than a crowded, medium-sized layout.

---

## 4. Elevation & Depth: Tonal Layering
Traditional drop shadows are too "clean" for this system. We use **Ambient Depth.**

*   **The Layering Principle:** "Stack" your containers. A `surface-container-lowest` card sitting on a `surface-container-low` section creates a natural "recessed" look without a single shadow.
*   **Ambient Shadows:** For floating action buttons or modal layers, use a shadow with a `32px` blur, 8% opacity, using the `primary` green or `tertiary` cyan color as the shadow tint. This mimics light refracting through colored glass.
*   **The "Ghost Border" Fallback:** If a separation is required for accessibility, use the `outline-variant` token at **15% opacity**. It should be felt, not seen.

---

## 5. Components & Primitives

### Buttons: High-Contrast Impact
*   **Primary Action:** `full` rounding (pill-shape). Background uses a gradient from `primary` (#018e0c) to `primary-fixed-dim`. Text is `on-primary-fixed` for maximum "pop."
*   **Secondary (Rentals):** Same as above, but swapping `primary` for `secondary` (#0c8943 Jade).
*   **Tertiary:** No background. `label-md` weight text with an `outline-variant` ghost border (15% opacity).

### Cards & Marketplace Items
*   **Rule:** Forbid divider lines.
*   **Structure:** Use `1.5rem` (md) padding and `2rem` (rounded-lg) or `3rem` (rounded-xl) corner radius to match the high roundedness (3) setting.
*   **Visual Logic:** Rental cards use a subtle Jade glow in the top-right corner (5% opacity radial gradient). Task cards use a Forest Green glow.

### Input Fields
*   **Style:** Filled, not outlined. 
*   **Tokens:** Use `surface-container-highest` as the field background. 
*   **Active State:** Instead of a border change, use a `2px` bottom-only highlight in `primary` green or `tertiary` cyan depending on the context.

### Chips & Tags
*   **Status:** Use `full` rounding (pill). 
*   **Interaction:** Selection chips should "glow" when active, using the `surface-tint` to create a soft outer bloom.

### Navigation (Mobile Web)
*   **Tab Bar:** Use a glassmorphic bar (`surface` at 80% with blur). 
*   **Active Indicator:** Use a vertical "pill" indicator rather than a standard horizontal line to maintain the kinetic feel.

---

## 6. Do's and Don'ts

### Do
*   **Do** embrace negative space. If a screen feels crowded, increase the vertical spacing between containers using the `xl` (64px) scale.
*   **Do** use intentional asymmetry. Align a headline to the left but a sub-headline or CTA to the right to create visual "movement."
*   **Do** ensure high contrast for typography on dark backgrounds. Use `on-surface` for all primary text.

### Don't
*   **Don't** use pure black (#000000) for backgrounds. The Mossy Neutral base (#59805f) provides a more premium, "inked-organic" feel.
*   **Don't** use standard "Material Design" shadows. They feel dated. Stick to tonal layering and tinted ambient glows.
*   **Don't** mix the context colors. A "Rental" item must never use a Forest Green button. The color signal (Jade vs. Forest Green vs. Cyan) is the user's primary navigation signal.
*   **Don't** use 1px dividers. If you need to separate content, use a `16px` height gap or a subtle background color shift.