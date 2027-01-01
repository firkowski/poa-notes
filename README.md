<img src="docs/icon.svg" width="96" alt="Poa app icon">

# Poa

> [!WARNING]
> This app is fully vibe-coded and made for my very specific use case. Proceed with caution.

> [!WARNING]
> This app is fully vibe-coded and made for my very specific use case. Proceed with caution.

A simple Android notes app with a home screen widget you can style. Your notes are plain Markdown
files in a folder you choose, so they also open in Obsidian and sync with Syncthing.

<p>
  <img src="docs/widget.png" width="250" alt="Three widgets on a home screen, each with its own colors">
  <img src="docs/add-item.png" width="250" alt="Adding an item to a list from the home screen">
  <img src="docs/widget-setup.png" width="250" alt="Widget setup with color, opacity and text options">
  <img src="docs/editor.png" width="250" alt="Editing a note with checkboxes">
  <img src="docs/reading.png" width="250" alt="The same note in the reading view">
  <img src="docs/pitch-black.png" width="250" alt="Note list in pitch black mode">
</p>

## Features

- **Widget:** choose the note, colors, opacity, text size and alignment. Tick off tasks right on the
  home screen.
- **Quick add:** tap the + on a widget, type and press Enter. The new item is on your list without
  opening the app.
- **Markdown:** tasks, headings, highlights, tags and `[[links]]`. While editing, tasks are
  checkboxes you can tap and lists have real bullets. Each note remembers whether you were editing or
  reading it.
- **Made for syncing:** edits from two devices are merged. If both changed the same line, the other
  version is kept in a separate conflict copy.
- **Private:** no internet access, no account, no ads. The app only sees the folder you pick.
- **Dark mode**, with a pitch black option.
- **Import** from Fossify Notes.
- **On your computer:** [Poa for GNOME](https://github.com/firkowski/poa-notes-desktop) puts the same
  lists in the top bar of your Linux desktop.

## Install

Needs Android 12 or newer.

1. Download the APK from [Releases](../../releases) and open it on your phone.
2. Pick the folder for your notes, for example one that Syncthing already shares.
3. Long-press the home screen, tap **Widgets**, and add Poa.

For updates, add this page's address to [Obtainium](https://github.com/ImranR98/Obtainium), or install
newer APKs over the old one. [What's new](CHANGELOG.md)

## Good to know

- Widgets normally update soon after a file changes, but Android decides when. A check about every
  15 minutes is the fallback.
- New items from a widget go below the last open task, so finished ones can stay at the end of the note.
- To hide the + on a widget, turn off **Show add button** in its settings: long-press the widget and tap
  the pencil.
- Renaming a note doesn't update `[[links]]` to it in other notes.

## Build

You need JDK 21 and the Android SDK.

```bash
./gradlew test assembleRelease
```

To sign with your own key, put it in a `signing` folder with a `signing.properties` file that sets
`storeFile`, `keyAlias` and `password`. Git ignores that folder. Never commit it.

New versions are built by GitHub, see [Releasing](docs/RELEASING.md).

## Credits and license

Modelled on [Fossify Notes](https://github.com/FossifyOrg/Notes), but not affiliated with it.
Licensed under the [GNU GPL v3](LICENSE).
