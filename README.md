# Gallery

A gallery app for Android 16 and up, built with Jetpack Compose and Material 3 Expressive,
laid out like the photo apps people already know: a date-grouped Photos grid, a Collections
tab for albums, favorites, videos and trash, a Create tab for collages, animations and videos,
and a full-screen viewer. It takes its colours
from the wallpaper, as Contacts and Dialtone do.

Everything stays on the phone. Gallery has no account, no cloud and no internet permission (the build strips it even if a library asks for it), and
uses no Google services: it reads and changes the photos and videos in Android's shared media
store, so other apps see the same favorites and trash.

## Screenshots

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200" alt="Photos, with memories and date headers"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200" alt="A photo in the viewer"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200" alt="Filters in the editor">

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200" alt="Collections and albums"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="200" alt="Search"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="200" alt="Making a collage, animation or video">

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="200" alt="Photos in the dark theme">

## Features

- **Photos:** every photo and video, newest first, under Today, Yesterday, weekday and date
  headers. Pinch to switch between large, normal and month views. A fast-scroll handle appears
  while scrolling and shows the month as you drag it.
- **Search:** a search bar across the top, as in Contacts, with Settings on its right. Search
  by file or album name, year, month, or kind ("videos", "favorites", "screenshots"), with
  shortcuts for each before you type.
