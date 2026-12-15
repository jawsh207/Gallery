# Changelog

What changed in each release, newest first. Each section becomes that release's notes.

## 0.5.1

### One Gallery
- Gallery Plus is now simply Gallery, and the smaller version without its features is no longer made. This update installs over either one and keeps your settings and Locked folder.
- If you had Gallery Plus: nothing changes but the name. People, names and tags are kept.
- If you had plain Gallery: you gain text in photos, People, Things and search by description. To do this, Gallery looks through your photos in the background, by default only while charging. It all happens on the phone, and Gallery still has no internet access. Each can be turned off in Settings, under Text and people.
- The download is bigger than plain Gallery was, about 88 MB instead of 7 MB, because it carries the recognition models.
- The file to download is now gallery-release.apk.

### Fixes
- The app icon is drawn in a way that app stores such as Zapstore can show correctly. It looks the same on your phone.

## 0.5.0

### People (Gallery Plus)
- Tag the people in a photo: the viewer's menu has People in this photo, listing every face found. Tap a face to choose who it is, someone new, or Not a person. Every face in a photo can be tagged.
- Tagged faces stay with that person, and faces that look like them follow.
- On a person's page: join them with another person when one person was split in two, or select photos to take out of them (Not them) or move to someone else.
- Pets are no longer mistaken for people: faces are checked while scanning, and ones that look like an animal's stay out of People. Photos already scanned are checked once more in the background.
- Marking a face Not a person also keeps out faces that look like it, so one or two marks clear a pet the check missed.
- A person is counted once per photo, so two lookalikes in the same photo are no longer joined.
- Names given before this update are kept, and tags survive editing a photo.

## 0.4.1

### Look
- Colours now match your phone's Settings app: pages are a shade deeper, so cards stand out from them.
- Search bars are white in light mode, like the one in Settings. Dark mode keeps its search bar as before.

## 0.4.0

### Home screen
- Memories widget: today's memory (On this day, Recent highlights or a busy day) with its name; tap to play it as a slideshow. On days without a memory it shows a favorite, a different one each day.
- Photo frame widget: a photo from your favorites, all photos or an album you choose, changing every three hours. Long-press it and open its settings to choose again; tap to open the photo.
- Both widgets can be resized and take their colours from your wallpaper. The Locked folder and trash never appear in them.
- Shortcuts: long-press Gallery's icon for Search, Favorites, Collage and the Locked folder.

## 0.3.1

### Fixes
- Zooming into a photo no longer turns the screen black.
- Edits saved over a photo now show straight away, in the viewer and the grid.

### Improvements
- "Edit" on a new screenshot can open Gallery's editor, and photos can be shared to "Edit in Gallery". The edit is saved over the original when the other app allows it, otherwise as a copy.
- The viewer's top and bottom bars sit on a darker band, so they're easier to read over bright photos.

## 0.3.0

### Photos and memories
- Stacks: bursts and quick runs of shots show as one tile in Photos, with a count. Selecting the tile selects the whole stack. Can be turned off in Settings.
- Memories now include Recent highlights (the last two weeks) and the past year's busiest days, alongside On this day.
- Undo: trashing, moving to an album and moving into the Locked folder can be undone from the message that follows.

### Albums and collections
- Choose which folders show in Photos (Settings → Folders in Photos, or an album's menu). Hidden folders stay albums and in search.
- Pin albums to the top, sort albums by most recent or name, and choose an album's cover from the viewer.
- Videos has its own tab and no longer has a tile in Collections.

### Editing
- New in the photo editor: one-tap Enhance, highlights, shadows, vignette and sharpen.
- Markup: draw with a pen or highlighter, or add text, in six colours.
- Video editor: trim, turn, crop to a shape, change the speed, remove the sound, and save a frame as a photo. Saved as a copy beside the original.
- Edit date & time: fix when a photo was taken, from the viewer's menu.

### Gallery Plus
- Things: photos sorted into Documents, Receipts, Selfies, Pets, Food, Landscapes, Flowers and Cars on the Collections tab.
- Text in photo: see and copy the text read in a photo, from the viewer's menu.

## 0.2.0

### Create
- New Create tab in the bottom bar for making new things from your photos, on the phone. The photos used aren't changed.
- Collage: put 2 to 9 photos in one picture. Choose a layout, a square, portrait, story or landscape shape, the spacing, rounded corners and a white or black background; tap two photos to swap them. Saved to Pictures/Gallery.
- Animation: turn a burst of photos into a short looping clip, with a speed control and an option to play there and back. Saved to Movies/Gallery.
- Video maker: a slideshow video of photos and clips, in a landscape, portrait or square frame, with music from your own audio files if you like. Saved to Movies/Gallery.
- Moods: eight new looks in the editor (Airy, Golden hour, Night lights, Film, Pastel, Crisp, Matte, and Teal & orange), also reachable from Create.

### Collections
- Tiles for Favorites, Videos, Screenshots, Recently added, Duplicates, the Locked folder and Trash at the top of Collections.
- Screenshots gathers your screenshots and screen recordings in one place.
- Recently added shows what arrived on your phone in the last 30 days, by the day it arrived.
- Reorder lets you put the tiles in the order you like.

## 0.1.0

The first release of Gallery: a local photo and video gallery for Android 16 and up, with no account, no cloud, no internet access and no Google services. It comes in two editions with the same app id: Gallery, and Gallery Plus, which adds on-device recognition for search. Either installs over the other.

### Browsing
- Photos grid of every photo and video, newest first, under Today, Yesterday, weekday and date headers; pinch between large, normal and month views, with a fast-scroll handle showing the month.
- Videos tab with every video.
- Collections: Favorites, Trash, and every folder as an album, camera and screenshots first. Make albums, and move or copy photos into them.
- On this day cards with photos from past years around today's date, played as a slideshow.
- Dates come from the photo itself, then its file name, then the file's change time; photos copied or moved out of the Locked folder keep their dates.

### Viewing and editing
- Full-screen viewer: swipe, pinch or double-tap to zoom, drag down to close, drag up for details including camera settings. Videos play in place; motion photos play their moment of video.
- Editor: crop (free or fixed shapes), straighten, rotate, flip, brightness, contrast, saturation, warmth and filters, with a live preview and hold to compare. Save over the original or as a copy.
- Slideshow, and set as home screen, lock screen or both.

### Organising
- Select by long-press and drag, or a whole day at once; share, favorite, add to an album or trash.
- Duplicates: finds copies and near-identical shots, suggests which to keep, and trashes the rest.
- Locked folder behind your screen lock, hidden from other apps, with screenshots blocked and never backed up.
- Opens photos and videos from other apps and the camera, and lets other apps pick photos from Gallery.

### Search
- Search by file or album name, year, month, or kind ("videos", "favorites", "screenshots"), from a search bar with Settings on its right.

### Gallery Plus
- Reads the text in photos so search finds it, using an 8-bit text reader that's twice as fast as the original model.
- Finds people's faces and groups them, so you can name people and search for them.
- Search by description, like "a black dog" or "old log cabin", worked out on the phone.
- Getting photos ready happens in the background, newest photos first, using the fast processor cores while charging, with a progress notification and a count in Settings → Text and people.

