# Fix 1: long commands no longer stop halfway (Gemini Live)

## Problems
1. The step checklist (task_plan) was only advice. If the model ended its turn with steps open, nothing happened.
2. Outside Instant mode, a noise during a step cancelled it on the server, the result was dropped and the task stalled.
3. A long command could run with no checklist at all.

## Changes
- `TaskGuard.kt` (new): if a turn ends with open steps, the app tells Tarx to continue after 2.5 s.
  It stays quiet if you spoke, said stop, or Tarx asked you a question. Limit: 2 pushes without progress, 8 per request.
- Noise recovery now works in every mode, not only Instant.
- A command of 10+ words with several parts gets one reminder to make a checklist first.

## Tested
TaskGuard logic on the JVM (14 checks pass). The full app was NOT built and nothing was run on a phone.

## Try on the phone
"Open calculator, then turn on the torch, then set a timer for one minute and open YouTube."
Repeat it with some background noise, and once say "stop" halfway.

## Not covered
Local live mode. No app can guarantee zero failures: the network, the model and other apps' screens can still break a step.
