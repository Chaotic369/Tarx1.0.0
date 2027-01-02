# Fix 2: much longer tasks (includes Fix 1)

## Limits removed
| Before | Now |
|---|---|
| Checklist silently cut at 30 steps | 150 steps; more is refused out loud, not dropped |
| The command sent back to the model was cut at 600 characters | 6000 characters |
| 8 "carry on" pushes per task | Keeps pushing while steps get done (still stops after 2 with no progress) |
| Typed commands were not sent back to the model during the task | They are |

The model now sees the next 8 open steps plus the count of the rest, so long tasks stay light. All steps are saved on the phone.

## How to give a long command
TYPE it (or paste it). By voice, a pause ends your turn, and Instant mode ends it after a tiny pause.

## Tested
Checklist logic on the JVM. The full app was NOT built and nothing was run on a phone.
