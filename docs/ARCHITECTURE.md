# Architecture

Encircle is a single Android app module written in Kotlin with Jetpack Compose. This page explains how a long-press turns into a selectable, frozen screen.

## Entry point: the assistant role

Android lets third-party apps react to the home long-press (or the assistant gesture) only through the **digital assistant role**. Encircle therefore implements the voice interaction stack:

| Class | Role |
| --- | --- |
| `assist/AssistService` | `VoiceInteractionService`. Bound by the system while Encircle is the assistant. Also starts a session from the "try it" button. |
| `assist/AssistSessionService` | Creates one `OverlaySession` per invocation. |
| `assist/OverlaySession` | `VoiceInteractionSession`. Owns the full-screen, edge-to-edge window and hosts Compose in it (with its own lifecycle owner, since there is no Activity). Receives the screenshot in `onHandleScreenshot`. |
| `assist/StubRecognitionService` | A placeholder `RecognitionService`. The platform only accepts assistants that declare one. |

`res/xml/assist_service.xml` declares `usesAssistData` and `usesAssistScreenshots`. Since Android 17 (API 37) the system only delivers a screenshot when both are declared. Encircle deliberately does not declare `usesAssistStructureScreenContent`: it never reads other apps' view hierarchy.

### Platform quirks worth knowing

- On AOSP-based systems such as GrapheneOS, Launcher3 sends a long-press on the gesture handle to Contextual Search only. Encircle is reached there through the corner swipe or the three-button home long-press.
- AOSP drops a non-system assistant at user start when no speech recognizer is configured, and since Android 17 it never auto-selects a third-party recognizer such as Encircle's stub. `AssistService.isRoleHeldButDisconnected` detects that state; the tutorial and the setup screen offer reconnecting and the per-user adb command from `AssistantSetup.recognizerCommand` that fixes it for good.

## Pipeline per invocation

```text
screenshot (hardware bitmap)
   │  copy to ARGB_8888
   ├──────────────► zxing-cpp ──► DetectedCode list ──► CodeParser (Wi-Fi, vCard, event, URL, …)
   └──────────────► ML Kit OCR ──► raw lines ──► LayoutBuilder ──► TextLayout ──► EntityFinder
                                                                    (words, lines,      (links, e-mail,
                                                                     paragraphs)         phone, IBAN)
```

Both engines are created and warmed up when the process starts (`EncircleApp`), and the process stays alive while Encircle is the assistant, so there is no loading delay. Barcode scanning and OCR run in parallel; the frozen screenshot is shown immediately and results appear as they arrive.

### `analysis/LayoutBuilder`

OCR engines report text in their own structure, which often does not match what a reader sees: one visual line comes back in pieces, one paragraph in several blocks, and links are cut after dots and slashes. The engine's box gaps are too noisy to tell a real space from a split. `LayoutBuilder` rebuilds the structure:

