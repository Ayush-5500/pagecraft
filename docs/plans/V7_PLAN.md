# Pagecraft v7.0: where it stands (2026-12-21)

`Pagecraft_v7.0.apk` (versionCode 11, signed with the pagecraft key) is built and tried on the Android 14 emulator.
Not on GitHub (still 6.1) and not tried on a real phone.

## Checked
- Desktop tests, all passed: TestMain, TestV3, TestV7, TestBin, TestOffice, TestPdfText, TestLayout, TestImageIn, TestSafety.
- New v7 screens on the emulator: reader, fill and write (all marks), black-out, scanner (auto-snap, page edges, book mode,
  restore after the app is closed), sharing and "open with", pages per sheet, print screen, Excel to PDF, photos in a PDF,
  photo under a size, resize, remove location, batch, ZIP make and open.
- Older tools: merge, lock, unlock, organise, split, PDF to Word, PDF to PowerPoint, Word to PowerPoint,
  PDF to pictures, convert photo, sign with PIN, duplicate search, history, settings. No crashes.
- Fixed during the trials: delete button hidden under the resize button on small marks; opening the app by its icon
  threw away an open tool screen (singleTask removed); same button overlap fixed on the signing
  screen (PageSignView, built after the trials, not tried on screen).

## Not checked
- On screen: saving a single-file Compress (only the size estimate was seen), opening the organised file to
  check the turned page, Word to PDF, PowerPoint to PDF or pictures, deleting duplicates, "Replace original", Recycle bin with
  files in it, the My signatures screen.
- Nothing on a real phone: focus, speed and the auto-snap limits (STILL=5, MOVING=14, STEADY=3) need one.

## Known limits
- Curved book pages are not flattened. Blacked-out pages become pictures, so their text can't be searched.

## Open
- Crop margins (#9): not built, the owner has not said yes or no.
- Uploading to GitHub needs the owner's permission each time.
