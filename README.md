# Pagecraft

*Made by **[Ayush](https://github.com/Ayush-5500)** · [@Ayush-5500](https://github.com/Ayush-5500)*

**An offline PDF and document toolkit for Android.** Scan paper, read, fill, sign, merge, compress and lock PDFs. Convert between PDF, Word, PowerPoint and photos. Find duplicate files. Everything happens on your phone: the app has no internet permission, so your files can't leave the phone.

![Platform: Android](https://img.shields.io/badge/platform-Android%208%2B-3ddc84)
![Works offline](https://img.shields.io/badge/works-100%25%20offline-5b4be8)
![No ads, no tracking](https://img.shields.io/badge/ads-none-ff6b8b)
![Latest: v7.0](https://img.shields.io/badge/latest-v7.0-orange)
![License: MIT](https://img.shields.io/badge/license-MIT-blue)

| Home | Compress | Dark mode |
|---|---|---|
| ![Home screen with PDF, Convert, Photos and Files sections](docs/screenshots/home-light.png) | ![Compress screen showing 12 MB to 685 KB before you save](docs/screenshots/compress.png) | ![The home screen in dark mode](docs/screenshots/home-dark.png) |

| Read PDFs (new in 7.0) | Fill and write (new in 7.0) |
|---|---|
| ![PDF reader showing a two-page garden plan](docs/screenshots/reader.png) | ![Fill and write screen with a name, a date and two highlighted lines](docs/screenshots/fill-write.png) |

| Tick many files | Put them in order | Find duplicates |
|---|---|---|
| ![Pagecraft's file list with three files ticked](docs/screenshots/picker.png) | ![Merge screen with numbered files and up/down buttons](docs/screenshots/merge.png) | ![Duplicate finder showing three groups of copies](docs/screenshots/duplicates.png) |

**A short tour:** ![Animated tour of the main screens](docs/tour.gif)

**Video:** [compressing a 12 MB scan to 685 KB](docs/demo-compress.mp4) (35 seconds, no sound).

## Download

- **Latest:** open [Releases](../../releases/latest) and download **Pagecraft-v7.0.apk**.
- **Older versions:** every version from 1.0 to 7.0 is kept on the [Releases](../../releases) page. What changed in each one is in the [changelog](CHANGELOG.md).

Every version is signed with the same key, so a newer APK installs over an older one and keeps your saved signatures and settings.

## Features

**New in 7.0**
- **Scan:** paper or an open book into a PDF with the camera. Edges are found, pages straightened and cleaned.
- **Read PDF:** zoom, night mode, search the whole file, reopens where you stopped.
- **Fill & write:** forms, text, ticks, dates, highlighter, underline, pen and notes. **Black out** removes private details for good.
- **Open with Pagecraft** from WhatsApp, Chrome or any app.
- **Many at once**, **Pages per sheet**, **Print**, **Excel to PDF**, **Photos in a PDF**.
- **Photo under a size**, **Resize photos** (passport, signature), **Remove location**, **ZIP files**.

**PDF tools**
- **Merge:** join PDFs and photos into one PDF. Put them in order with ▲ ▼ before saving. Rotate and crop photos, or turn on clean scan for paper photos.
- **Compress:** shows the size *before you save*, for example 12 MB → 685 KB. Four levels: Tidy (keeps text sharp), Small, Medium and Strong, plus **Under a size limit** for upload forms ("under 200 KB").
- **Sign:** draw your signature once. It is locked behind your fingerprint, face or phone PIN. Place it on any page, then resize and move it. Initials work too.
- **Pages:** rotate, delete and reorder pages, or split out pages into new PDFs.
- **Password:** lock a PDF with AES encryption, or remove a password you know.

**Convert**
- **PDF ⇄ Word:** "Looks the same" (each page as a picture) or "Editable text". Word to PDF.
- **PDF ⇄ PowerPoint:** both styles too. PowerPoint to PDF, or to JPEG pictures.
- **Word ⇄ PowerPoint:** a document becomes slides, slides become a document.
- **PDF ⇄ Pictures:** PDF pages to JPEG, photos to a PDF.
- Old **.doc** and **.ppt** files (Office 97–2003) work as well as .docx and .pptx.

**Photos**
- **Convert photos** reads JPEG, PNG, HEIC/HEIF, WebP, AVIF, GIF, BMP, TIFF, DNG, ICO, TGA, QOI and PNM. It writes JPEG, PNG, WebP, HEIC, BMP, GIF, TIFF, ICO and PDF, many files at once.

**Files**
- **Duplicates:** find exact copies, or "maybe duplicates" (photos that look alike). Nothing is ticked for you, and it always keeps at least one copy.
- **Recycle bin:** deleted and replaced files wait here until you restore them or remove them for good.
- **History:** open or share anything you made before.
- A button that opens your phone's own file manager.

**Comfort**
- Light, dark, or like your phone. Smooth screen animations and a glass effect on pop-ups (Android 12+).
- Rearrange or hide the home screen tools in **Settings**.
- Pagecraft's own file list: tick many files at once, search by name, browse folders.
- Share files into Pagecraft from any app.

## Your files are safe

- **No internet.** The app has no internet permission at all. Nothing is uploaded, and there are no ads, accounts or tracking. See [PRIVACY.md](PRIVACY.md).
- **Your originals are never touched unless you ask.** Saving makes a new file. If you choose **Replace original**, the old file goes to the Recycle bin first.
- **Deleting asks twice.** Deleting duplicates needs your fingerprint, face or PIN every time, and the files go to the Recycle bin. The bin is never emptied by itself. The full rules are in [PRIVACY.md](PRIVACY.md#deleting-files-the-safety-rules).

## Install on Android, step by step

1. On your phone, open [Releases](../../releases/latest) and tap **Pagecraft-v7.0.apk** to download it.
2. Open the downloaded file. If Android asks, allow installing apps from your browser or file manager. This is needed once.
3. Tap **Install**, then **Open**.
4. The first time you open it, Pagecraft asks you to draw your signature. You can skip this and do it later.
5. When you first pick files, it asks for **All files access**. Allow it so you can tick many files at once and use Duplicates. If you say no, the phone's own file picker is used instead.

Needs Android 8.0 or newer. It was tested on an Android 14 emulator. Version 7.0 has not been tried on a real phone yet, so the scanner camera especially may need fixes.

## Build it yourself

No Android Studio, Gradle or libraries are needed. Everything, including the PDF engine, is plain Java written for this app.

1. Install **JDK 17** and the **Android SDK** with **build-tools 34.0.0** and **platform android-34**.
2. Make your own signing key once (keep it private and back it up):
   ```powershell
   keytool -genkeypair -keystore pagecraft.jks -alias pagecraft -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Pagecraft"
   ```
3. Build from PowerShell in this folder:
   ```powershell
   .\build.ps1 -KeyStore "C:\path\to\pagecraft.jks" -KsPass "<your password>" -VersionCode 11 -VersionName "7.0"
   ```
   The app appears as `Pagecraft_v7.0.apk`. If your JDK or SDK is somewhere else, add `-Jdk` and `-Sdk`.

An APK you build has a different key from the official releases, so it installs as an update only over your own builds. To release a new version, raise `-VersionCode`.

**Tests (on a computer, no phone needed):** compile `src/app/pagecraft/pdf/*.java` together with a test from `test/`, then run it. For example, `TestSafety` fails if new code tries to delete or rename files. See [How it works](docs/HOW-IT-WORKS.md#tests).

## How it works

The short version: the screens are plain Android views written in Java, and the work is done by Pagecraft's own engine in `src/app/pagecraft/pdf/`. It reads and writes PDF, Word, PowerPoint and many picture formats without any outside library.

```
src/app/pagecraft/        Screens (front end): home, tools, file list, settings
src/app/pagecraft/pdf/    Engine (back end): PDF, Word, PowerPoint, pictures, duplicates, recycle bin
res/                      Icon, themes and screen animations
test/                     Self-tests that run on a computer
AndroidManifest.xml       Permissions and screens (note: no INTERNET permission)
build.ps1                 Builds and signs the APK without Gradle
docs/                     Screenshots, video, plans for every version, and the guides below
```

More detail:
- [How it works](docs/HOW-IT-WORKS.md): front end, back end, every file, and the tests.
- [The prompts](docs/PROMPTS.md): what the owner asked for in each version.
- [Version plans](docs/plans/): the working notes written while each version was built.
- [Changelog](CHANGELOG.md) · [FAQ](FAQ.md) · [Privacy and deleting](PRIVACY.md)

## Known limits

- Converted Word and PowerPoint pages look close to the original, but not identical. Charts, footnotes and SmartArt are not drawn.
- "Editable text" from a PDF leaves out pictures. Scanned PDFs have no text to take out.
- Password-protected .doc and .ppt files are not supported.
- Curved book pages are not flattened by Scan.
- Tested on the Android 14 emulator; 7.0 not yet on a real phone. Some phone brands change the unlock prompt or the screen animations.

## Contributing

Issues and pull requests are welcome. For a bug, open an issue with your phone model, your Android version and the steps that cause it. Please keep the two house rules: no internet permission, and no file is deleted or changed without the person asking.

## License

[MIT](LICENSE) © 2026 [Ayush](https://github.com/Ayush-5500) ([@Ayush-5500](https://github.com/Ayush-5500)).

You are free to use, change and share this app. The licence asks you to keep the copyright line above, so please credit Ayush when you use it. Built with the help of [Claude](https://claude.ai).