1. **Glue** pieces that belong to one string, decided by their text (`https://example.` + `org`, `hallo@` + `example.org`, `example.org` + `/path`).
2. **Merge rows**: pieces on the same baseline with similar height become one line.
3. **Group paragraphs**: a line joins the paragraph above it if the gap matches normal line spacing (and the paragraph's own rhythm), the text size is similar and the left edges line up or the lines overlap horizontally. Columns stay separate.

### `analysis/CommunitySigil`

ML Kit mostly reads the `!` of a community such as `!android@lemmy.world` as a letter or drops it, which leaves an e-mail address. `ScreenAnalyzer` therefore compares the start of every text with an `@` against the pixels and restores the `!` before anything else sees the text.

### `analysis/CloserLook`

If letters surround an `@` (or a `®` or `©`, a common misreading) but no address comes out, the text is probably garbled, such as `linux(@lemmy.ml`. That spot is enlarged and read once more, and the result replaces the first reading only if it is a complete address. The number of spots and the time are limited, because nothing is shown until this is done.

### `analysis/EntityFinder`

Searches each paragraph's text for links (with scheme, `www.` or a bare domain with a known TLD), e-mail addresses (including `(at)`/`(dot)` spelling), Fediverse handles (`@name@instance`, `!community@instance`), phone numbers (not dates or amounts) and IBANs (with checksum). Links that wrap at a line end are joined. Matches map back to word indices, so the UI can underline them and select them as one unit.

`FediverseDirectory` looks up what a handle's instance runs and which Android apps fit, in two bundled lists, so the app needs no network access. The originals are linked as git submodules in `fediverse/`. Every build turns them into resources and manifest entries with `scripts/fediverse.py`, and Dependabot opens a pull request when they change. The software also decides what the link to an account looks like. Only apps that are installed and accept that link are offered; Mastodon is the fallback because it looks up any profile link. Apps that fit but take no profile links, such as Tusky, are offered for a post that mentions the account.

### `analysis/TextLayout`

The selection model: words in reading order with line and paragraph indices, plus helpers for word hit-testing, sentence detection (abbreviation-aware) and turning a selection back into clean text (reflowing lines, removing end-of-line hyphenation, keeping list breaks). A `TextSelection` holds word indices plus the number of characters cut off its first and last word. Only the handles cut words; every other gesture selects whole ones. Words a lasso left out stay out when a handle moves. `CharacterEdges` supplies the positions between characters from the boxes ML Kit reports for them, which are off throughout a word when the font draws "fi" as one glyph. For such words, and for corrected ones, `Ink` finds the gaps between the characters in the pixels. If that fails too, a corrected word is divided evenly.

### `analysis/ScanMerge`

After a pinch, the visible area is cropped, enlarged to at most the size of the screenshot and read again by both engines, unless it was already read at about that zoom. `ScanMerge` works the result into the raw lines of the earlier scans, and `LayoutBuilder` and `EntityFinder` run again on the whole. Where two scans read the same spot, the new reading replaces the known one only if it is clearly more confident and leaves no part of the word out; one that completes a half-read word may be a little less certain. Words that the crop may have cut off are ignored. Codes keep their ids, and the selection, including cut words, is carried over by position because word indices change.

## UI

| File | Responsibility |
| --- | --- |
| `ui/OverlayController` | All state of one session: screenshot, layout, codes, entities, current selection. Gesture handlers (tap, long-press, highlight stroke, lasso, handle drag), progressive selection (word or entity → sentence → paragraph) and the action list for each selection type. |
| `ui/OverlayScreen` | Drawing and input. One `Canvas` paints the screenshot, scrim, selection, entity underlines, code outlines and animations in screenshot coordinates. One pointer detector handles every gesture so they never conflict. Also the code badges and the bottom bar, which can be pushed up out of the way and closes the overlay when pushed out at the top. |
| `ui/Viewport` | Zoom and position of the frozen screen: zooming around the fingers, limits, visible area. |
| `ui/Geometry` | Stroke analysis (lasso detection by closure and turning angle), polygon helpers, path smoothing. |
| `ui/Trail` | The line that follows the finger: a wide, glowing head in the palette's colours that cools into a plain line within half a second. The wobble of the hand is smoothed out for drawing only; selecting uses the exact path. Only the recent part is drawn piece by piece; the rest is a single path. |
| `ui/Theme` | Material You theme and `GlowPalette`, a vivid palette derived from the wallpaper's accent colour for all light effects. |
| `ui/SetupSteps`, `setup/AssistantSetup` | Guided setup on the start screen: assistant role, screen content access and the system shortcut. The shortcut advice depends on navigation mode and the installed system launcher (Pixel, Samsung, AOSP), which handles gestures even when another app is the default home screen. Android does not expose whether the home long-press or corner swipe is enabled, so the step is ticked off per navigation mode by the first session the system starts with `SHOW_SOURCE_ASSIST_GESTURE`. |
| `ui/Onboarding` | Full-screen tutorial on first start: `LogoReveal` (in `ui/Theme`) draws the logo, then the setup steps follow one per page and a practice page waits until Encircle has been started through the shortcut. The pager only offers pages up to the first unfinished step. Shown until finished or postponed once (`AssistantSetup.onboardingDone`). |

Coordinates: everything in the controller is in screenshot pixels. The UI keeps `baseOrigin` and `baseScale` up to date, and together with the `Viewport` they give the `origin` and `scale` that map between view and screenshot space.

## Actions

`actions/SystemActions` wraps every hand-off to other apps: share, open, e-mail, dial, SMS, adding a Wi-Fi network, contact insert (vCard through `FileProvider`), calendar insert, clipboard. Each returns whether an app handled it, so the overlay can close or show "no suitable app".

`actions/WebBrowsers` hands web searches to the default browser, or opens DuckDuckGo there if the browser does not accept searches from other apps.

## Tests

Logic that does not need Android lives in plain Kotlin and is covered by JVM unit tests in `app/src/test`: selection rules, text reflow, layout rebuilding, entity detection and code parsing. Recognition bugs should be reproduced there with the raw OCR fragments from a real device.
