# Changelog style

How Shizuku+ talks in `CHANGELOG.md`, release notes and What's New.

**The shape:** `- **Short name** — What you get, in a sentence or two. ([#123](link), thanks @someone)`

## Rules
- **Name: 2 to 5 words.** It has to make sense alone, since it's often all people see. "Limits survive restarts", "Dhizuku Mode, no PC".
- **Description: one or two short sentences, under 150 characters with the name.** Longer entries get cut in the app.
- **Start with what you get.** Say what was broken only if that's the clearest way to put it.
- **Talk like a friend who knows the app.** "You" and "your", contractions, plain words. A question or a tiny joke is fine now and then.
- **Hype what earned it.** Big features can sound excited. Fixes just say what works now, and security stays calm and exact.
- **Same thing, same name.** What's New merges entries by name, so reuse the old name if you improve a feature.
- **Keep warnings.** If it's off by default, experimental, or drops connections, say so.
- **Give credit.** Issue links and `thanks @name` always stay. The app hides them, GitHub shows them.

## Skip
- Slang that'll age badly (no "slaps", "no cap", "vibes"), emoji in entries, more than one exclamation mark per release.
- Class names, API names and commit talk ("refactor", "harden", "implement"), unless the entry is for app developers.
- "Enhanced", "robust", "seamless", "streamlined", "leverage", and "various improvements".

## Dictionary
| Say | Instead of |
|:--|:--|
| Shizuku+ | Shizuku Plus |
| per-app limits | API scope enforcement |
| comes back after a reboot | persists across boot |
| Allow / Revoke | grant / deauthorize |
| the service | the server, the binder |
| pairing | TLS pairing handshake |
| works again | regression fixed |
| Fewer crashes | stability improvements |
| nav bar | navigation bar component |
| (experimental) at the end of the name | "Experimental:" up front |

## Rewording an old entry
1. Add `old name|new name|new description` to `scripts/notes/rewrites.txt`.
2. Run `python3 scripts/notes/apply_notes.py changelog`. It updates `CHANGELOG.md` and tells CI that the entry isn't new.
3. For published notes, run `apply_notes.py releases` (see its header), look over the output, then upload it with `gh release edit`.

Releases that only listed commits get their notes from `scripts/notes/backfill.txt`.
