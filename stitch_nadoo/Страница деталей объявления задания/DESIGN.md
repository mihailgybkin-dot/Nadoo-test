---
name: Neon Glade
colors:
  surface: '#0c1511'
  surface-dim: '#0c1511'
  surface-bright: '#323b36'
  surface-container-lowest: '#07100c'
  surface-container-low: '#141d19'
  surface-container: '#18221d'
  surface-container-high: '#232c27'
  surface-container-highest: '#2d3732'
  on-surface: '#dbe5de'
  on-surface-variant: '#b9cbbf'
  inverse-surface: '#dbe5de'
  inverse-on-surface: '#29322e'
  outline: '#84958a'
  outline-variant: '#3a4a42'
  surface-tint: '#00e1a1'
  primary: '#e9fff1'
  on-primary: '#003825'
  primary-container: '#07fbb4'
  on-primary-container: '#006f4d'
  inverse-primary: '#006c4b'
  secondary: '#8ed5b1'
  on-secondary: '#003825'
  secondary-container: '#02573b'
  on-secondary-container: '#83caa7'
  tertiary: '#fff9f1'
  on-tertiary: '#3c2f00'
  tertiary-container: '#ffda5e'
  on-tertiary-container: '#755f00'
  error: '#ffb4ab'
  on-error: '#690005'
  error-container: '#93000a'
  on-error-container: '#ffdad6'
  primary-fixed: '#43ffbb'
  primary-fixed-dim: '#00e1a1'
  on-primary-fixed: '#002114'
  on-primary-fixed-variant: '#005138'
  secondary-fixed: '#a9f2cd'
  secondary-fixed-dim: '#8ed5b1'
  on-secondary-fixed: '#002114'
  on-secondary-fixed-variant: '#005137'
  tertiary-fixed: '#ffe080'
  tertiary-fixed-dim: '#e8c344'
  on-tertiary-fixed: '#231b00'
  on-tertiary-fixed-variant: '#564500'
  background: '#0c1511'
  on-background: '#dbe5de'
  surface-variant: '#2d3732'
typography:
  h1:
    fontFamily: Inter
    fontSize: 32px
    fontWeight: '700'
    lineHeight: '1.2'
    letterSpacing: -0.02em
  h2:
    fontFamily: Inter
    fontSize: 24px
    fontWeight: '700'
    lineHeight: '1.3'
    letterSpacing: -0.01em
  body-lg:
    fontFamily: Inter
    fontSize: 18px
    fontWeight: '400'
    lineHeight: '1.5'
    letterSpacing: '0'
  body-md:
    fontFamily: Inter
    fontSize: 16px
    fontWeight: '400'
    lineHeight: '1.5'
    letterSpacing: '0'
  label-sm:
    fontFamily: Inter
    fontSize: 12px
    fontWeight: '600'
    lineHeight: '1'
    letterSpacing: 0.05em
rounded:
  sm: 0.125rem
  DEFAULT: 0.25rem
  md: 0.375rem
  lg: 0.5rem
  xl: 0.75rem
  full: 9999px
spacing:
  unit: 4px
  xs: 4px
  sm: 8px
  md: 16px
  lg: 24px
  xl: 32px
  container-padding: 20px
  gutter: 12px
---

## Brand & Style

The visual identity of this design system centers on a "Cyber-Organic" aesthetic. It merges the high-end, minimalist rigor of modern fintech apps with a fresh, tech-forward vitality required for modern marketplaces. The brand personality is energetic yet trustworthy, using deep slate voids and technical greys to make vibrant electric mint accents feel intentional and high-performance.

The design style utilizes **Glassmorphism** and **Minimalism** as its primary drivers. Surfaces feel like physical layers of polished glass floating over deep, dark gradients. The emotional response is one of efficiency and technical sophistication, ensuring users feel they are using a cutting-edge tool that simplifies complex tasks like marketplace browsing and rental management.

## Colors

The "Neon Glade" palette relies on high-contrast relationships. In Dark Mode, the background uses a deep technical slate to allow the primary Electric Mint (#07fbb4) and Solar Gold (#ffd958) to appear self-illuminated. 

**Mode Logic:**
- **Marketplace Mode:** Focuses on the Electric Mint primary to signify action, discovery, and commerce.
- **Rentals Mode:** Shifts toward the Deep Forest secondary (#3e8465) to signify stability and active management.
- **Family Sub-style:** Utilizes the Solar Gold (#ffd958) as a secondary accent, introducing warmth and playful character-driven highlights.

## Typography

This design system utilizes **Inter** for its neutral, systematic, and utilitarian qualities. The typographic hierarchy is designed for rapid scanning. 

Headings are consistently bold and tightly spaced to command attention. Body text maintains a generous line height for readability during active use. Label styles are used for status badges and metadata, employing a heavier weight and slight tracking to ensure legibility at small scales.

## Layout & Spacing

The layout follows a **Fluid Grid** model optimized for mobile-first constraints. It uses a 4px base unit to ensure all elements align to a consistent rhythmic scale. 

Content is housed within a central container with 20px side margins. Elements within cards utilize 12px gutters. For the 'Marketplace' view, a two-column masonry or grid layout is preferred for visual density. The 'Rentals' view shifts to a single-column stack to emphasize clarity and sequential steps in the process.

## Elevation & Depth

Visual hierarchy is established through **Glassmorphism** and **Ambient Glows**. 

1.  **Base Layer:** The deepest background color (Technical Slate).
2.  **Surface Layer:** Cards and containers use a semi-transparent fill with a background blur.
3.  **Border Treatment:** A 1px translucent inner stroke simulates a "glass edge," catching light from the top-left.
4.  **Floating Elements:** Primary Action Buttons (CTAs) use a vibrant gradient and a soft, diffused shadow tinted with the primary mint color to indicate interactivity.

## Shapes

The shape language is **Soft**, moving away from aggressive curves toward a more precise, geometric feel. It uses a standard radius (Level 1) of 8px for primary containers and cards to maintain a tight, modern aesthetic.

- **Small elements (Buttons, Inputs):** 4px radius.
- **Standard Cards:** 8px radius.
- **Large Elements:** Uses up to 12px radius for significant decorative panels or hero sections.

## Components

**Buttons**
Primary buttons feature a linear gradient from Deep Forest (#3e8465) to Electric Mint (#07fbb4). Text is dark and bold. Secondary buttons use the glassmorphic style with a subtle white or mint-tinted border.

**Status Badges**
Small, pill-shaped indicators with high-contrast backgrounds:
- **Success:** Mint background, dark green text.
- **Pending:** Gold background, dark amber text.
- **Warning:** Orange background, dark orange text.
- **Critical:** Red background, white text.

**Cards**
Marketplace cards use a vertical stack (Image > Title > Price). Rental cards use a horizontal layout (Icon > Details > Status Badge) for functional clarity.

**Input Fields**
Minimalist design with a focus on the active state. When focused, the 1px border transitions into an electric mint glow.