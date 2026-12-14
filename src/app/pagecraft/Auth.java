package app.pagecraft;

import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * Asks for the fingerprint / face / phone PIN before the saved signature can be used.
 * If the phone has no screen lock at all, the app uses its own PIN instead.
 */
final class Auth {
    private Auth() {}

    private static long okUntil; // one unlock lasts a while (Settings), so placing several signatures is easy

    static boolean phoneLocked(Context c) {
        KeyguardManager km = c.getSystemService(KeyguardManager.class);
        return km != null && km.isDeviceSecure();
    }

    static boolean hasPin(Context c) { return prefs(c).contains("pin_hash"); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("auth", Context.MODE_PRIVATE); }

    static void unlock(BaseActivity a, Runnable ok) {
        if (SystemClock.elapsedRealtime() < okUntil) { ok.run(); return; }
        Runnable passed = () -> {
            okUntil = SystemClock.elapsedRealtime() + Prefs.unlockSeconds(a) * 1000L;
            ok.run();
        };
        if (phoneLocked(a)) phone(a, SIGNATURE, passed);
        else if (hasPin(a)) askPin(a, SIGNATURE, passed);
        else createPin(a, passed);
    }

    private static final String SIGNATURE = "Unlock your signature";

    /**
     * For things that can't be undone: asks every time, and an earlier signature unlock does not count.
     * A phone with no screen lock and no app PIN has nothing to check, so it asks a second time instead.
     */
    static void confirm(BaseActivity a, String title, Runnable ok) {
        if (phoneLocked(a)) phone(a, title, ok);
        else if (hasPin(a)) askPin(a, title, ok);
        else lastCheck(a, title, ok);
    }

    private static void lastCheck(BaseActivity a, String title, Runnable ok) {
        new AlertDialog.Builder(a).setTitle(title).setMessage("Are you sure? This is the last check.")
                .setPositiveButton("Yes", (d, w) -> ok.run())
                .setNegativeButton("Cancel", null).show();
    }

    private static void phone(BaseActivity a, String title, Runnable ok) {
        if (Build.VERSION.SDK_INT >= 29) biometric(a, title, ok);
        else keyguard(a, title, ok);
    }

    private static void biometric(BaseActivity a, String title, Runnable ok) {
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(a)
                .setTitle(title)
                .setSubtitle("Use your fingerprint, face or phone PIN");
        if (Build.VERSION.SDK_INT >= 30) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else {
            b.setDeviceCredentialAllowed(true);
        }
        try {
            b.build().authenticate(new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { ok.run(); }

                @Override public void onAuthenticationError(int code, CharSequence msg) {
                    if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED)
                        Ui.toast(a, String.valueOf(msg));
                }
            });
        } catch (RuntimeException e) {
            keyguard(a, title, ok); // some phones refuse this combination; the plain lock screen always works
        }
    }

    private static void keyguard(BaseActivity a, String title, Runnable ok) {
        KeyguardManager km = a.getSystemService(KeyguardManager.class);
        Intent i = km == null ? null : km.createConfirmDeviceCredentialIntent(title, "Enter your phone's PIN, pattern or password");
        if (i == null) { // no lock screen to ask; changing files still needs its second yes
            if (SIGNATURE.equals(title)) ok.run();
            else lastCheck(a, title, ok);
            return;
        }
        a.startFor(i, data -> { if (data != null) ok.run(); });
    }

    // ---------------- app PIN (only when the phone has no screen lock) ----------------

    static void createPin(BaseActivity a, Runnable ok) {
        LinearLayout box = Ui.box(a, true);
        int p = Ui.dp(a, 20);
        box.setPadding(p, Ui.dp(a, 8), p, 0);
        box.addView(Ui.text(a, "Your phone has no screen lock, so make a PIN for this app. It will be asked before your signature is used.", 15, Ui.TEXT, false));
        EditText p1 = pinField(a, "New PIN (4 to 8 digits)"), p2 = pinField(a, "Type it again");
        box.addView(p1);
        box.addView(p2);
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Protect your signature").setView(box)
                .setPositiveButton("Save PIN", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String s1 = p1.getText().toString(), s2 = p2.getText().toString();
            if (s1.length() < 4 || s1.length() > 8) { p1.setError("Use 4 to 8 digits"); return; }
            if (!s1.equals(s2)) { p2.setError("The two PINs are different"); return; }
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            prefs(a).edit().putString("pin_salt", hex(salt)).putString("pin_hash", hash(salt, s1)).apply();
            d.dismiss();
            ok.run();
        }));
        d.show();
    }

    private static void askPin(BaseActivity a, String title, Runnable ok) {
        long lockedUntil = prefs(a).getLong("pin_wait_until", 0);
        long now = System.currentTimeMillis();
        if (now < lockedUntil) {
            Ui.alert(a, "Too many wrong PINs", "Try again in " + ((lockedUntil - now) / 1000 + 1) + " seconds.");
            return;
        }
        EditText pin = pinField(a, "App PIN");
        LinearLayout box = Ui.box(a, true);
        int p = Ui.dp(a, 20);
        box.setPadding(p, Ui.dp(a, 8), p, 0);
        box.addView(pin);
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setView(box)
                .setPositiveButton("Unlock", null).setNegativeButton("Cancel", null).create();
        d.setOnShowListener(x -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            byte[] salt = unhex(prefs(a).getString("pin_salt", ""));
            if (hash(salt, pin.getText().toString()).equals(prefs(a).getString("pin_hash", ""))) {
                prefs(a).edit().putInt("pin_fails", 0).apply();
                d.dismiss();
                ok.run();
            } else {
                int fails = prefs(a).getInt("pin_fails", 0) + 1;
                SharedPreferences.Editor e = prefs(a).edit().putInt("pin_fails", fails);
                if (fails % 5 == 0) {
                    e.putLong("pin_wait_until", System.currentTimeMillis() + 30_000L * (fails / 5));
                    e.apply();
                    d.dismiss();
                    Ui.alert(a, "Too many wrong PINs", "Wait " + 30 * (fails / 5) + " seconds and try again.");
                    return;
                }
                e.apply();
                pin.setText("");
                pin.setError("Wrong PIN");
            }
        }));
        d.show();
    }

    private static EditText pinField(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setSingleLine(true);
        return e;
    }

    private static String hash(byte[] salt, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = pin.getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < 20000; i++) { // slow on purpose, so guessing all PINs takes long
                md.update(salt);
                md.update(h);
                h = md.digest();
            }
            return hex(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }
}
