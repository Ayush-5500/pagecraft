# Pagecraft — plan for v5.0 (start here)

Planned 2026-12-13. **All four items are done**: 1 and 2 as 5.1, 4 as 5.2, 3 as **5.3** (2026-12-14, `Pagecraft_v5.3.apk`, versionCode 8), with the two ⇄ pairs. Version 5 is finished; what is left is in `V6_PLAN.md`.

Keep 5.3 and the older APKs; build the next one as a new file.

## Build in this order

Times are rough guesses, not measurements.

| # | What | Guess |
|---|------|-------|
| 1 | (done, 5.1) Button that opens the phone's file manager | 0.5 h |
| 2 | (done, 5.1) History of converted files | 1 h |
| 3 | (done, 5.3) **Word → PDF** and **PowerPoint → PDF / JPEG** | 2–3 h |
| 4 | (done, 5.2) Home screen in sections, with paired tools combined | 1–2 h |

Total: about 4.5–6.5 hours.

### 1. File manager button
- The user wants an icon inside Pagecraft that opens the phone's own file manager (the Android "Files" app), to copy and paste there.
- Put it in the home screen's top bar, next to the settings gear, with a spoken label.
- Phones differ (Samsung "My Files" and others), so try more than one way of opening it and show a plain message if none works. Only the emulator can be tested.

### 2. History
- A screen listing what was converted: file name, date, where it was saved; tap to open or share; a "Clear history" button (clears the list, never the files).
- Every tool saves through `Store.save`, so record it there, once. Kept on the phone only.
- Starts empty: files made before v5.1 are not listed.
- A file that was moved or deleted shows as missing instead of failing.

### 3. Word → PDF, PowerPoint → PDF / JPEG
- `pdf/Office.java` already reads .docx and .pptx, but only titles, paragraphs, lists, bold/italic/underline, pictures and table text. Rendering needs much more: positions, fonts, sizes, colours, alignment, backgrounds. Extend its model; do not start a second reader.
- Render with Android Canvas → `android.graphics.pdf.PdfDocument` for PDF, and onto a Bitmap for JPEG.
- PPTX: resolve placeholders slide → layout → master; theme colours (schemeClr with lumMod/lumOff), backgrounds, normAutofit fontScale, sldSz.
- Converted pages will not match Word or PowerPoint exactly. That is the biggest unknown.

### 4. Home screen
The user finds it too spread out. Group by type, in compact columns, and give each pair one tile with a ⇄ symbol; the app picks the direction from the file chosen.

| Section | Tiles |
|---------|-------|
| PDF | Merge · Compress · Sign · Pages (organise + split) · Password |
| Convert | PDF ⇄ Word · PDF ⇄ PowerPoint · Word ⇄ PowerPoint · PDF ⇄ Pictures (PDF to JPEG + Photos to PDF) |
| Photos | Convert photos |
| Files | Find duplicates · History · My signatures |

- About three small tiles across; check large font sizes and narrow screens.
- Keep the Settings reorder/hide options working (stored tool ids change: map the old ids to the new tiles in `ToolList` / `Prefs`).
- The "What do you want to do?" list for shared files must still offer the right tools.

## The user's decisions (still apply)
- Build everything from scratch: no outside libraries.
- Word/PowerPoint is a "must":
  - PDF → Word and PDF → PowerPoint, each with two styles: "Looks the same" and "Editable text" (the second is in v6).
  - PowerPoint → PDF / JPEG. Word → PDF. Word ↔ PowerPoint.
  - Old .doc and .ppt files too (v6).
- Photo converter reads JPEG, PNG, HEIC/HEIF, WebP, AVIF, GIF, BMP, TIFF, DNG, ICO, TGA, QOI, PNM. It writes JPEG, PNG, WebP, HEIC, BMP, GIF, TIFF, ICO, PDF.
- Testing: Android 14 emulator only.
- Animations and the glass look come at the very end (v6).

## Already there
- v4.0: writes HEIC; PDF to Word and PowerPoint ("Looks the same"); Word ↔ PowerPoint with editable text (.docx/.pptx); find duplicates.
- v4.1: `pdf/ImageIn.java` reads TIFF, TGA, QOI and PNM; every tool gets this through `Images`.
  - Checked: 54 Pillow-made files plus hand-made bad files (`test/TestImageIn.java`); 8 converted on the emulator with matching pixels; a 24-megapixel TIFF converted.
  - Not read: TIFF pages after the first, BigTIFF, floating-point TIFF, separate colour planes, old-style JPEG in TIFF, `.pam`.

## Still to check
- v5.3: only one Word file and one 4-slide deck made on this PC were compared (both close to Office's own output). Try real files: charts, footnotes, SmartArt, text boxes, landscape pages, Indian-language text, very long documents. Charts and footnotes are not drawn. Table text in Word files sits slightly low.
- v5.1: the file manager button on Samsung and other phones; History on Android 9 and older. Light theme and History without all-files access passed on the emulator (2026-12-14). Fixed in the rebuilt 5.2: switching theme in Settings left the status bar icons in the old colour.
- Word ↔ PowerPoint only tried on small test files. Try long real ones, and files from Google Docs or LibreOffice.
- Saving HEIC on a real phone and on Android 8 and 9; opening it outside Android.
- The "never delete every copy" warning on screen (the rule is covered by `test/TestV3.java`).
- Cancel during a duplicate scan; the Documents, Pictures and whole-phone choices.
- Light theme on the newer screens. Upgrading from v2 keeps the saved signature.
- Reading AVIF, DNG, GIF, ICO and BMP in the converter. A real DNG matters most, because it starts like a TIFF.
- Sharing a .tga, .qoi or .pnm into the app from another app; TIFF from a real scanner; TIFFs in tools other than Convert photos.
- On 2026-12-13 the emulator held an empty `big48.bmp` from an earlier 48-megapixel test. Check that a failed save never leaves an empty file behind.
- `test/TestMain.java` (old PDF self-test) was not rerun; the PDF engine did not change.

## Test and build
- Desktop self-tests: compile `src/app/pagecraft/pdf/*.java` with `test/TestV3.java`, `test/TestOffice.java`, `test/TestLayout.java` and `test/TestImageIn.java`, then run `java TestV3 <outDir>`, `java TestOffice <outDir>`, `java TestLayout <outDir>` (or `java TestLayout <file>` to see what is read from a file), `java TestImageIn <outDir>`. For pictures from another program: `python test/make_images.py <dir>` (needs Pillow), then `java TestImageIn <dir> <dir>`.
- Word and PowerPoint are installed on this PC: use them (PowerShell COM, DisplayAlerts off) to make test files and to check output opens without a repair prompt.
- Emulator: AVD `pctest`.
- Build from a PowerShell session: `build.ps1 -KeyStore "<PRIVATE folder>\pagecraft.jks" -KsPass <pw> -VersionCode 9 -VersionName <next>`. The key password is in the PRIVATE folder's README.
