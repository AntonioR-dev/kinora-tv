# Settings options plan

Mockups: `docs/reference/mockups/set-01` to `set-07` (approved by the owner on 20 Dec 2026, including the choices below).

## Screens
- **Settings**: profile row, then "This profile" (Audio & Subtitles, Playback, Language) and "All profiles" (Library, Launch animation). The screen does not scroll, so Network and External databases move into Library (Network stays in the side menu).
- **Audio & Subtitles**: audio language, subtitle mode, subtitle language (dimmed when mode is "as in file"), style (existing screen).
- **Playback**: autoplay next episode, countdown (40/30/20/10 s), skip step.
- **Library**: last update, counts, progress, "Update now" (`refresh(server, force = true)`), Network, External databases.

## Rules
- Per-profile `PlaybackPrefs` (keys via `ProfileKeys.key`, removed with the profile; guest reads the last-used profile's values and saves nothing).
- Keys: `audio_lang` file|original|ISO, `sub_mode` file|auto|always|forced, `sub_lang` ui|ISO, `next_auto` true, `next_lead_s` 40, `seek_step` default|10|15|30. All defaults keep today's behaviour.
- `sub_lang` = `ui` (default) follows the profile's interface language (device language when set to "System"), and changes with it. Its row reads "Same as interface (<language>)".
- No language name is hard-coded in any string: notes take `%1$s` with the effective subtitle language, named in the interface language (lower case inside a sentence where the language does that).
- Track matching must treat the two- and three-letter forms as one language (it/ita, de/deu/ger, fr/fra/fre, es/spa, en/eng); cover with tests for all five interface languages.
- Per-title remembered choice wins, then the profile setting, then the file.
- `auto`: full subtitles when the selected audio language differs from the subtitle language, otherwise forced only. A missing language shows forced only.
- Countdown, end credits known (TheIntroDB, else an ending chapter of the file): the card appears 5 s after they start and the next episode starts after N seconds of real time. They count only while the card is on screen and the video plays; going back before the card resets them and undoes a Back.
- Credits known but not enough to switch early (more than 20 s of story after them, or a database mark without an end, more than 4 min before the end, that no ending chapter confirms within 30 s): the card still appears 5 s after they start, the switch stays at end of file and the countdown line shows only in the last min(N, duration/10).
- Countdown, credits unknown: the card appears min(N, duration/10) before the end and the switch stays at end of file.
- Autoplay off: the card appears at the same moments, no countdown line, OK starts.
- Skip step default is today's -10 s / +30 s; other values are symmetric; holding still multiplies.
- Trap: apply "auto" inside the first-tracks block of `onTracksChanged`, before `lastParams` is re-read, or it is recorded as a user choice.

## Phases
1. Restructure Settings and add Library screen. 2. `PlaybackPrefs` and Playback. 3. Audio and subtitles. 4. Original language (TMDb field plus one-time metadata backfill).
