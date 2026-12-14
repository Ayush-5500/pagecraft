import app.pagecraft.pdf.Bin;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

public class TestBin {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static File write(File f, String s) throws IOException {
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), s.getBytes("UTF-8"));
        return f;
    }

    static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), "UTF-8"); }

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("bin").toFile();
        File root = new File(base, "phone");
        File a = write(new File(root, "Download/x/a.txt"), "one");

        File binned = Bin.put(root, a);
        check(!a.exists() && read(binned).equals("one"), "put");
        check(Bin.list(root).size() == 1, "list");
        check(Bin.original(root, binned).getCanonicalFile().equals(a.getCanonicalFile()), "original");
        check(!Bin.movable(root, binned), "binned twice");

        write(a, "two"); // the name is taken again
        File back = Bin.restore(root, binned);
        check(back.getName().equals("a (1).txt") && read(back).equals("one") && read(a).equals("two"), "restore must not overwrite");
        check(Bin.list(root).isEmpty(), "restored entry left behind");

        File with = write(new File(base, "new.txt"), "newer");
        Bin.replace(root, a, with);
        check(read(a).equals("newer") && Bin.list(root).size() == 1 && read(Bin.list(root).get(0)).equals("two"), "replace keeps the old one");

        File empty = write(new File(base, "empty.txt"), "");
        try { Bin.replace(root, a, empty); throw new AssertionError("empty replacement accepted"); } catch (IOException expected) { }
        try { Bin.replace(root, a, new File(base, "missing")); throw new AssertionError("missing replacement accepted"); } catch (IOException expected) { }
        check(read(a).equals("newer"), "failed replace changed the file");
        check(a.getParentFile().list().length == 2, "half-written file left behind");

        check(!Bin.destroy(root, a) && a.exists(), "destroy outside the bin");
        File outside = write(new File(base, "outside.txt"), "o");
        check(!Bin.movable(root, outside), "outside the phone");
        check(!Bin.destroy(root, new File(root, Bin.NAME + "/../Download/x/a.txt")) && a.exists(), "destroy through ..");
        check(Bin.destroy(root, Bin.list(root).get(0)) && Bin.list(root).isEmpty(), "destroy");
        System.out.println("BIN CHECK PASSED");
    }
}
