package app.pagecraft.pdf;

import java.io.Closeable;
import java.io.IOException;

/** An Office file built from page pictures. */
public interface PageDoc extends Closeable {
    /** wPt and hPt are the PDF page size in points. */
    void addPage(byte[] jpeg, double wPt, double hPt) throws IOException;
}
