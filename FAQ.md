# Pagecraft: questions and common problems

## Basic questions

**Is it free?** Yes. There are no ads, accounts or in-app purchases.

**Does it need the internet?** No. It doesn't even have permission to use it. Everything works in flight mode.

**Are my files uploaded anywhere?** No. Android blocks the app from every network. See [PRIVACY.md](PRIVACY.md).

**Which phones does it work on?** Android 8.0 or newer. Saving HEIC photos needs Android 9 or newer. The glass blur on pop-ups needs Android 12 or newer; older phones get a plain see-through look.

**Where are my new files?** In `Download/Pagecraft` for documents and `Pictures/Pagecraft` for pictures. **History** on the home screen lists them all.

**Will it change or delete my original file?** Not unless you ask. Saving makes a new file. If you choose **Replace original**, the old file goes to the **Recycle bin** first, so you can get it back.

**Why does it ask for "All files access"?** So its file list can show your documents and let you tick many at once, and so Duplicates can search your folders. It's optional. Without it, the phone's own picker is used. To tick many files there, press and hold the first one.

**Why does it ask for my fingerprint?** Before your signature is used, and before files are deleted or replaced. Android checks it, and Pagecraft never sees your fingerprint. If your phone has no screen lock, Pagecraft asks you to make a PIN just for the app.

**Why does it ask for the camera?** Only for **Scan**. If you say no, everything else still works.

**How do I update?** Download the newer APK from [Releases](../../releases) and install it over the old one. Your signatures and settings stay.

**Can I go back to an older version?** Android won't install an older version over a newer one. Uninstall first, but that removes your saved signatures and settings. Your saved files and the Recycle bin stay.

## Compress

**Why does "Tidy" say it won't get smaller?** Tidy only squeezes the file without changing how anything looks. Some PDFs are already as small as that allows. Use Small, Medium or Strong instead.

**After compressing, I can't select the text.** Small, Medium and Strong turn each page into a picture, which is what makes them so small. Use Tidy if you need the text.

**The upload form wants it under 200 KB.** Use **Under a size limit**, type 200 and choose KB. Pagecraft picks the best quality that fits.

## Converting

**My Word or PowerPoint file looks a little different after converting.** Pagecraft draws pages itself, offline, so the result is close but not identical to Microsoft Office. Charts, footnotes and SmartArt are not drawn yet.

**"Looks the same" or "Editable text"?** "Looks the same" puts each PDF page in as a picture, so it looks exactly right but can't be edited. "Editable text" takes out the text so you can edit it. The layout may shift and pictures are left out.

**It says the PDF has no text.** It's a scan: the pages are photos of paper. Use "Looks the same" instead.

**My old .doc or .ppt won't open.** Password-protected Office 97–2003 files aren't supported. Open it in Office, remove the password, and try again.

## Duplicates and the Recycle bin

**What is "Maybe duplicates"?** Photos that look alike, for example the same photo saved at a different size. Always check them before deleting.

**Why isn't anything ticked?** On purpose. You choose every file that goes. "Tick all extra copies" ticks every copy except the oldest in each group.

**I deleted the wrong file.** Open **Recycle bin** on the home screen and tap **Restore**. Files stay there until you remove them yourself.

**I deleted a file from the folder button.** The folder button opens your phone's own file manager. Deletes made there don't go to Pagecraft's bin. Check your file manager's own trash.

**Where is the Recycle bin on my phone?** In a hidden folder called `.PagecraftBin` in your phone's main storage. It's hidden from your gallery and stays even if you uninstall Pagecraft.

## Common problems

**"App not installed"**
- You may have a Pagecraft signed with a different key, for example one you built yourself. Uninstall it, then install the official APK.
- Make sure the download finished. A partly downloaded APK won't install.

**"For your security, your phone is not allowed to install unknown apps"**
Tap **Settings** on that message, turn on **Allow from this source** for your browser or file manager, and go back.

**Play Protect warns about the app**
That happens for apps that aren't from the Play Store. Tap **More details › Install anyway**. All the code is in this repository, so anyone can check what it does. You can also compare the download with [CHECKSUMS.txt](CHECKSUMS.txt).

**The fingerprint prompt doesn't appear**
Some phone brands handle it differently. Pagecraft then falls back to your phone's lock screen PIN, pattern or password.

**A huge PDF is slow**
Everything happens on your phone, so a 700 MB PDF can take about a minute to measure. Keep the screen on and wait for the sizes to appear.

## Still stuck?

Open an issue with your phone model, Android version and the steps that cause the problem. Please don't attach private documents.
