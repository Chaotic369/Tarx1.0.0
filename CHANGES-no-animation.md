# Fix 1: no animations, no bounce

- App and file manager pages: all CSS animations, transitions, smooth scrolling and overscroll bounce are off.
- Overlay preview: spring snap and typing effect removed.
- Native lists, cards and web views: stretch/bounce at the scroll ends is off.
- Menus and dialogs open without animation; menu rows no longer ripple.
- Swipe trail is drawn all at once instead of moving.

Websites inside the browser keep their own animations. Android's own screens and toasts are unchanged.

Checked in desktop Chromium: nothing animating on the app tabs or the file manager page.
Kotlin not compiled, APK not built, not run on a phone.
