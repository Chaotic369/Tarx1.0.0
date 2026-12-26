# Hinglish / Hindi / broken-English commands, no AI

- PhraseBook: words are mapped to meanings, so order and politeness do not matter:
  "zara wifi band kar do na", "karo on flash light", "awaaz badha do", "agla gana lagao", "ghar jao", "screenshot le lo",
  "whatsapp ka camera kholo", "subscribe dabao", "rahul daba ke rakho", "youtube pe lofi search karo".
- Used only when the words as heard are not already understood.
- Returns nothing for negations ("mat", "nahi"), questions, chains, and call / send / pay / delete words.
- App shortcuts also answer to "<app> <shortcut>" and "<shortcut> <app>".
- Not semantic AI: wording outside its word lists is not understood.

Checked: phrase and shortcut tests on the JVM; no new compiler errors compared with the uploaded tree
(compiled without the Android SDK, so this is not a real build). Not run on a phone.
