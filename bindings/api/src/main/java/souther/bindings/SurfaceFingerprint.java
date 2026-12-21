package souther.bindings;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Which manifest and declarations a library was linked beside: the digest the library answers
 * {@code souther_surface_fingerprint} with, which a binding is generated with and compares the
 * library's to before it calls anything of the model.
 *
 * <p>Two libraries of one ABI generation whose models name the same things can still differ in the
 * order of a sum's cases or the fields of a type, and nothing else a runtime checks tells them
 * apart. A generator writes this into the binding and nothing else of it: the runtime the binding
 * calls does the comparing, and refuses a library that answers another.
 *
 * <p>The digest is SHA-256 of {@code souther-host-surface-v1} and a nought byte, then each file's
 * length as eight bytes, most significant first, and the file, the manifest and then the
 * declarations, as the ABI's {@code SURFACE_CONTRACT} states; the driver answers the same for the
 * same bytes.
 *
 * @param hex the 32 bytes of the digest, as 64 lowercase hexadecimal digits
 */
public record SurfaceFingerprint(String hex) {

    /** How many bytes the digest is. */
    public static final int LENGTH = 32;

    private static final byte[] DOMAIN =
            "souther-host-surface-v1\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

    /** Holds {@code hex} to being 64 lowercase hexadecimal digits. */
    public SurfaceFingerprint {
        Objects.requireNonNull(hex, "hex");
        if (!hex.matches("[0-9a-f]{" + (LENGTH * 2) + "}")) {
            throw new IllegalArgumentException(
                    "a surface fingerprint is " + (LENGTH * 2) + " lowercase hexadecimal digits: " + hex);
        }
    }

    /** The digest of a manifest and the declarations beside it, each as the bytes written. */
    public static SurfaceFingerprint of(byte[] manifest, byte[] declarations) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java platform has SHA-256", e);
        }
        digest.update(DOMAIN);
        for (byte[] part : new byte[][] {manifest, declarations}) {
            digest.update(ByteBuffer.allocate(Long.BYTES).putLong(part.length).array());
            digest.update(part);
        }
        return new SurfaceFingerprint(HexFormat.of().formatHex(digest.digest()));
    }

    /** The 32 bytes of the digest, in order, as a copy. */
    public byte[] bytes() {
        return HexFormat.of().parseHex(hex);
    }
}
