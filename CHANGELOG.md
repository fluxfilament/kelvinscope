# Changelog

All notable changes to Kelvinscope, called F&F Thermal up to 0.1.0. The
format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/);
versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.5.0] - 2026-12-27

### Added
- Place of the snapshot, a switch in Settings, off by default. Turned on, it
  asks for the location permission (only then; precise location is needed,
  approximate turns it back off) and writes latitude and longitude with four
  decimals into the card's data line, a `Location` text chunk in both PNGs
  and `latitude`/`longitude` in the `.pgm` header. Positions come from the
  platform's LocationManager, without Play Services: a fix at most ten
  minutes old, or a current one asked for with a ten-second limit. A
  snapshot never waits for a fix; without one it is saved without a place.
- Snapshot markup and visible photo. Beside the `.pgm`, each snapshot now
  writes `<name>.json` with what was on screen (spots, areas, line, Max/Min
  markers, isotherm, palette, scale window, unit, note and place; all
  temperatures in °C) and `<name>-visible.jpg`, the camera's visible-light
  JPEG, not compressed again, with an EXIF orientation so that viewers show
  it the way up the card is.
- Snapshots, a gallery on the main screen and in Settings: every saved
  snapshot by day with its time and note, to open, share or delete. The
  folder is chosen once in the system's dialog, so there is still no storage
  permission. A snapshot without counts can be looked at but not measured.
  Once the folder is chosen, a snapshot's markup is written beside its counts
  instead of to `Download`. Sharing a card with coordinates on it asks first
  whether to send it with them or a copy without; the saved card stays as it is.
- Share as Thermal JPEG, in the gallery's menu of a snapshot with counts: a
  radiometric JPEG in FLIR's layout (APP1 "FLIR" segments with an FFF blob:
  the counts as RawData, CameraInfo with the snapshot's constants and the
  emissivity and reflected temperature last set in the editor, the visible
  photo as EmbeddedImage, a TextInfo note that the calibration correction is
  seen only by Kelvinscope, and the `.pgm` header as a record of its own), made from the saved files when shared and lent from the
  cache; the originals are not touched. The place question is the card's,
  and "without" also leaves the coordinates out of the file.
  `tools/fff_write_check.py --check` reads such a file with exiftool and
  flyr against its `.pgm`.
- Editing a saved snapshot. "Save" keeps the changed tools, emissivity,
  reflected temperature, isotherm, palette, scale and note in the snapshot's
  `.json` and adds a card; one button takes it all back to how it was at the
  shot, which the `.json` remembers. The `.pgm` is never written to. Leaving
  with unsaved changes asks first.
- A report on saved snapshots. Hold a snapshot in the gallery, tap the others,
  then "Report": one HTML file in `Pictures/Kelvinscope/reports` with the
  thermal pictures and visible photos side by side, the readings in tables and
  the settings they depend on. Pointing at a picture shows the temperature
  there. Nothing in it is loaded from the internet, and it prints. Coordinates
  go in only when asked for, and the photos can be left out. "Reports" in the
  gallery lists those made, to open, share or delete.
- One spot or area of a saved snapshot at a time. A tap picks it out, and then
  arrows move it by one pixel of the sensor and a button deletes it; the ones
  after it move up a number. Touching a tool there no longer shifts it: it
  moves only when dragged, and stays where it was relative to the finger.
- The visible photo over a saved snapshot, on a tab of its own: its share from
  heat alone to the photo alone, a curtain that uncovers the heat from the
  right, and the alignment, which belongs to that snapshot and leaves the
  camera's setting alone. "Heat on photo" can be switched there too. The
  overlay and the alignment at the shot are written to the `.json`, so a
  snapshot taken with the overlay on opens with it.
- A screen of its own for a saved snapshot. "Open a snapshot" now shows the
  picture the way it was taken: its spots, areas, line, Max/Min markers,
  isotherm, palette, scale, emissivity and reflected temperature, all of them
  adjustable. The live tools and settings stay as they are, and the camera
  goes on underneath. "Save" adds a further card named after the snapshot;
  the `.pgm` is never rewritten. A snapshot without markup
  opens with the live tools and emissivity, as before.
