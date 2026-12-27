# Kelvinscope — for FLIR ONE

[![CI](https://github.com/fluxfilament/kelvinscope/actions/workflows/ci.yml/badge.svg)](https://github.com/fluxfilament/kelvinscope/actions/workflows/ci.yml)

Open-source Android app for the **FLIR ONE for Android** thermal camera
(gen 3, USB-C). It talks to the camera directly over USB, without FLIR's
SDK, and reads the sensor at its native resolution.

**Not affiliated with or endorsed by Teledyne FLIR.** FLIR and FLIR ONE
are trademarks of Teledyne FLIR; they are used here only to say which
camera the app works with.

<p align="center">
  <a href="https://fluxfilament.github.io/kelvinscope/#1"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="24%" alt="Line profile across a radiator"></a>
  <a href="https://fluxfilament.github.io/kelvinscope/#2"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="24%" alt="Mould risk in a window corner"></a>
  <a href="https://fluxfilament.github.io/kelvinscope/#3"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="24%" alt="Heat on photo, light theme"></a>
  <a href="https://fluxfilament.github.io/kelvinscope/#4"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="24%" alt="Spots, an area and the visible blend"></a>
</p>

<p align="center">
  <a href="https://fluxfilament.github.io/kelvinscope/#5"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="24%" alt="Isotherm, in °F"></a>
  <a href="https://fluxfilament.github.io/kelvinscope/#6"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="24%" alt="Temperature log while a 3D-printer bed heats"></a>
  <a href="https://fluxfilament.github.io/kelvinscope/#7"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="24%" alt="Insulation check"></a>
  <a href="https://fluxfilament.github.io/kelvinscope/#8"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" width="24%" alt="Emissivity by material"></a>
</p>

<sub>Click a shot to see them all full size, in the [gallery](https://fluxfilament.github.io/kelvinscope/). Left to right, top to bottom: a line profile across a radiator · mould risk in a window corner · heat on photo, light theme · spots, an area and the visible blend · an isotherm in °F · the temperature log while a 3D-printer bed heats · the insulation check · emissivity by material.</sub>

## Install

- **APK:** download `kelvinscope-<version>.apk` from the
  [latest release](https://github.com/fluxfilament/kelvinscope/releases/latest)
  and open it on the phone. Releases are signed with the same key, so each
  one installs over the last.
- **Obtainium** watches the releases here and offers each new one:

  [<img src=".github/assets/badge_obtainium.png" height="48" alt="Get it on Obtainium">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.fluxfilament.thermalcam%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ffluxfilament%2Fkelvinscope%22%2C%22author%22%3A%22fluxfilament%22%2C%22name%22%3A%22Kelvinscope%22%7D)

- **F-Droid:** planned.

## What it does

- **Live view** at the sensor's own resolution (80×60 on the gen 3),
  about 9–10 frames per second. The size is read from the camera, not
  hardcoded.
- **Temperatures in °C or °F.** Up to nine spot meters you drag with a finger,
  each averaging 3×3 pixels, and each able to show how much hotter or
  colder it is than spot 1.
- **Measuring tools:** markers on the hottest and the coldest place; up to
  three areas with Max, average and Min inside; a line with a graph of the
  temperature along it.
- **Isotherm and alarm.** Everything above, below or between chosen
  temperatures is painted green, or shown as heat over the visible photo.
  The alarm beeps and vibrates while the hottest place is above a limit,
  or the coldest below one.
- **Building checks:** condensation and mould risk from the room's air
  temperature and humidity, and an insulation check (thermal index) from
  the room and outdoor temperatures.
- **Emissivity** from 0.10 to 1.00, by surface gloss or from fifteen
  everyday materials; the reflected temperature can be set too.
- **Temperature range:** automatic, or a fixed window, with a
  scale bar under the picture.
- **Visible-light overlay** from the camera's second lens, mixed in at any
  share from 5 % to visible only, with field-of-view and alignment
  adjustment.
- **Snapshots.** Each press saves a card to `Pictures/Kelvinscope` with the
  picture, spots, scale and settings on it. `Pictures/Kelvinscope/raw` gets,
  under the same name, the bare sensor picture, the sensor's 16-bit counts
  (`.pgm`), the markup (`.json`: spots, areas, line, isotherm, palette, scale
  window, the overlay and its alignment) and the camera's visible photo
  (`-visible.jpg`, the camera's own bytes marked with which way up they go).
  A `.pgm` can be exported as a CSV table of degrees.
- **Gallery.** Saved snapshots by day, to open, share (without the
  coordinates, if the card has them) or delete. The folder is chosen once in
  the system dialog; there is no storage permission.
- **Measure again later.** A snapshot opens with the tools and emissivity it
  was taken with. All of them and the note can be changed and saved, and
  taken back to how they were at the shot; the measured counts are never
  written to. Tap a spot or an area to move it a pixel at a time or delete
  just that one. The visible photo can be mixed in after the shot, drawn
  aside like a curtain and lined up with the heat for that snapshot alone.
- **Reports.** Several snapshots make one HTML file with the pictures, photos
  and tables. It shows the temperature under the pointer, prints, and needs
  neither the app nor the internet. The gallery lists the reports made.
- **Share as Thermal JPEG.** A snapshot can also be sent as a radiometric JPEG
  in FLIR's layout, made on the spot from its card, counts and visible photo
  and never saved beside them. Any gallery shows the card; the counts, the
  Planck constants, IR window, and the emissivity and reflected temperature
  last set in the editor are inside for programs that read FLIR's files.
  Checked with exiftool by `tools/fff_write_check.py --check`; FLIR's own
  desktop software has not been tried. Your calibration *correction* has no
  place in FLIR's format, so other programs show the temperatures without it,
  and the file's text field says so. Send it as a file: messengers that
  compress pictures throw the counts away.
- **Recording:** a temperature log of every spot, Max and Min once a
  second to a CSV file, with a graph of the last ten minutes on the
  picture; a time-lapse saved as a GIF and PGM frames.
- **Calibration.** Import your camera's own constants from a JPEG saved
  by the official app, then correct readings against melting ice,
  boiling water or a contact thermometer.
- Palettes: grayscale, iron, rainbow, arctic and lava; dark and light
  themes. Interface in English, Russian, German, Spanish, French and
  Portuguese (the last four machine-assisted and not yet reviewed by
  native speakers; corrections welcome).
- **No network, and one permission you are asked for only if you want
  it.** Vibration, for the alarm, is granted at install with no prompt.
  Location is optional: it is requested only when you turn on *Place of the
  snapshot* in Settings (off by default), is used only while the app is
  open, and only to write the coordinates onto your own snapshots. Snapshots
  go through the system media store and the one folder you choose for the
  gallery, and a JPEG for calibration is opened through the system file
  picker, one file at a time. Settings are left out of the cloud backup; a
  direct transfer to a new phone carries them.

## What has been tested, and what has not

| | |
|---|---|
| Tested | one FLIR ONE gen 3 (USB-C) on a Samsung Galaxy S21 |
| Reported working | FLIR ONE **Pro** (Lepton 3, 160×120), by its users; not tested by the author |
| Unknown | other FLIR ONE models with the same USB ID (`09cb:1996`) |
| Not supported | iPhone and Lightning models |

## Accuracy

The app converts sensor counts to temperature with FLIR's own radiometric
model: the Planck equation with emissivity, reflected temperature, the
protective window in front of the lens and the air. Its constants differ
from one camera to the next.

- **Built-in constants belong to the unit this app was developed on.**
  On another camera, readings can be off by degrees until you load your
  own. Save any picture with the official FLIR ONE app, then open
  *Calibration → Camera constants → From snapshot* and pick that JPEG.
- On the development unit, the model matches the official app within
  0.2 °C on three reference shots: melting ice at emissivity 0.60 and
  0.95, and boiling water. `PlanckTest` keeps it there.
- Treat readings as indicative, not as a certified measurement. The
  camera's own accuracy limits still apply, and emissivity matters more
  than anything else: bare metal reads tens of degrees off at the
  default.

## Building

Requires JDK 17+ and the Android SDK (compileSdk 37). The Gradle wrapper
is bundled.

```
./gradlew assembleDebug        # build
./gradlew installDebug         # install on a connected phone
./gradlew testDebugUnitTest    # unit tests, no camera needed
```

What changed between versions is in [CHANGELOG.md](CHANGELOG.md); how a
release is built and signed is in [RELEASING.md](RELEASING.md).

`tools/fff_parse.py` prints a camera's constants from a JPEG saved by
the official app, without exiftool. It leaves out the serial number.

## Contributing

Issues and pull requests are welcome. Please enable the pre-commit hook
once per clone:

```
git config core.hooksPath .githooks
```

It refuses a commit that carries a known camera serial number, or a JPEG
saved by the official FLIR app: those embed the serial number of the
camera that took them. CI runs the same check over the whole history.

## Credits and license

GPL-3.0-or-later, see [LICENSE](LICENSE). The USB protocol work builds on
two GPL-2.0-or-later reverse-engineering projects, credited in full in
[NOTICE](NOTICE):

- [fnoop/flirone-v4l2](https://github.com/fnoop/flirone-v4l2)
- [Miso98/hw-flir-one-gen3](https://github.com/Miso98/hw-flir-one-gen3)
