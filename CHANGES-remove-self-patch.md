# Self patch / Tarx Dev removed

Removed: the dev package (Dev loop, Dev voice, Dev service, hot push, auto update, release installer), BrowserRelay (only the dev loop used it), the tarx_dev AI tool and its prompt text, the browser menu items Hot push / Auto update / Check for update / Dev mode, and "Install latest release" on the recovery screen.

Kept: the browser, GitHub voice tools (git_manage), signing and the GitHub build workflow.

On first start, files downloaded by hot push are deleted so the bundled ones are used.

Updates now have to be installed by hand. Not compiled or run.

## Latest release on request
"Install latest release" / "download latest update" / "update Tarx" (also on the recovery screen): downloads the APK of the latest GitHub release, saves it (and a copy in Downloads on Android 10+), then opens Android's installer if it is newer. Nothing runs by itself. Personal build only.
