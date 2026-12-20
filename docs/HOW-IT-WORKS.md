# How Pagecraft works

Pagecraft is a native Android app in plain Java. It uses no outside libraries, no Gradle and no AndroidX. The PDF, Word, PowerPoint and picture handling was all written for this app.

It has two halves:

- **Front end** (`src/app/pagecraft/`): the screens you see. Android views built in code, not XML layouts.
- **Back end** (`src/app/pagecraft/pdf/`): the engine that reads and writes files. Most of it is plain Java that also runs on a computer, which is how the tests run without a phone.

```
 You ──► Screen (an *Activity) ──► Jobs / Store ──► Engine (pdf/*) ──► new file in Download/Pagecraft
              ▲                                         │
              └──────────── Ui, BaseActivity ◄──────────┘ progress, errors, "Saved ✓"
```

## The path of one job: Compress

1. **HomeActivity** shows the tiles from **ToolList** and opens **CompressActivity**.
2. **BaseActivity.pick** opens Pagecraft's own file list (**PickerActivity**), or the phone's picker if All files access is off.
3. **BaseActivity.load** copies the file into the app's cache (your original is only read) and checks it with **Jobs.check**: is it a PDF, does it need a password?
4. **CompressActivity** asks **Jobs** to make each level on a background thread and shows "12 MB → 685 KB" before you save.
5. You press Compress, and **Store.save** writes the result as a new file in `Download/Pagecraft`. If you chose **Replace original**, **Auth.confirm** checks it is you first, then **pdf/Bin.replace** moves the original to the Recycle bin.
6. **History** records the new file. The working copies in the cache are deleted when you leave the screen.

## Front end: `src/app/pagecraft/`

| File | What it does |
|---|---|
| `HomeActivity` | Home screen: sections, tiles, folder and settings buttons, and the "What do you want to do?" list for files shared into the app |
| `ToolList` | Every tool, with a stable id, so your order and hidden tools survive updates. Paired tiles (⇄) choose a direction from the file you pick. |
| `BaseActivity` | Shared by every screen: theme, file picking and loading, permission flow, cleanup of working files |
| `Ui` | Colours (light and dark), buttons, dialogs, press effect, animations |
| `PickerActivity` | Pagecraft's file list: Recent and Folders tabs, search, tick many files |
| `CombineActivity` | Merge and Photos to PDF: order, rotate, crop, clean scan |
| `CropView` | The crop frame for photos |
| `CompressActivity` | Compress levels, size estimates, Under a size limit |
| `SignActivity`, `PageSignView` | Place, resize and move a signature on a page |
| `DrawSignActivity`, `SignPad` | Draw a signature or initials |
| `SignaturesActivity`, `Signs` | The saved signatures, kept in private app storage |
| `Auth` | Fingerprint, face or phone PIN via Android's BiometricPrompt. Its own PIN only if the phone has no screen lock. |
| `PagesActivity` | Organise, split, and PDF to JPEG |
| `PasswordActivity` | Lock or unlock a PDF |
| `ConvertActivity` | Convert photos, and PDF to Word or PowerPoint |
| `OfficeActivity`, `OfficeDraw` | Word ⇄ PowerPoint, and Word or PowerPoint to PDF or JPEG. `OfficeDraw` draws pages with Android's Canvas. |
| `ScanActivity`, `ScanCamera`, `QuadView` | The camera scanner: live edges, auto-snap, page corners, book mode |
| `ReaderActivity`, `PagesView` | The PDF reader |
| `EditActivity`, `EditPageView`, `Mark` | Fill & write and Black out |
| `OpenActivity` | Takes files opened with or shared to Pagecraft |
| `QuickActivity` | Pages per sheet, Print, Excel to PDF, Photos in a PDF |
| `PhotoActivity` | Photo under a size, Resize, Remove location |
| `BatchActivity`, `ZipActivity` | Many at once, and ZIP files |
| `Heic` | Saves HEIC with the phone's own HEVC encoder (Android 9+) |
| `Images` | Opens any supported picture, the right way up, and makes thumbnails |
| `DupesActivity` | The duplicate finder screen |
| `BinActivity` | The Recycle bin screen: restore, delete for good, empty |
| `HistoryActivity`, `History` | What you made, to open or share again |
| `SettingsActivity`, `Prefs` | Settings and where they are kept |
| `Files` | All files access, and opening the phone's file manager |
| `Store` | Saves new files to `Download/Pagecraft` or `Pictures/Pagecraft`, file types, names |
| `Jobs` | The heavy work, run off the main thread |
| `Item` | One picked file and what is known about it |
| `ShareProvider` | Lets you share a result to another app without giving it access to anything else |

