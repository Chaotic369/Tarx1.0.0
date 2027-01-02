# Accuracy mode only

- Grid lines every 0.1; screenshot up to 1600 px; OCR positions to 3 decimals.
- One number per element; numbers no longer cover each other; up to 220 boxes.
- Screenshot sent before the step result, with every screen read; longer settle.
- tap_node: refuses the tap if something covers a labelled element.
- Plan, verify each step, retry differently, check the whole request before "done".

Not compiled or tested. Local mode tap handling is unchanged.
- Reasoning effort set to high for non-Live models (was the lowest setting).
- Live: after a failed or unproven screen step, further actions are blocked until the screen is read again.
- Long tasks: screen kept awake up to 12 h, plan kept 12 h, 60 min allowed on one step before stopping.
- Settings (all modes): view, copy, edit, rename and delete taught gestures with their exact points.
- OCR search refuses two equally good matches; typed text must match exactly; element positions to 3 decimals.
- Self-recovery: if a named tap or typing fails before acting, close keyboard, reset zoom, scroll, and retry; troubleshooting rules for the AI.
