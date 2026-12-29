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

## Labels and "Try it"
What's New puts an icon and a label on every change: New, Security, Privacy, Fix, UI & polish,
Developers, and Experimental. It works them out from the section and the wording, and a change can
have several. Two comments, hidden on GitHub, override or add to that:
- `<!--labels: fix, security-->` when the guess is wrong or misses one. The first is where it's
  listed. Use `new`, `security`, `privacy`, `fix`, `look` or `developer`.
- `<!--try: setting_key-->` adds a "Try it" button that opens the setting. Use its `android:key` from
  `manager/src/main/res/xml/settings_*.xml`.

`check_coverage.py` reports a label or key that doesn't exist.

## When a setting leaves Experimental
Tell people. Add an entry under Features that names the setting exactly as the app does and says where
it is now: `- **Compact Home is out of Experimental** — Find it in Settings → Personalization.`
If it's also on by default now, say so, and how to turn it off.

## Nothing left out
`python3 scripts/notes/check_coverage.py <last release tag>` lists fixes and settings with no entry. CI
shows the same list in the run summary. Go through it before a release. For a change users won't
notice, put `Changelog: none` in the commit message.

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
