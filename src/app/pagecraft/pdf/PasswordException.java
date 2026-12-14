package app.pagecraft.pdf;

import java.io.IOException;

/** The PDF needs a password, or the one given was wrong. */
public final class PasswordException extends IOException {
    public final boolean wrong;
    public PasswordException(boolean wrong) {
        super(wrong ? "Wrong password" : "This PDF needs a password");
        this.wrong = wrong;
    }
}
