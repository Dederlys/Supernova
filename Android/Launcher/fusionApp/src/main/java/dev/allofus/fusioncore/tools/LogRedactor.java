package dev.allofus.fusioncore.tools;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks what identifies the player in the diagnostic files before they leave the device.
 * The files on the device are left as they are; only the copies in the shared zip change.
 *
 * The game writes its saved profile data to its own log in clear text (the date of birth
 * among them, after "Decrypted string:") and logs the account identifiers of the player
 * (32 hexadecimal digits). Neither helps to understand a failure. The same lines sit in the
 * blackbox files, whose ring keeps the recent log lines.
 *
 * Masked: the saved data blocks, account identifiers, sign-in tokens and e-mail addresses.
 * Kept: player names, which the mods' own messages need to stay readable.
 */
final class LogRedactor {
    /** Written in place of a saved data block of a text log. */
    static final String NOTE = "[masked by Supernova: saved profile data]";
    private static final String MASK = "<masked>";
    private static final byte FILL = '*';
    private static final String SAVED_DATA_MARKER = "Decrypted string:";

    /** The start of a BepInEx log record: "[Level  :  Source] ". */
    private static final Pattern RECORD_START = Pattern.compile("^\\[[A-Za-z, ]{1,32}:[^\\]]{1,64}\\]");
    /** Epic account and product user identifiers; longer hexadecimal runs (commit hashes) do not match. */
    private static final Pattern ACCOUNT_ID = Pattern.compile("(?<![0-9A-Za-z])[0-9a-fA-F]{32}(?![0-9A-Za-z])");
    private static final Pattern TOKEN = Pattern.compile("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]*");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}");
    /** The dated fields of the saved age data, for a block whose start was cut off. */
    private static final Pattern PROFILE_VALUE = Pattern.compile("(\"(?:dateOfBirth|latestSetDate)\"\\s*:\\s*)\"[^\"]*\"");
    /** A saved data block inside one ring record: up to the end of the record. */
    private static final Pattern SAVED_DATA_IN_RECORD = Pattern.compile(Pattern.quote(SAVED_DATA_MARKER) + "([^\\n]*)");

    private boolean inSavedData;

    /**
     * Takes the lines of a BepInEx log in order. Returns the line to write, or null for a
     * line that is dropped (the body of a saved data block).
     */
    String line(String line) {
        if (inSavedData) {
            if (!RECORD_START.matcher(line).find()) {
                return null;
            }
            inSavedData = false;
        }
        String masked = text(line);
        int marker = masked.indexOf(SAVED_DATA_MARKER);
        if (marker < 0) {
            return masked;
        }
        inSavedData = true;
        return masked.substring(0, marker + SAVED_DATA_MARKER.length()) + " " + NOTE;
    }

    /** Masks identifiers, tokens, e-mail addresses and the dated profile fields in any text. */
    static String text(String text) {
        String out = ACCOUNT_ID.matcher(text).replaceAll(MASK);
        out = TOKEN.matcher(out).replaceAll(MASK);
        out = EMAIL.matcher(out).replaceAll(MASK);
        return PROFILE_VALUE.matcher(out).replaceAll("$1\"" + MASK + "\"");
    }

    /**
     * Returns a copy of a blackbox file whose ring has the same things overwritten with '*',
     * byte for byte, so that the layout and every offset stay valid. The header (crash slot,
     * memory readings, hang records, module table) holds no text of the game and is kept.
     */
    static byte[] blackbox(byte[] file) {
        byte[] out = Arrays.copyOf(file, file.length);
        if (file.length < 40) {
            overwrite(out);
            return out;
        }
        ByteBuffer head = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        long headerSize = head.getInt(8) & 0xFFFFFFFFL;
        long ringSize = head.getInt(12) & 0xFFFFFFFFL;
        if (headerSize < 40 || ringSize == 0 || headerSize + ringSize > file.length) {
            // Not the layout this class knows: mask the whole file rather than nothing.
            overwrite(out);
            return out;
        }
        int ring = (int) ringSize;
        int base = (int) headerSize;
        // The oldest byte of a full ring is the next one to be written; reading from there
        // puts the records in order, so one that wraps around the end is seen whole.
        int start = (int) Long.remainderUnsigned(head.getLong(32), ringSize);
        byte[] linear = new byte[ring];
        System.arraycopy(file, base + start, linear, 0, ring - start);
        System.arraycopy(file, base, linear, ring - start, start);
        overwrite(linear);
        System.arraycopy(linear, 0, out, base + start, ring - start);
        System.arraycopy(linear, ring - start, out, base, start);
        return out;
    }

    private static void overwrite(byte[] data) {
        // One char per byte, so match offsets are byte offsets.
        String view = new String(data, StandardCharsets.ISO_8859_1);
        fill(data, SAVED_DATA_IN_RECORD.matcher(view), 1);
        fill(data, ACCOUNT_ID.matcher(view), 0);
        fill(data, TOKEN.matcher(view), 0);
        fill(data, EMAIL.matcher(view), 0);
        Matcher profile = PROFILE_VALUE.matcher(view);
        while (profile.find()) {
            Arrays.fill(data, profile.end(1), profile.end(), FILL);
        }
    }

    private static void fill(byte[] data, Matcher matcher, int group) {
        while (matcher.find()) {
            Arrays.fill(data, matcher.start(group), matcher.end(group), FILL);
        }
    }
}
