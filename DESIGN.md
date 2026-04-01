# Design System: The Precision Utility Framework

## 1. Overview & Creative North Star: "The Kinetic Pilot"
This design system is built to transcend the "utility app" stereotype of cluttered grids and flat buttons. Our North Star is **The Kinetic Pilot**: an aesthetic that mirrors the sophisticated, high-contrast head-up displays (HUDs) of modern performance vehicles while maintaining the refined elegance of a premium editorial magazine.

We move beyond standard UI by embracing **Intentional Asymmetry**. Instead of centering every element, we use the spacing scale to create "weighted" layouts where information density lives on one side, balanced by expansive white space. We reject the "boxed-in" look; we use layered depth and tonal shifts to guide the eye, ensuring the driver or technician can parse critical data in a fraction of a second, regardless of glare or lighting conditions.

## 2. Color Theory & The "No-Line" Philosophy
Our palette is a sophisticated gradient of deep navies and electric pulses. We do not use lines to define space; we use light and atmospheric depth.

### The "No-Line" Rule
**Standard 1px borders are strictly prohibited.** To section content, designers must use background color shifts. A secondary module should sit on `surface-container-low` against a `surface` background. This creates a "molded" look rather than a "drawn" one.

### Surface Hierarchy & Nesting
Treat the UI as a physical stack of premium materials:
*   **Base Layer:** `surface` (#f5f7f9) – The canvas.
*   **Sectional Layer:** `surface-container-low` (#eef1f3) – Large content blocks.
*   **Actionable Layer:** `surface-container-lowest` (#ffffff) – High-priority cards or input areas.
*   **Floating Layer:** `surface-bright` (#f5f7f9) – Overlays and critical alerts.

### The "Glass & Gradient" Rule
To achieve a "signature" feel, floating elements (like a bottom-docked capture button) should utilize **Glassmorphism**. Use `surface-container-lowest` at 80% opacity with a `20px` backdrop blur. 
*   **Signature Texture:** For primary CTAs, apply a subtle linear gradient from `primary` (#0052d0) to `primary-container` (#799dff) at a 135-degree angle. This adds "visual soul" and a tactile, backlit quality.

## 3. Typography: Editorial Clarity
We pair two sans-serifs to balance technical precision with human-centric readability.

*   **Display & Headlines (Manrope):** Chosen for its geometric modernism. Use `display-lg` (3.5rem) and `headline-md` (1.75rem) to create massive contrast against body text. This editorial scale ensures the most important vehicle metric is undeniable.
*   **Body & Labels (Inter):** The workhorse. Inter’s tall x-height is critical for "quick-glance" reading in vibrating environments (moving vehicles). 
*   **Hierarchy Note:** Use `label-sm` (#595c5e) in all-caps with a `0.05rem` letter-spacing for metadata to give it a "technical instrument" feel.

## 4. Elevation & Depth: Tonal Layering
We avoid the "pasted-on" look of traditional material design. Depth is felt, not seen.

*   **The Layering Principle:** Instead of shadows, place a `surface-container-highest` card on a `surface` background. The slight delta in grey-blue creates a natural, sophisticated lift.
*   **Ambient Shadows:** If a floating state is required (e.g., a modal), use a shadow color of `on-surface` (#2c2f31) at 6% opacity, with a `32px` blur and `16px` Y-offset. This mimics natural light diffusion.
*   **The "Ghost Border" Fallback:** If a container requires definition against a similar tone, use `outline-variant` (#abadaf) at **15% opacity**. It should be felt as a change in light, not a stroke.

## 5. Components & Interaction Patterns

### Buttons (The "Electric" Pulse)
*   **Primary (Capture):** Uses the `primary` to `primary-container` gradient. Border-radius: `full`. This is the "Capture" button, the heart of the utility.
*   **Secondary:** `secondary-container` (#ceddfb) with `on-secondary-container` (#404f67) text. No border.
*   **Tertiary:** Ghost style. No background, `primary` text, bold weight.

### Input Fields
*   **Style:** `surface-container-highest` (#d9dde0) background with a `sm` (0.125rem) bottom-weighted radius. 
*   **State:** On focus, do not use a blue border. Instead, shift the background to `surface-container-lowest` (#ffffff) and increase the `ambient shadow`.

### Cards & Lists
*   **The Divider Ban:** Never use horizontal lines. Separate list items using the Spacing Scale (e.g., `4` / 1rem) or by alternating subtle shifts between `surface-container-low` and `surface-container-mid`.
*   **Vehicle Metrics:** Use `display-sm` for the value and `label-md` for the unit (e.g., 45 PSI), aligned to a baseline.

### Precision Utility Components (Context Specific)
*   **The Scanner Viewfinder:** A 2px `primary_fixed` (#799dff) corner-only bracket system with a `backdrop-blur` overlay on the non-active areas.
*   **Status Pills:** Use `tertiary_container` for "In Progress" and `primary` for "Completed," ensuring the action color is always the most luminous element on screen.

## 6. Do's and Don'ts

### Do
*   **Do** use the `12` (3rem) spacing token for generous margins. High-end design breathes.
*   **Do** use `headline-lg` for "Empty States." Make the typography the hero, not a generic illustration.
*   **Do** use `primary_dim` for pressed states to maintain the deep blue tonal integrity.

### Don't
*   **Don't** use pure black (#000000). Use `on_background` (#2c2f31) for high-contrast text to reduce eye strain in night-mode conditions.
*   **Don't** use the `DEFAULT` (0.25rem) roundedness for buttons. Use `full` for actions and `xl` (0.75rem) for containers to create a modern, friendly-yet-technical silhouette.
*   **Don't** use standard "Drop Shadows." If it looks like a 2010 web app, the blur is too small and the opacity is too high.