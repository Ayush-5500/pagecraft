# Pagecraft — plan for v4

v4 is the part of v3 that did not fit on 2026-12-13. Most of it is the Office work.

## Already there (v3.0)
- Convert photos: writes JPEG, PNG, WebP, BMP, GIF, TIFF, ICO, PDF, many at once.
- PDF to Word and PDF to PowerPoint, "Looks the same" only (each page as a picture).
- Find duplicates: exact copies and look-alike photos.
- See "Done in v3.0" in `V3_PLAN.md` for what was and was not checked.

## To build, in this order

Times are rough guesses in working sessions of about one hour, not measurements. How closely converted pages must match the original is the biggest unknown.

| # | What | Guess |
|---|------|-------|
| 1 | Shared model, .docx and .pptx readers, Canvas renderer: **Word → PDF**, **PowerPoint → PDF / JPEG** | 2–3 h |
| 2 | Writers from the model: **Word ↔ PowerPoint** | about 1 h |
| 3 | Old **.doc** and **.ppt** (OLE2/CFB reader and both formats) | 2–3 h |
| 4 | **PDF → Word / PowerPoint, "Editable text"** (needs PDF text extraction; layout may shift) | 2–3 h |
| 5 | Converter: write HEIC | 1–2 h |
| 6 | Converter: read TIFF, TGA, QOI, PNM | 1–2 h |

Total: about 9–14 hours.

For 5: without libraries this means MediaCodec (HEVC) with MediaMuxer's HEIF output, which needs Android 9 or later (the app supports Android 8). Hide the choice on older phones, and check that the emulator has an HEVC encoder.

For 6: Android's `BitmapFactory` cannot read TIFF, TGA, QOI or PNM, so these need Pagecraft's own decoders. Loading turns them away today. TIFF has several compressions (none, PackBits, LZW, Deflate, JPEG), so it is most of the work.

## The user's decisions (2026-12-13, still apply)
- Build everything from scratch: no outside libraries.
- Word/PowerPoint is a "must":
  - PDF → Word and PDF → PowerPoint, each with two styles: "Looks the same" and "Editable text".
  - PowerPoint → PDF / JPEG. Word → PDF. Word ↔ PowerPoint.
  - Old .doc and .ppt files too.
- Photo converter reads JPEG, PNG, HEIC/HEIF, WebP, AVIF, GIF, BMP, TIFF, DNG, ICO, TGA, QOI, PNM. It writes JPEG, PNG, WebP, HEIC, BMP, GIF, TIFF, ICO, PDF.
- Testing: Android 14 emulator only.

## Approach for the Office work
- One shared model (slides: frames with text, pictures and tables; documents: flowing paragraphs, tables and pictures). Every reader (pptx, ppt, docx, doc, pdf) produces it and every writer consumes it.
- Render with Android Canvas → `android.graphics.pdf.PdfDocument` for PDF, and onto a Bitmap for JPEG.
- PPTX reading:
  - Resolve placeholders slide → layout → master (position and text styles).
  - Handle theme colours (schemeClr with lumMod/lumOff), backgrounds, normAutofit fontScale and sldSz.
- `pdf/PptxOut.java` already writes the slide master, layout and theme PowerPoint needs. Build the "Editable text" writers on it and on `pdf/DocxOut.java`.
- Old .doc/.ppt: one OLE2/CFB reader.
  - .doc: piece-table text, basic character formatting, pictures.
  - .ppt: persist directory → slides → text atoms, shape anchors, pictures from the Pictures stream.
- Word and PowerPoint are installed on this PC. Use them (PowerShell COM, DisplayAlerts off) to make test files, including 97-2003 .doc/.ppt, and to check that Pagecraft's output opens without a repair prompt.

## Still to check from v3.0
- The "never delete every copy" warning on screen (the rule itself is covered by `test/TestV3.java`).
- Cancel during a duplicate scan; the Documents, Pictures and whole-phone choices.
- Light theme on the new screens; sharing a file into the new tools.
- Upgrading from v2 keeps the saved signature.
- Reading HEIC, AVIF, DNG, GIF, ICO and BMP in the converter: only JPEG and PNG photos were tried.
- The older PDF self-test (`test/TestMain.java`) was not rerun; the PDF engine did not change.

## Test and build
- Desktop self-test: compile `src/app/pagecraft/pdf/*.java` with `test/TestV3.java`, then `java TestV3 <outDir>`.
- Emulator: AVD `pctest`.
- Build: `build.ps1 -KeyStore "<PRIVATE folder>\pagecraft.jks" -KsPass <pw> -VersionCode 4 -VersionName "4.0"`. Run it from a PowerShell session. The key password is in the PRIVATE folder's README.

## Done in v4.0 (2026-12-13)
- **Word ↔ PowerPoint** (row 2), both directions, as a new tool. Copies titles, text, bullets, numbering, bold/italic/underline, pictures and table text. Not copied: charts, SmartArt, drawn shapes, speaker notes, headers, footnotes, colours, fonts.
- **Save photos as HEIC** (row 5), on Android 9 and later.
- Checked: `test/TestOffice.java`; Word and PowerPoint opened the files made on the emulator and the slides looked right; HEIC photos saved on the emulator read back at the same size with nearly the same colours.
- Everything else moved to `V5_PLAN.md`.
