## CHANGES-browser-guard

Browser pull-to-refresh and lost typing.

- In browsers, scroll up / swipe down at the top of a page uses the accessibility scroll action, never a finger drag.
- After code is typed into a web page, the next screen step stops if that code is gone and the editor is empty.
- Not covered: sound-trigger scroll, raw drag commands, "refresh" (still reloads on purpose).