- The isotherm's thresholds on the colour scale, live and on the saved card:
  a green line through the strip where the threshold falls (two for
  "between"), with its value under it in °C or °F. A threshold outside the
  scale's window is an arrow at the end it lies beyond.
- The log's graph on the live screen labels each spot's line with the
  spot's number, in the line's colour, at its right end - no legend taking
  room on the picture. Numbers of lines that end close together are pushed
  apart vertically.

### Fixed
- The emissivity screen marks the preset or material that was picked, not
  every one with the same value: wood no longer lights circuit board, nor
  tape the matte preset. The pick is remembered across launches; moving the
  slider or − and + by hand makes the value your own and clears the mark.
  Settings from earlier versions start with no mark.
- Aiming the camera at the floor or the ceiling no longer turns the spot
  labels (and the interface) upside down. A new turn is taken only while the
  phone is within 45° of upright, read from the gravity sensor or, without
  one, the accelerometer; tilted further, the labels stay as they were.
  Phones with neither sensor behave as before.

## [0.4.0] - 2026-12-13

### Added
- Temperature unit, in Settings under the language: °C, °F, or the
  phone's own (Android 14's regional temperature preference, otherwise the
  region). Only what is shown changes: thresholds, the scale window, the
  correction and the `.pgm` export stay in Celsius, so switching back and
  forth never moves a setting. In °F the spot-log CSV's temperature columns
  get an `_F` suffix. The calibration screen stays in Celsius: its references
  are ice and boiling water.
- − and + beside every slider: the range sheet, emissivity, the isotherm's
  ends, the alarm, room air, humidity, outdoors and reflected temperature,
  Mix and Offset on the main screen, and FOV, Offset and Across on the Field
  of view screen. A tap is one step (0.01 of FOV, a tenth of a percent of
  offset), holding repeats. On the alignment sliders a step turns the
  comparison line to show its axis, as dragging does.
- The first time a spot, an area or the line is on a live picture, a plate
  says once that it can be dragged.

### Changed
- Every mode in Settings shows whether it is on with a switch in its row,
  and its options only while it is on: areas, time-lapse, isotherm, alarm,
  damp and insulation. The "Off" choices are gone, and turning a mode off
  keeps its variant and value for next time. Settings saved by 0.3.0 carry
  over. Damp and insulation are separate sections.
- Image rotation moved into Camera alignment, beside the field of view:
  both are set once for how the camera sits on the phone.
- Plainer words, in all six languages: the layer offsets read as a share of
  the frame, "Offset +3.4 %" and "Across +0.0 %", not "Align +0.034" and
  "Shift"; the blend button shows the visible share, "35 %"; the alarm
  picks "Hotter" or "Colder", the damp check "Condensation" or "Mould"; rows
  with a switch say what the mode does.
- No text under 12 sp. The readings on the picture and on the scale follow
  the system font size, and tool captions stay on one line.
- The light theme's accents are darker, to pass 4.5:1 as text.
- The range sheet closes with Done alone and writes its figures one way:
  60°C, −20°C.
- The materials on the emissivity screen have the round mark the presets
  above them have, and the calibration row shows its value under the title.

### Fixed
- The shutter and the lock are dimmed and do nothing while there is no live
  picture: before the first frame, and after the camera is unplugged, when
  the last frame, veiled, could still be saved.
- The emissivity screen's preset marks sit under the slider's thumb; near
  the ends of the scale they were up to half a thumb off it.

## [0.3.0] - 2026-11-22

### Added
- Rainbow, Arctic and Lava palettes, with a line under the palette choice
  on what the selected one is good and bad at.
- Max/Min markers: the hottest and the coldest place are marked on the
  picture and on the snapshot card, found on 3x3 means. Off by default,
  in Settings.
- Isotherm: everything above, below or between chosen temperatures is
  painted green.
- Alarm: a beep and a vibration while the hottest place is above a limit,
  or the coldest below one, with `[ALARM]` in the status bar. The vibration
  brings the app's first permission, VIBRATE, granted at install without a
  prompt: a haptic tick, which needs none, could not be felt.
