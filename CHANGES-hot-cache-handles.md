# Hot cache: live handles, idle warm-up, stay alive

- Each cached element keeps its handle. If the cache is behind (scroll, toast, popup), the element is re-read, its name checked, and clicked. Risky and ambiguous names are refused on this path.
- An older screen read can no longer overwrite a newer one.
- The screen is read as Live starts, and while idle a changed or 5 s old read is redone (costs some battery).
- Restart after swipe-away, reboot and update; battery exemption asked once.

Not compiled or run on a device.
