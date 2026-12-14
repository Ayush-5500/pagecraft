# Pagecraft — plan for v3

## Done in v2.0 (2026-12-13, tested on the Android 14 emulator)
- Dark mode: Settings › Theme (Like phone / Light / Dark). Colours live in `Ui.palette()`, and each screen applies its theme in `BaseActivity.onCreate`. PDF pages and signatures stay on white (`Ui.PAPER`).
- Settings screen (`SettingsActivity`):
  - Default compress level and default page size for Photos to PDF.
  - How long signatures stay unlocked.
  - Change the app PIN.
  - Ask for file access.
  - Home screen editor (reorder with ▲▼, untick to hide).
- Tools live in `ToolList` with stable ids; the order is stored in `Prefs`.
- Pagecraft's own tick-box file picker (`PickerActivity`):
  - Tabs: Recent and Folders; search by name; "Other places" opens the phone's picker.
  - Needs All files access (`Files.java`; the manifest has MANAGE_EXTERNAL_STORAGE).
  - If access is refused, the phone's picker opens with a "press and hold" tip.
- Loading knows about Word/PowerPoint files and more photo types (`Store.kind`, `TAKE_OFFICE`), ready for v3.
- v1 → v2 upgrade keeps the saved signature (checked).

## Done in v3.0 (2026-12-13, tested on the Android 14 emulator)
`Pagecraft_v3.0.apk`. Everything not listed here moved to `V4_PLAN.md`.
- Convert photos (`ConvertActivity`): to JPEG, PNG, WebP, BMP, GIF, TIFF, ICO or PDF, many at once. BMP, GIF, TIFF and ICO are written by `pdf/ImageOut.java`.
- PDF to Word and PDF to PowerPoint, "Looks the same" style (`pdf/DocxOut.java`, `pdf/PptxOut.java`). Files made on the emulator opened in Word and PowerPoint.
- Find duplicates (`DupesActivity`, `pdf/Dupes.java`): exact copies and look-alike photos; keeps at least one of each group.
- Fixed: with an odd number of tools, the last tile on the home screen was invisible.
- Not checked: see "Still to check from v3.0" in `V4_PLAN.md`.

## The user's decisions for v3 (2026-12-13)
- Build everything from scratch: no outside libraries.
- Word/PowerPoint ("must"):
  - PDF → Word and PDF → PowerPoint, each with two styles: "Looks the same" (pages as pictures) and "Editable text" (layout may shift).
  - PowerPoint → PDF / JPEG.
  - Word → PDF.
  - Word ↔ PowerPoint.
  - Old .doc and .ppt files too.
- Photo converter:
  - Reads JPEG, PNG, HEIC/HEIF, WebP, AVIF, GIF, BMP, TIFF, DNG, ICO (+ TGA/QOI/PNM through Pagecraft's own decoders).
  - Writes JPEG, PNG, WebP, HEIC, BMP, GIF, TIFF, ICO, PDF.
  - Converts many photos at once.
- Duplicate finder:
  - Choose a folder (Documents, Download, Pictures, or the whole phone).
  - Two choices: "Exact copies" (size, then a SHA-256 hash) and "Maybe duplicates" (look-alike photos using a dHash, after applying EXIF rotation).
  - Never delete every copy in a group; ask before deleting; rescan afterwards.
- Testing: Android 14 emulator only (the user said so).

## Suggested approach for the Office work
- One shared model (slides: frames with text, pictures and tables; documents: flowing paragraphs, tables and pictures). Every reader (pptx, ppt, docx, doc, pdf) produces a model, and every writer consumes one.
- Render with Android Canvas → `android.graphics.pdf.PdfDocument` for PDF output, and onto a Bitmap for JPEG.
- PPTX:
  - Resolve placeholders slide → layout → master (both position and text styles).
  - Also handle theme colours (schemeClr with lumMod/lumOff), backgrounds, normAutofit fontScale, and sldSz.
- Writing PPTX needs a slide master, a slide layout and a theme, or PowerPoint shows a repair prompt.
- Old .doc/.ppt: write one OLE2/CFB reader.
  - .doc: piece-table text, basic character formatting, pictures.
  - .ppt: persist directory → slides → text atoms, shape anchors, pictures from the Pictures stream.
- Microsoft Word and PowerPoint are installed on this PC. Use them (PowerShell COM, with DisplayAlerts off) to make test files, including saving as 97-2003 .doc/.ppt, and to check that Pagecraft's output opens without a repair prompt.
- python-docx and python-pptx are installed in the scratchpad venv, for quick checks.

## Build
`pagecraft\build.ps1 -KeyStore "<PRIVATE folder>\pagecraft.jks" -KsPass <pw> -VersionCode 3 -VersionName "3.0"`. Run it from a PowerShell tool session; `powershell -File` is blocked here. The key password is in the PRIVATE folder README (the line containing "alias: pagecraft").
