# Tarx v3 changes

## Chess (new tool `chess_play`)
- chess/ChessEngine.java: legal move generation (perft-verified on 4 standard positions), alpha-beta + quiescence, time-limited.
- executor/ChessTap.kt: reads the board from the app's square labels ("white pawn on f2", "g1, empty"), fits the exact centre of all 64 squares
  (works with the board flipped), picks the move, taps both squares, picks the promotion piece, verifies by re-reading the board.
  Called again it waits for the opponent's reply. Apps without labelled squares: model passes placement + board corners.

## Taps
- tap_coordinates is now exact: never snapped onto a nearby button, and no second "accessibility click" 850 ms later (that second click
  deselected the chess piece you had just selected).
- Finger lands within 1.5 px (was 4) and touches for ~50 ms (was ~85).
- Taps on drawn surfaces wait 350 ms (was up to 1.5 s) before reporting; the "did not work" wording no longer sends the model into a retry spiral.

## Voice
- Mic level needed to barge in lowered (0.25 -> 0.13, 0.12 -> 0.08); speaker "still playing" window 1.4 s -> 0.8 s.
- Local barge-in: 80 ms of steady voice silences Tarx immediately and drops its in-flight audio for 0.9 s.
- Turn end: silence 0.5 s max (was 0.8 s), END and START sensitivity HIGH, 120 ms prefix so first words are not clipped. Instant mode 60 ms.
- Player start delay 60 -> 20 ms, action-chain wait 500 -> 150 ms.

## Search
- SearchGate: without a trigger word, about half of the query words matching what was heard is enough (model says "fare", you said "bhada").

## Buddy mode (Settings > Gemini voice > "Buddy")
- Persona: friend, casual Hinglish/English, short replies, jokes, honest (not a yes-man), never pretends to be human.
- Memory: Buddy always logs the conversation and loads the notebook + last conversation at session start (before this it needed Alfred's Coach mode);
  saves things worth remembering with tarx_alfred op=add kind=note.
- Speaks first: after ~6 quiet minutes in a running session it sends one "(Buddy nudge)" and says one short friendly line (max 4 per session,
  never while a tool runs or Tarx is talking). Needs a running Live session.
- Games: chess via chess_play; spoken games (20 questions, riddles, trivia, word chain, antakshari gist, would-you-rather) run by the model itself.

## One voice only (v5)
- Alfred and all Gemini voices (Puck, Charon, Kore, Fenrir, Aoede, Leda, Orus, Zephyr) removed. Tarx has one voice: the Buddy persona on the Puck voice.
- Settings no longer show a voice picker; any saved voice choice is ignored. Buddy memory, games and nudges are always on.

## One Tarx: doer + buddy + coach at once (v6)
- Live persona rewritten as one mind with three weights (doer / buddy / coach) that adapts to the moment: silent fast doer during tasks, friend when chatting,
  coach when goals, promises, studies, money or pending to-dos come up; drops all pressure when the user sounds low.
- Coach (unlock check-ins, notebook, to-dos) is always on; the "Alfred mode" toggle is replaced by an info card. Check-in lines now sound like a friend, not a butler.
- Buddy nudge after a long quiet spell can also be a light nudge about an open goal or promise.

## v7
- Fixed Kotlin compile errors in ChessTap.kt (nullable board smart cast, promotion piece name out of scope).
