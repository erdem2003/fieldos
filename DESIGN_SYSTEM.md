# FieldOS Design System

Source of truth: Figma file `0ifiUA7brytwFxCAlsKjIo`, page **DS · Foundations** and the component pages under **——— COMPONENTS ———**. Code (Compose Multiplatform `FosTheme`) must mirror these tokens by name. Direction: Concept 01 Premium Enterprise, plus team cards, pending decisions, plain-language summary and messaging.

## Tokens

Variable collections:

| Collection | Modes | Count | Notes |
|---|---|---|---|
| Primitives | Value | 40 | Raw colors, hidden from pickers (`scopes = []`) |
| Color | Light, Dark | 39 | Semantic aliases to primitives |
| Space | Value | 22 | `space/*`, `radius/*`, `stroke/*` |

Code syntax: Web `var(--fos-color-bg-surface)`, Android `FosTheme.colors.bgSurface`, `FosTheme.space.s16`, `FosTheme.radius.md`.

### Semantic colors
- `color/bg/*`: canvas, surface, surface-subtle, sunken, brand, brand-hover, brand-subtle, danger, danger-subtle, warning-subtle, success-subtle, disabled, inverse
- `color/text/*`: primary, secondary, tertiary, on-brand, brand, danger, warning, success, disabled, inverse
- `color/border/*`: default (dividers, decorative), strong, input (form controls, ≥ 3:1), brand, danger, focus
- `color/icon/*`: default, muted, brand, on-brand
- `color/priority/*`: critical, high, medium, low; `color/status/success`; `color/track/default`

Brand color is used sparingly: primary actions, active navigation, selection. Status is never conveyed by color alone (always text or icon too).

### Space, radius, stroke
- Space (4/8 pt): 0, 2, 4, 8, 12, 16, 20, 24, 32, 40, 48, 64
- Radius: none 0, xs 2, sm 4, md 6 (controls), lg 8 (cards), xl 12, full
- Stroke: default 1, strong 1.5 (error/focus field), focus 2 (focus ring)

### Typography (IBM Plex Sans / IBM Plex Mono)
| Style | Size/Line | Weight |
|---|---|---|
| Display | 32/40 | SemiBold |
| Heading/H1, H2, H3 | 26/32, 22/28, 18/24 | SemiBold |
| Title | 15/20 | SemiBold |
| Body/Large, Default, Strong, Small | 16/24, 14/20, 14/20, 13/18 | Regular / Medium |
| Caption | 12/16 | Regular |
| Label/Overline | 11/16, +6%, uppercase | SemiBold |
| Button/Default, Small | 14/20, 13/18 | SemiBold / Medium |
| Data/KPI | 30/36 | SemiBold |
| Mono/Default, Small | 13/18, 12/16 | Regular (IDs, times, SLA) |

### Elevation
Cards have no shadow (1px border). Shadows only on overlays: `Elevation/Raised`, `Elevation/Overlay` (map cards, popovers, menus).

## Components

| Page | Components |
|---|---|
| Icons | 42 stroke icons, 24px, 1.75 stroke, bound to `color/icon/default` |
| Buttons | Button (Primary/Secondary/Danger × Medium 44px / Small 34px × Default/Hover/Focused/Disabled), Button Ghost, Icon Button |
| Badges & Indicators | Badge (Neutral/Brand/Critical/Warning/Success), Priority, Avatar, Count Badge |
| Form Controls | Text Field (Default/Focused/Error/Disabled), Search Field, Checkbox (Large field / Small web), Toggle, Segment Item, Segmented Control |
| Navigation | Nav Item, Tab, Mobile Tab Item, Mobile Tab Bar |
| Data Display | KPI Cell, Table Header, Work Order Row, Mobile Task Row |
| Cards | Team Card (Yolda/Çalışıyor/Engellendi/Müsait), Pending Item (Critical/Warning/Brand) |
| Messaging | Chat Bubble (Incoming/Outgoing/System), Thread Row, Message Composer |
| Map | Map Marker (priority × selected), Team Marker, Map Zoom Control, Map Legend |
| Feedback States | State Block (Empty/Loading/Error/Offline), Banner (Offline/Info/Error) |

All fills, strokes, padding, gaps and radii inside components are bound to variables (audit: 0 unbound paints across 32 component sets).

## Accessibility (WCAG 2.2 AA)
Measured contrast (Light): text/primary 17.8:1, text/secondary 6.2:1, text/tertiary 4.8:1, on-brand 11.5:1, danger 5.7:1, warning 4.8:1, success 5.2:1, form borders 3.2:1. Dark mode text pairs ≥ 5.4:1.
- Touch targets: mobile ≥ 44px (Button Medium 44, task rows 72, checklist rows 56, tab items 56)
- Focus: Button and Text Field have explicit focus variants (2px / 1.5px `border/focus`)
- Map markers expose a screen reader label (ID, priority, status)

## Responsive shells
- ≥ 1280: 248px sidebar + content + optional right panel
- 840–1279: icon sidebar + content, detail panel as overlay
- < 840: bottom navigation (mobile IA)

## Known follow-ups
- Nav Item and Tab need an explicit Focused variant (keyboard navigation)
- Toggle off-state border should move to `border/input`
- Code Connect mappings once Compose components exist
