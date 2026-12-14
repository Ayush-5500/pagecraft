# Pagecraft — plan for v6.0

Planned 2026-12-13. Comes after `V5_PLAN.md`; the user's decisions and the build and test notes there apply here too. Build with `-VersionCode 9 -VersionName "6.0"`.

## Build in this order

Times are rough guesses, not measurements.

| # | What | Guess |
|---|------|-------|
| 1 | Old **.doc** and **.ppt** files | 2–3 h |
| 2 | **PDF → Word / PowerPoint, "Editable text"** | 2–3 h |
| 3 | Animations and glass look (**very last**) | 1–2 h |

Total: about 5–8 hours.

### 1. Old .doc and .ppt
- One OLE2/CFB reader, feeding the same model as `pdf/Office.java`, so they work in every Word/PowerPoint conversion.
- .doc: piece-table text, basic character formatting, pictures.
- .ppt: persist directory → slides → text atoms, shape anchors, pictures from the Pictures stream.
- Make 97-2003 test files with the Word and PowerPoint on this PC.

### 2. "Editable text" from PDF
- Needs text extraction from PDF. The writers can be reused: `pdf/PptxOut.java` (`addSlide`) and `pdf/DocxText.java`.
- Add it as the second style beside "Looks the same". Layout may shift; scanned pages have no text to extract and must say so.

### 3. Animations and glass look
The user asked for: animations when screens open and close, fluid motion, and a glass texture when a button is pressed.
- Do this after everything else in v6 works.
- One shared place (`Ui`, `BaseActivity`) so every screen gets it, not screen by screen.
- Android's own animation tools only (no libraries). Real background blur needs Android 12+; older phones get a see-through tint.
- Respect the phone's "remove animations" setting, and keep text readable in both light and dark.

## Done in v6.0 (2026-12-14)
All three items, plus the delete safeguard. APK: `Pagecraft_v6.0.apk`.
- **Old .doc/.ppt**: `pdf/Cfb.java`, `pdf/DocIn.java`, `pdf/PptIn.java`; test files made with `test/make_old.ps1`.
- **Editable text** from PDF: `pdf/PdfText.java`.
- **Animations and glass**: screen transitions and pop-ups in `res/values/styles.xml` + `res/anim`, blur behind pop-ups in `res/values-v31`, press effect in `Ui.clickable`.

## Safety rule (from the owner, must hold in every version)
Pagecraft must never delete or change the person's files unless they are in the app and ask for it.
- Saving makes a new file by default. Compress, Sign, Organise pages and Password also offer "Replace original" (6.1): dialog, then `Auth.confirm`, and the old file goes to the Recycle bin before the new one takes its name (`pdf/Bin.replace`). Only for PDFs picked in Pagecraft's own file list.
- Find duplicates: nothing is ticked automatically; a dialog lists the files, then `Auth.confirm` (fingerprint, face or PIN every time; a second yes/no if the phone has no lock). Files move to the Recycle bin.
- Recycle bin: hidden folder `.PagecraftBin` on the phone's storage. Restore never overwrites. Deleting for good asks twice. It is never emptied on its own.
- The home screen's folder button opens the phone's file manager; deletes made there do not pass through Pagecraft.
- No background service, alarm, receiver or internet permission.
- `java test/TestSafety.java` fails if a new delete, rename, `Bin` or ContentResolver-write call appears (it does not see a plain `FileOutputStream`). `test/TestBin.java` checks the bin itself (compile with `pdf/Bin.java`).
- Android's "All files access" permission itself allows writing and cannot ask per file, so the rule is kept by the app.

Checked on the PC: the desktop self-tests, and Word and PowerPoint opening the converted files. Checked on the Android 14 emulator: both old formats and PDF to editable Word convert; press effect, transitions and pop-up blur in light and dark; screens with animations off; editable Word text is the same as the PC's; delete safeguard (cancel at each step deletes nothing, approval deletes only the ticked file, with and without a screen lock).

Not checked: a real phone (some phone brands replace the screen animations); password-protected .doc/.ppt; PDF to editable PowerPoint on the emulator (PC only); the delete check on Android 8 or 9, or the fallback some phone brands need instead of the fingerprint prompt.

Known limits: pictures are left out of editable text; scanned PDFs have no text; double-spaced pages give one paragraph per line; some two-byte PDF fonts cannot be read.

## Test
Desktop: compile `src/app/pagecraft/pdf/*.java` with the `test/*.java` self-tests (`TestPdfText`, `TestOffice`, `TestLayout`, `TestV3`, `TestImageIn`).

## 6.1 (2026-12-14)
Recycle bin and "Replace original" (see Safety rule). APK: `Pagecraft_v6.1.apk`.
Checked on the Android 14 emulator: delete to bin, restore over a taken name, cancel and replace (Password lock), delete for good, empty bin. Not checked: a real phone; Android 8/9; Replace in Compress, Sign and Organise pages (same shared code, not clicked through).