- Measuring line: Max, average and Min along a segment you drag, with a
  profile graph of the temperature along it under the picture; also on cards.
  The readings sit beside the line on a dark plate, never struck through.
- Condensation and mould risk: from the room's air temperature and relative
  humidity, surfaces at or below the dew point (100 %) or where the air at
  them reaches 80 % (mould) are painted blue, as building thermography does.
- Insulation check: from the room and outdoor temperatures, wall areas whose
  thermal index is under 60, 70 or 80 % are painted magenta, as FLIR's
  insulation alarm does. Needs the room at least 5 °C warmer than outdoors.
- Cards now say what the overlays painted: the isotherm's band and the damp
  limit with the air it was worked out for.
- Export a snapshot as CSV: a saved `.pgm` becomes a table of degrees,
  turned the way it was on screen, in `Download/Kelvinscope`.
- Emissivity by material: fifteen everyday materials with typical values,
  under the gloss presets.
- Reflected temperature can be set (it was always 22 °C); it matters
  outdoors and on low-emissivity surfaces, and cards name it when it is
  not the default.
- Difference to spot 1: every other spot can also show Δ, how much hotter
  or colder it is than spot 1, on screen and on cards.
- Measurement areas: up to three rectangles on the picture, each with Max,
  Min and the average inside; drag to move, drag the corner dot to resize.
  The readings go above the frame (below it at the picture's top edge), on a
  dark plate, so a spot placed inside does not write over them. Also drawn on
  snapshot cards.
- A strip of palettes over the scale bar on the main screen, one tap to
  switch.
- Thermal fusion: the isotherm's band can be shown as heat over the visible
  photo instead of in green - the photo says what the thing is, the colour
  where it is hot. Needs the overlay's FOV and Align set up.
- Time-lapse: a frame every 1, 5, 30 or 60 seconds; stopping it saves an
  animated GIF on one temperature scale for the whole run (so colour means the
  same temperature throughout) and every frame's counts as PGMs.
- While the temperature log records, a graph of the last ten minutes runs
  across the top of the picture: Max red, Min blue, each spot in its own
  colour, on one scale.
- Temperature log: every spot, Max and Min once a second to a CSV file in
  `Download/Kelvinscope`, started and stopped in Settings.
- Each snapshot also keeps the sensor's 16-bit counts as a PGM in
  `Pictures/Kelvinscope/raw`, with the conversion parameters in its header,
  so a picture can be measured again later.
- Open a snapshot: Settings → Open a snapshot loads a saved `.pgm` in place
  of the camera, and spots, areas, markers, palettes and emissivity all work
  on it; the shutter saves a new card from it. Back returns to the camera.
- When the picture is empty, the app says why: no camera, no USB access
  (tap to ask again), waiting for frames, or the stream stopped. The last
  picture stays behind the message dimmed, so it is not taken for a live one,
  and the status bar names the reason too.
- Importing camera constants from a FLIR JPEG also shows FLIR's own overlay
  alignment from it (`Real2IR`, `OffsetX`, `OffsetY`); `tools/fff_parse.py`
  prints the same ([#1](https://github.com/fluxfilament/kelvinscope/issues/1)).
- A light theme, in the cream of the same palette, chosen in Settings:
  dark (still the default), light, or following the system.
- German, Spanish, French and Portuguese (Brazilian) translations.
  Machine-assisted and not yet reviewed by native speakers.
- Language in Settings, under the theme: the phone's own or any of the six,
  each named in itself. On Android 13 and later it is the same setting as the
  system's per-app language.
- Shift, on the Field of view screen: lines the layers up across Align, for
  a camera whose two sensors do not sit level. Fixed for the camera, so it is
  not on the main screen; Reset clears it with the field of view. The
  comparison line can be turned to lie across, and turns by itself to show
  the axis of the slider being moved
  ([#1](https://github.com/fluxfilament/kelvinscope/issues/1)).
- The settings that turn something on or off show it with a switch.
- F-Droid metadata in `fastlane/`, in all six languages.

### Changed
- The interface is set in Golos Text, and figures in JetBrains Mono, both
  bundled with the app (SIL Open Font License), instead of the phone's
  system fonts.

### Fixed
- A frame that carries something other than sensor counts is dropped instead
  of shown. One with text in it once stretched a time-lapse's common scale so
  far that the whole GIF came out black.
- The calibration screen named the references a correction was fitted on in
  the language of the day it was applied; they now follow the interface.
- The Field of view screen gives the visible camera's own resolution, not the
  half-size it is decoded at for the overlay.
- The Field of view screen gave the resolutions as 80×60 and 1440×1080
  whatever the camera; it now reads them off the frames, so a FLIR ONE Pro
  shows 160×120 ([#1](https://github.com/fluxfilament/kelvinscope/issues/1)).

## [0.2.0] - 2026-10-19

### Added
- A Mix slider under the toolbar sets how much of the visible layer goes
  into the overlay, from 5 to 100 %, and is remembered between runs
  ([#1](https://github.com/fluxfilament/kelvinscope/issues/1)).
- Align is also on the Field of view screen, next to FOV and kept in step
  with the one on the main screen, so a camera can be set up against one
  edge in one place ([#1](https://github.com/fluxfilament/kelvinscope/issues/1)).

### Changed
- The overlay button only turns the visible layer on and off, at the share
  the slider was last left at. It used to step through 35 %, 60 % and
  visible only. Snapshot cards name the exact share.

## [0.1.1] - 2026-10-19

### Changed
- The app is now called Kelvinscope: "F&F" and "F+F" are other companies'
  trademarks for software and measuring instruments. The package name and
  the signing key stay the same, so it installs over 0.1.0 and keeps its
  settings and calibration.
- Snapshots go to `Pictures/Kelvinscope`. Those taken before stay in
  `Pictures/FFThermal`.

## [0.1.0] - 2026-10-07

First public release.

### Camera
- Talks to the FLIR ONE gen 3 (USB-C) directly over USB, without FLIR's
  SDK. The sensor size comes from the camera, not from the code.
- Picks the stream back up when the camera is plugged in while the app
  is already open.

### Measuring
- Live view at the sensor's own resolution, about 9–10 frames per
  second; minimum, centre and maximum in the status line.
- Up to nine spot meters, dragged with a finger, each averaging 3×3
  pixels.
- Emissivity from 0.10 to 1.00.
- Automatic range, or a fixed window in °C with a scale bar under the
  picture.
- FLIR's radiometric model in full: Planck constants, emissivity,
  reflected temperature, the lens window and the air. Matches the
  official app within 0.2 °C on the development unit's reference shots.
- Calibration: import a camera's own constants from a JPEG saved by the
  official app, then correct readings against melting ice, boiling water
  or a contact thermometer.

### Picture
- Visible-light overlay from the camera's second lens: off, 35 %, 60 % or
  visible only, with field-of-view and alignment adjustment.
- Grayscale and iron palettes.
- Rotation and mirroring for either way the camera is plugged in; the
  interface turns 180° with the phone.

### Snapshots
- A card with the picture, spots, scale and settings, plus the bare
  sensor picture beside it, saved to `Pictures/FFThermal`.

### Everything else
- English and Russian interface.
- No permissions and no network access.
- Settings never go to the cloud backup. A direct transfer to a new phone
  carries them, camera constants and calibration included.

### Known limitations
- Tested on one camera. The FLIR ONE Pro (160×120) should work but has
  never been run.
- No gallery yet: snapshots are opened from the phone's own gallery.

[Unreleased]: https://github.com/fluxfilament/kelvinscope/compare/v0.5.0...HEAD
[0.5.0]: https://github.com/fluxfilament/kelvinscope/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/fluxfilament/kelvinscope/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/fluxfilament/kelvinscope/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/fluxfilament/kelvinscope/compare/v0.1.1...v0.2.0
[0.1.1]: https://github.com/fluxfilament/kelvinscope/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/fluxfilament/kelvinscope/releases/tag/v0.1.0
