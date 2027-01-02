# Duplicate scan limit, enforced checklist

- Duplicate scan: skips hidden folders (app trashes), compares the first 64 KB before whole files, biggest savings first, stops after 30 s, says PARTIAL and shows progress. A second run goes further. delete_duplicates deletes nothing after a partial scan.
- A request of 25+ words with 3+ parts is refused once until task_plan is set. task_plan is now sent to Live directly.
- A step with no screen proof is ticked only after the last action worked.
- The "did you check" note no longer pushes Tarx to claim it saw a file on screen.

The duplicate scan and TaskGuard were compiled and tested on a computer. The rest is not compiled or run on a device.
