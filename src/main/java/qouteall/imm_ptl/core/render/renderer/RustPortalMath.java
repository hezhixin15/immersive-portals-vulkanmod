// Part of the unofficial VulkanMod fork of Immersive Portals.
// Licensed under the Apache License, Version 2.0. See LICENSE and NOTICE.
package qouteall.imm_ptl.core.render.renderer;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;

/**
 * Optional batch math kernel for the Vulkan portal cache.
 *
 * <p>The Java implementation remains the source of truth. The native call is deliberately a
 * single batch for all visible portals to amortize JNI overhead. A bad,
 * missing or unsupported DLL disables this class for the rest of the process and leaves the normal
 * renderer untouched.</p>
 */
final class RustPortalMath {
    private static final int MAX_PORTALS = PortalProjection.MAX_PORTALS;
    private static final int ABI_VERSION = 1;

    private static volatile boolean available;

    // DLL extraction, verification and linking can take tens of milliseconds. The render thread
    // continues using JOML until the background loader publishes a successful ABI check.
    private static final CompletableFuture<Void> loading =
        CompletableFuture.runAsync(() -> available = load());

    static CompletableFuture<Void> preload() {
        return loading;
    }

    private RustPortalMath() {}

    static boolean isAvailable() {
        return available;
    }

    /**
     * Computes the same clipped screen-space AABB used by PortalProjection.
     * Bounds are six doubles per portal in minX, minY, minZ, maxX, maxY, maxZ order. Matrix values
     * use JOML's column-major order.
     */
    static boolean computeAreas(
        float[] matrix,
        double[] bounds,
        int count,
        double cameraX,
        double cameraY,
        double cameraZ,
        int width,
        int height,
        float[] areas
    ) {
        if (!available || matrix == null || matrix.length < 16 || bounds == null
            || areas == null || count < 1 || count > MAX_PORTALS || width <= 0 || height <= 0
            || bounds.length < count * 6 || areas.length < count
        ) {
            return false;
        }
        try {
            return computeAreasNative(
                matrix, bounds, count, cameraX, cameraY, cameraZ, width, height, areas
            ) == 1;
        }
        catch (LinkageError error) {
            available = false;
            return false;
        }
    }

    private static native int abiVersion();

    private static native int computeAreasNative(
        float[] matrix,
        double[] bounds,
        int count,
        double cameraX,
        double cameraY,
        double cameraZ,
        int width,
        int height,
        float[] areas
    );

    private static boolean load() {
        try {
            if (Boolean.getBoolean("imm_ptl.disableRust")) return false;
            String os = System.getProperty("os.name", "");
            String arch = System.getProperty("os.arch", "");
            if (!os.startsWith("Windows")
                || !("amd64".equalsIgnoreCase(arch) || "x86_64".equalsIgnoreCase(arch))
            ) {
                return false;
            }

            Path tempDirectory = Path.of(System.getProperty("java.io.tmpdir", "."))
                .toAbsolutePath();
            byte[] binary;
            try (var stream = RustPortalMath.class.getResourceAsStream(
                "/qouteall/imm_ptl/native/ip-portal-math.dll"
            )) {
                if (stream == null) {
                    return false;
                }
                binary = stream.readNBytes(RustPortalMathBinary.LENGTH + 1);
            }
            if (binary.length != RustPortalMathBinary.LENGTH) {
                return false;
            }
            String digest = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(binary)
            );
            if (!RustPortalMathBinary.SHA256.equals(digest)) {
                return false;
            }
            Path destination = tempDirectory.resolve("ip-portal-math-" + digest + ".dll");
            if (!Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                Path staged = Files.createTempFile(tempDirectory, "ip-portal-math-", ".tmp");
                try {
                    Files.write(staged, binary);
                    try {
                        Files.move(staged, destination);
                    }
                    catch (FileAlreadyExistsException ignored) {
                        // Another client process published the same content first.
                    }
                }
                finally {
                    Files.deleteIfExists(staged);
                }
            }
            if (!Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)
                || !matchesDigest(destination, binary.length, digest)) {
                return false;
            }
            System.load(destination.toString());
            return abiVersion() == ABI_VERSION;
        }
        catch (IOException | NoSuchAlgorithmException | LinkageError | RuntimeException ignored) {
            return false;
        }
    }

    private static boolean matchesDigest(Path path, int length, String digest)
        throws IOException, NoSuchAlgorithmException {
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            return matchesDigest(stream.readNBytes(length + 1), length, digest);
        }
    }

    private static boolean matchesDigest(byte[] bytes, int length, String digest)
        throws NoSuchAlgorithmException {
        return bytes.length == length
            && digest.equals(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes)
            ));
    }
}
