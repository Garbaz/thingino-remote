# <img src="fastlane/metadata/android/en-US/images/icon.png" alt="" width="48" align="absmiddle"> Thingino Remote

[![GitHub](https://img.shields.io/badge/GitHub-Garbaz%2Fthingino--remote-blue?logo=github)](https://github.com/Garbaz/thingino-remote)
[![Release](https://img.shields.io/github/v/release/Garbaz/thingino-remote?include_prereleases)](https://github.com/Garbaz/thingino-remote/releases)
![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
[![Build](https://img.shields.io/github/actions/workflow/status/Garbaz/thingino-remote/build.yml?branch=main&label=build)](https://github.com/Garbaz/thingino-remote/actions/workflows/build.yml)
[![License](https://img.shields.io/github/license/Garbaz/thingino-remote)](LICENSE)

Android app to view and control cameras running [Thingino](https://thingino.com), the open-source firmware for IP
cameras, over the local network.

**This is an unofficial project, not affiliated with Thingino.**

- **Live preview** of the camera's video stream, with sound if you like
- **Pan and tilt**, for cameras with motors: draw an arrow to where the camera should look, use it like a joystick, or
  tap arrows; positions can be saved as presets
- **Recordings**: start and stop them, play them from the camera's storage, or download them to the phone. Clips the
  camera split a recording into are shown, played and downloaded as one.
- **Snapshots** at the camera's full resolution, to save or share
- **Camera settings**: recording quality, recording on boot or on motion, microphone, day/night mode, privacy
  screen and picture
- **Several cameras**: save them and switch between them

## Install

Requires Android 10 or newer.

- With [Obtainium](https://github.com/ImranR98/Obtainium), which also keeps the app up to date:
  [add Thingino Remote to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Garbaz/thingino-remote),
  or enter `https://github.com/Garbaz/thingino-remote` there as the app's source.
- Or download the APK from [Releases](https://github.com/Garbaz/thingino-remote/releases).

## Usage

The camera needs to be set up already, with Thingino installed and connected to the network.

In the app's settings, add the camera with its address and API key, which is in the camera's web interface under
Settings → Web Interface → API Access.

The joystick control needs a Thingino build with kernel 7 (the experimental camera profiles with `_k7` in their name).
The other ways to pan and tilt work with every version.

Developed with a WUUK Y0510. If something does not work with your camera, please report it with *Report issue* at the
bottom of the settings, which can include the app's log.

## Recordings on a computer

[tools/thingino-recordings.py](tools/thingino-recordings.py) lists a camera's recordings and fetches them, with their
clips joined. It needs Python and ffmpeg.

```sh
export THINGINO_API_KEY=…
tools/thingino-recordings.py 192.168.1.10                          # list them
tools/thingino-recordings.py 192.168.1.10 2026-12-26 -o ~/Videos   # fetch those of a day
```

## Build

```sh
git clone https://github.com/Garbaz/thingino-remote.git
cd thingino-remote
./gradlew assembleDebug
```

Needs JDK 21 and the Android SDK.

## License

GNU General Public License v3 or later, see [LICENSE](LICENSE).
