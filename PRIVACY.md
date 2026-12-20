# Privacy and deleting files

**Short version:** Pagecraft has no internet permission, so it cannot send your files or anything else off your phone. It never deletes or changes your files unless you are in the app and ask for it, and even then the old file goes to a Recycle bin first.

## What the app can and cannot do

| Permission | Why | What it means for you |
|---|---|---|
| *(no Internet)* | Not requested on purpose | Android blocks every network connection. No uploads, ads, analytics, crash reports or accounts. |
| All files access (Android 11+), or storage (Android 8–10) | So Pagecraft's file list can show your documents and let you tick many at once, and so Duplicates can search folders | Optional. If you refuse, the phone's own file picker is used instead and Duplicates is unavailable. |
| Camera | Only for the Scan tool, asked the first time you use it | Photos you scan stay on your phone. |
| Biometric | Unlocks your signature and confirms deletes with your fingerprint, face or phone PIN | Android does the check. Pagecraft never sees your fingerprint or PIN. |

There is no background service, alarm, start-at-boot receiver or notification. Pagecraft only runs while you have it open.

You can check all of this in [AndroidManifest.xml](AndroidManifest.xml).

## What is stored, and where

| What | Where | Who can see it |
|---|---|---|
| Files you make | `Download/Pagecraft` (documents) and `Pictures/Pagecraft` (pictures) | You and your other apps, like any file you save |
| Your signatures and initials | The app's private storage (PNG pictures) | Only Pagecraft. Not included in phone backups (`allowBackup="false"`). |
| App PIN (only if your phone has no screen lock) | The app's private storage, as a salted SHA-256 hash, never the PIN itself | Only Pagecraft |
| Settings and History list | The app's private storage | Only Pagecraft |
| Recycle bin | Hidden folder `.PagecraftBin` on your phone's storage | You. Hidden from galleries. It stays if you uninstall the app, so nothing in it is lost. |
| Working copies while a tool is open | The app's cache | Deleted when you leave the screen |

Your files are read only when you pick them, open them with Pagecraft or share them into it, and only to do the job you chose.

## Deleting files: the safety rules

These rules hold in every version since 6.0. A test in the code (`test/TestSafety.java`) fails if someone adds a new delete or rename without going through them.

1. **Saving makes a new file.** Your original stays as it is.
2. **Replace original is your choice.** Compress, Sign, Organise pages and Password offer **Replace original** when saving. You confirm it, then unlock with your fingerprint, face or PIN. The old file goes to the Recycle bin before the new one takes its name. This only works for PDFs picked from Pagecraft's own file list.
3. **Duplicates never ticks anything for you.** You tick the copies. A list shows exactly which files will go, then your fingerprint, face or PIN is asked every time. If your phone has no lock, it asks a second yes/no instead. It always keeps at least one copy of every group.
4. **Deleted files go to the Recycle bin**, not straight away.
5. **The Recycle bin is never emptied by itself.** Restore puts a file back where it was. If that name is taken, it picks a new name rather than overwriting. Deleting for good asks twice.
6. **The folder button opens your phone's file manager.** What you delete there is outside Pagecraft and does not go to its bin.

## Removing your data

- **Clear History:** History › Clear history. Clears the list only. The files stay.
- **Delete a signature:** the signatures screen, after unlocking.
- **Remove everything Pagecraft stored privately:** Android Settings › Apps › Pagecraft › Storage › Clear storage, or uninstall the app. This removes signatures, the app PIN, settings and History.
- **Files you made and the Recycle bin** are normal files on your phone. Uninstalling does not delete them. Delete `Download/Pagecraft`, `Pictures/Pagecraft` and the hidden `.PagecraftBin` folder with your file manager if you no longer want them.

## Questions

Open an issue on this repository. Please don't attach private documents.
