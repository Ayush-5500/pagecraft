import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The owner's rule: Pagecraft never deletes or changes their files without their permission.
 * Fails when a file gains or loses a delete, rename or ContentResolver-write call.
 * It does not see a plain FileOutputStream or ContentResolver.update: check new ones of those by hand. Before updating the list, check the new call:
 * it may only touch the app's own or temporary files, or be something the person chose and confirmed (Auth.confirm),
 * with the old version kept in the Recycle bin.
 * Run from the project folder: java test/TestSafety.java
 */
public class TestSafety {
    public static void main(String[] args) throws Exception {
        Pattern risky = Pattern.compile("\\.(delete|deleteOnExit|renameTo)\\(|Files\\.(delete|deleteIfExists|move|write)\\("
                + "|Bin\\.(put|replace|destroy)\\(|\\.openOutputStream\\(|openFileDescriptor|RandomAccessFile\\([^)]*\"rw|createDeleteRequest|createWriteRequest|createTrashRequest");
        Map<String, Integer> found = new TreeMap<>();
        try (var paths = Files.walk(new File("src").toPath())) {
            for (var p : (Iterable<java.nio.file.Path>) paths.filter(f -> f.toString().endsWith(".java"))::iterator) {
                Matcher m = risky.matcher(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                while (m.find()) found.merge(p.getFileName().toString(), 1, Integer::sum);
            }
        }
        Map<String, Integer> checked = new TreeMap<>(Map.ofEntries(
                Map.entry("BaseActivity.java", 1), // private copies in the cache
                Map.entry("Bin.java", 6), // the Recycle bin: moves, restores, and delete-for-good inside it
                Map.entry("BinActivity.java", 1), // Bin.destroy, after two yeses
                Map.entry("DupesActivity.java", 1), // Bin.put: ticked, confirmed, unlocked
                Map.entry("CompressActivity.java", 4), // temporary outputs
                Map.entry("Office.java", 2), // temporary rebuilt copies
                Map.entry("OfficeLayout.java", 1), // temporary rebuilt copy
                Map.entry("SignaturesActivity.java", 1), // calls Signs.delete, after asking
                Map.entry("Signs.java", 1), // the app's own signature pictures
                Map.entry("Store.java", 9), // the app's folders, temp files, and new files it has just made
                Map.entry("ScanActivity.java", 3), // its own photos and finished pages in the cache
                Map.entry("ZipActivity.java", 3))); // temporary outputs
        if (!found.equals(checked)) throw new AssertionError("Delete/rename calls changed.\n found   " + found + "\n checked " + checked);
        System.out.println("SAFETY CHECK PASSED");
    }
}