## Back end: `src/app/pagecraft/pdf/`

| File | What it does |
|---|---|
| `Parser`, `Pdf` | Reads PDF syntax into Java objects |
| `PdfReader` | Reads a whole PDF: cross-reference tables and streams, object streams, the page tree, broken files |
| `PdfWriter` | Writes a PDF by copying only what is still used, and can re-compress streams without loss (the "Tidy" level) |
| `PdfOps` | Merge, split, reorder, rotate and delete pages |
| `Security` | PDF passwords: reads RC4 and AES files, writes AES |
| `RasterPdfWriter` | Builds a PDF from pictures (Photos to PDF, and the Small/Medium/Strong compress levels) |
| `Tools` | Small shared helpers |
| `PdfText` | Takes the text out of a PDF and puts letters back into words, lines and paragraphs, for "Editable text" |
| `Office` | Reads .docx and .pptx, and converts Word ⇄ PowerPoint with editable text |
| `OfficeLayout` | What a Word or PowerPoint page looks like: sizes, colours, boxes, tables, pictures, slide layouts and themes |
| `DocxOut`, `DocxText`, `PptxOut` | Write Word and PowerPoint files that Office opens without a repair prompt |
| `Cfb` | Reads the container that old Office files use |
| `DocIn`, `PptIn` | Read Word and PowerPoint 97–2003 files and turn them into .docx and .pptx, so every tool works on them |
| `ImageIn` | Reads TIFF, TGA, QOI and PNM, which Android can't open |
| `ImageOut` | Writes BMP, GIF, TIFF and ICO |
| `Scan` | Finds page edges, straightens and cleans scanned photos |
| `Fields` | Reads and fills PDF form fields |
| `Excel` | Reads .xlsx files |
| `Pictures`, `PhotoInfo` | Gets photos out of PDFs; finds and removes location data |
| `Zips` | Makes and opens ZIP files, refusing unsafe names |
| `Dupes` | Finds exact copies (size, then a hash) and look-alike photos (a small picture fingerprint). A delete can never take every copy. |
| `Bin` | The Recycle bin: move in, restore without overwriting, replace an original safely |

## Resources

- `res/values/styles.xml`: the light and dark themes. `res/values-v31/styles.xml`: the glass blur behind pop-ups on Android 12+.
- `res/anim/`: the screen open and close animations.
- `res/mipmap-*`: the app icon.

## Building

`build.ps1` does what Gradle would: `aapt2` compiles the resources, `javac` compiles the Java, `d8` turns it into Android bytecode, then `zipalign` and `apksigner` finish and sign the APK. Steps are in the [README](../README.md#build-it-yourself).

## Tests

The tests run on a computer with JDK 17. From the repository folder:

```powershell
mkdir out
javac -encoding UTF-8 -d out src/app/pagecraft/pdf/*.java test/TestV3.java
java -cp out TestV3 out
```

| Test | Checks |
|---|---|
| `TestSafety` | Fails if new code deletes, renames or writes over files outside the approved paths. Run with `java test/TestSafety.java`. |
| `TestBin` | The Recycle bin: move, restore, name clashes, replace |
| `TestMain` | The PDF engine: read, merge, split, rotate, passwords, broken files |
| `TestV3` | Picture writers and the duplicate rule (never delete every copy) |
| `TestOffice` | Word ⇄ PowerPoint |
| `TestLayout` | Reading what Word and PowerPoint pages look like |
| `TestPdfText` | Taking editable text out of PDFs |
| `TestV7` | Scanner clean-up, forms, Excel, ZIP and the other 7.0 tools |
| `TestImageIn` | TIFF, TGA, QOI and PNM, including damaged files |
| `make_images.py`, `make_old.ps1` | Make test pictures (needs Pillow) and old .doc/.ppt files (needs Microsoft Office) |

Each test prints what it checked and ends with a PASSED line, or stops at the first failure.

The app itself was tested on an Android 14 emulator for every version. Every version's notes say what was checked and what was not: see [plans](plans/).