- **Memories:** cards at the top of Photos: Recent highlights, On this day (photos from around
  today's date in past years) and busy days from the past year, each played as a slideshow.
- **Selecting:** long-press a photo, then keep your finger down and drag across others to
  select a run of them (the grid scrolls when you reach its edge). A circle by each date
  selects that whole day. Share, favorite, add to an album or trash the selection.
- **Viewer:** swipe between photos, pinch or double-tap to zoom, drag down to close, drag up
  for details. Videos play in place with a seek bar. Motion photos play their moment of video
  when they come up, and again from the Motion chip.
- **Editor:** crop (free or a fixed shape), straighten, rotate, flip, one-tap Enhance,
  brightness, contrast, saturation, warmth, highlights, shadows, vignette, sharpen, filters and
  moods, and Markup (pen, highlighter and text), with a live preview; hold the photo to compare. Save over the original
  or as a copy beside it. Motion photos, animated pictures, and ones bigger than 8192 pixels are
  saved as a copy, since saving over them would lose something; replacing an HDR photo, which
  loses its HDR, asks first. Markup stays on what it was drawn on when the photo is cropped or
  turned afterwards.
- **Edit from other apps:** "Edit" on a screenshot opens Gallery's editor, and photos can be
  shared to "Edit in Gallery".
- **Video editor:** trim, turn, cut to a shape, change the speed, remove the sound, and save
  a frame as a photo; saved as a new copy beside the original.
- **Details:** date and time, file name, folder, size, resolution, and the camera, aperture,
  shutter speed, ISO and focal length stored in the photo.
- **Videos:** a tab of its own with every video, newest first, selectable like Photos.
- **Collections:** tiles for Favorites, Screenshots, Recently added, Duplicates, the
  Locked folder and Trash, in an order you can change, then every folder with photos as an
  album (camera and screenshots first). Make new albums, and move or copy photos into albums.
- **Create:** make a collage of 2 to 9 photos, an animation from a burst of photos, or a
  slideshow video of photos and clips with music from your own audio files, all on the phone
  and saved as new files. Moods give a photo a named look, from Airy to Night lights.
- **Stacks:** bursts and quick runs of shots show as one tile in Photos (can be turned off).
- **Undo:** trashing, moving to an album and moving into the Locked folder can be undone from
  the message that follows.
- **Albums:** pin albums to the top, sort them by most recent or name, choose a cover, and
  choose which folders show in Photos (Settings → Folders in Photos).
- **Edit date & time:** fix when a photo (JPEG, PNG or WebP) or video (MP4 and similar) was taken, from the
  viewer's menu.
- **Slideshow:** from the viewer's menu; a new photo every four seconds, videos played to the
  end, tap to stop.
- **Duplicates:** finds copies of the same photo and near-identical shots taken moments apart,
  suggests which to keep, and trashes the rest in one go.
- **Locked folder:** move photos and videos into a private folder behind your screen lock
  (fingerprint, face, PIN, pattern or password). They're hidden from your photos and other
  apps, screenshots are blocked there, and it locks again when you leave the app. The folder
  stays on the phone: it isn't backed up and is deleted if Gallery is uninstalled.
- **Widgets:** Memories shows today's memory (or a favorite on days without one) and plays
  it as a slideshow when tapped. Photo frame shows a photo from Favorites, all photos or an
  album you choose, changing every three hours. Both are resizable and take the wallpaper's
  colours. The Locked folder and trash never appear in them.
- **Shortcuts:** long-press the app icon for Search, Favorites, Collage and the Locked folder.
- **Wallpaper:** set a photo as the home screen, lock screen or both, from the viewer's menu.
- **Other apps:** "Open with Gallery" and the camera's thumbnail open a photo or video in
  Gallery's viewer, even without photo access. Apps that ask to choose photos or videos can
  pick them from Gallery, one or several.
- **Settings:** photo access, Media management, On this day, Text and people, version and
  licenses.
- **Search by description:** search for what's in a photo, like "red car" or
  "old log cabin", worked out on the phone.
- **Things:** photos sorted into Documents, Receipts, Selfies, Pets, Food,
  Landscapes, Flowers and Cars on the Collections tab, worked out on the phone.
- **Copy text:** see and copy the text read in a photo, from the viewer's menu.
- **People:** finds faces in your photos on the phone and groups them into
  people at the top of Collections. Name someone and search their name to find their photos.
  Tag every face in a photo from the viewer's menu (People in this photo), join two people who
  are the same, or take photos out of someone or move them to someone else. Faces that are
  really pets are spotted and kept out, and anything marked "Not a person" stays out along
  with faces like it.
- **Text in photos:** reads the text in your photos in the background, on the
  phone (by default only while charging), so search finds signs, receipts, screenshots and
  documents. Latin alphabet languages.
- **Trash:** Android's own trash, shared with other apps. Items are deleted for good after
  30 days; restore or delete them sooner, one at a time, by selection, or all at once.

## Permissions

| Permission | Why |
| --- | --- |
| Photos and videos (`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`) | To show them. |
| Selected photos (`READ_MEDIA_VISUAL_USER_SELECTED`) | So Android can offer "Select photos" instead of all. Gallery then shows only those, with a card offering to allow all. |
| Photo locations (`ACCESS_MEDIA_LOCATION`) | Goes with photo access. Without it Android blanks out where a photo was taken whenever Gallery reads the file, so copies, edits and locked photos would lose it. Gallery doesn't show or use it. |
| Set wallpaper (`SET_WALLPAPER`) | For "Set as wallpaper". Granted without asking. |
| Biometrics (`USE_BIOMETRIC`) | Lets the Locked folder show Android's unlock prompt (fingerprint, face, or your PIN, pattern or password). Granted without asking; Gallery never sees your fingerprint or face. |
| Foreground service (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`) | Lets looking at photos for search keep going past Android's 10-minute limit for background work, with a notification showing progress, and lets a video finish saving after you leave the app. Granted without asking. |
| Notifications (`POST_NOTIFICATIONS`) | Asked once: shows the progress of getting photos ready for search. Saying no only hides the notification. |
| Media management (`MANAGE_MEDIA`) | Optional, turned on by you in Android's Settings → Apps → Special app access → Media management. With it, favoriting, trashing, deleting and moving go through without Android asking you to confirm each time. |

Gallery never asks where you are. The locations inside photos are only kept in them, never shown
or used.

Android's backup, and moving to a new phone, take only Gallery's settings. The text, faces and
names found in your photos stay on the phone, as does the Locked folder.

## Building

GitHub Actions builds two kinds of APK, each signed with its own key:

| | When | App | Artifacts |
| --- | --- | --- | --- |
| **Test build** | every push to `main`, PRs, manual runs | "Gallery Dev" (`app.roll.gallery.dev`) | `gallery-dev-apk` on the run page |
| **Release** | Actions → **Build release** → Run workflow; or pushing to the `release` branch | "Gallery" (`app.roll.gallery`) | `gallery-release.apk`, attached to a GitHub Release |

A release is tagged with the version name on line 2 of `version.txt` (line 1 is the version
code, which must go up with every release), and its notes come from that version's section of
`CHANGELOG.md`. Each run's page shows the APK's signing certificate SHA-256.

To build locally (JDK 21 and the Android SDK required):

```sh
scripts/plus/build.sh             # recognition models and runtime, once
./gradlew :app:assembleDev        # test build
./gradlew :app:assembleRelease    # release
./gradlew :app:testDebugUnitTest  # unit tests
```

The first line builds the recognition models and their runtime into `build/plus/`. It needs
Python 3, the Android NDK and Ninja, and compiles ONNX Runtime, which takes a while. CI does
this itself and caches the result until something in `scripts/plus/` changes.

Every CI build runs the unit tests (`app/src/test`) and `scripts/check-docs.py` first, and
stops if either fails.

For what each part of the app does and which file it's in, see
[docs/HOW-IT-WORKS.md](docs/HOW-IT-WORKS.md).

### Signing keys

Set as repository secrets (Settings → Secrets and variables → Actions):

| Secret | Value |
| --- | --- |
| `DEV_KEYSTORE_BASE64` | base64 of the dev keystore (alias `gallery-dev`) |
| `DEV_KEYSTORE_PASSWORD` | its password (store and key) |
| `RELEASE_KEYSTORE_BASE64` | base64 of the release keystore (alias `gallery`) |
| `RELEASE_KEYSTORE_PASSWORD` | its password (store and key) |

The certificates' SHA-256 fingerprints, to check an APK was signed with the right key:

| Key | SHA-256 |
| --- | --- |
| Dev (`app.roll.gallery.dev`) | `c21d38e8f8b32c887e38bc19f085e1d1b513f913c79902e2e7320c4898f34ccd` |
| Release (`app.roll.gallery`) | `b8a19f676dd4b5274599462f4fbadf27b417cda60083a0012941253f6683d19a` |

Without the dev key, test builds are signed with a throwaway key and the run says so; a
release refuses to build without its key.

## Zapstore

Gallery is set up for [Zapstore](https://zapstore.dev), the Nostr app store. `zapstore.yaml` is
the listing: where releases come from (each GitHub release's signed `gallery-release.apk` and its notes)
and the text the store shows.

Releases reach Zapstore through **Actions › Zapstore publish**, run from a phone after each
release. It needs a signer app that holds your Nostr key, such as Amber or nsec.app:

1. In the signer, make a bunker connection and copy its `bunker://` link.
2. Here, under **Settings › Secrets and variables › Actions**, add it as a secret named
   `SIGN_WITH`. The same link works for every app and every run.
3. Open **Actions › Zapstore publish › Run workflow**, give your `npub` and run it. Keep the
   signer open: it asks you to approve the connection, within three minutes, then each
   signature.

The first run also claims the app for your key, signing Zapstore's claim with the release key
from this repository's secrets; the key never leaves the run. A claim lasts about two years.
The run builds Zapstore's own publishing tool, zsp, with one added file
(`.github/zapstore/ci_proof_signer.go`) that does that signing. A small patch beside it
(`zsp-signer.patch`) keeps a relay that is down from blocking the request to your signer. The listing shows on zapstore.dev a few minutes
after a run. **Dry run** checks everything (listing, APK, claim) without a signer and sends
nothing.

**Zapstore claim** does the claim alone, for the **Claim this app** button on zapstore.dev:
paste the message it asks you to sign into **Actions › Zapstore claim › Run workflow**, then
copy the `signature:` and `cert:` lines from the run's summary back into the claim dialog.

## License

Apache License 2.0 (see `LICENSE`). Third-party parts are listed in `NOTICE`.

The app carries these texts too, in `app/src/main/assets/licenses/`. When `LICENSE` or `NOTICE`
changes, copy it there as `LICENSE.txt` or `NOTICE.txt`.
