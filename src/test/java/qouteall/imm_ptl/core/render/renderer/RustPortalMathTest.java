package qouteall.imm_ptl.core.render.renderer;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class RustPortalMathTest {
    private static final boolean WINDOWS_X64 = System.getProperty("os.name").startsWith("Windows")
        && ("amd64".equalsIgnoreCase(System.getProperty("os.arch"))
        || "x86_64".equalsIgnoreCase(System.getProperty("os.arch")));

    @Test
    void projectedBoundsIncludeClippingEdgesAndDegenerateBoxes() {
        RustPortalMath.preload().join();
        float[] out = new float[4];
        PortalProjection projection = new PortalProjection();
        double[] boxes = {
            -.5, -.5, 0, .5, .5, 0,
            -2, -2, 0, 2, 2, 0,
            1, -1, 0, 2, 1, 0,
            -2, -2, 0, 0, 0, 0
        };
        projection.compute(new Matrix4f(), boxes, 4, 0, 0, 0, 100, 100, out);
        assertArrayEquals(new float[]{2500, 10000, 0, 2500}, out);
        var matrix = new Matrix4f().perspective(1, 1, .05f, 100);
        double[] near = {
            -.1, -.1, -1, .1, .1, 1,
            0, 0, -.0001, 0, 0, -.0001,
            0, 0, -.00011, 0, 0, -.00011,
            0, 0, 1, 0, 0, 2
        };
        projection.compute(matrix, near, 4, 0, 0, 0, 800, 600, out);
        assertArrayEquals(new float[]{480000, 480000, 0, 480000}, out);
    }

    @Test
    void randomPerspectivesMatchJomlForEveryBatchSize() {
        RustPortalMath.preload().join();
        boolean nativeExpected = WINDOWS_X64 && !Boolean.getBoolean("imm_ptl.disableRust");
        assertEquals(nativeExpected, RustPortalMath.isAvailable());
        Random r = new Random(178913);
        var projection = new PortalProjection();
        float[] matrix = new float[16], actual = new float[4], raw = new float[4];
        double[] b = new double[24];
        for (int count = 1; count <= 4; count++) {
            for (int i = 0; i < 3000; i++) {
                int w = 1 + r.nextInt(7680), h = 1 + r.nextInt(4320);
                double x = r.nextDouble() * 6e7 - 3e7, y = r.nextDouble() * 512 - 128;
                double z = r.nextDouble() * 6e7 - 3e7;
                Matrix4f m = new Matrix4f().perspective(.3f + r.nextFloat() * 2, (float) w / h, .05f, 500)
                    .rotateY(r.nextFloat() * 2 - 1).rotateX(r.nextFloat() - .5f);
                for (int j = 0; j < count * 6; j += 6) {
                    b[j] = x + r.nextGaussian() * 20;
                    b[j+1] = y + r.nextGaussian() * 12;
                    b[j+2] = z + 2 - r.nextDouble() * 80;
                    for (int a = 0; a < 3; a++) b[j+a+3] = b[j+a] + r.nextDouble() * 6;
                }
                Arrays.fill(actual, -1);
                Arrays.fill(raw, -1);
                boolean used = projection.compute(m, b, count, x, y, z, w, h, actual);
                assertEquals(nativeExpected && count >= 3 && !org.joml.Options.USE_MATH_FMA, used);
                if (nativeExpected && !org.joml.Options.USE_MATH_FMA) {
                    assertTrue(RustPortalMath.computeAreas(m.get(matrix), b, count, x, y, z, w, h, raw));
                }
                for (int j = 0; j < 4; j++) {
                    float expected = j < count ? reference(m, b, j * 6, x, y, z, w, h) : -1;
                    assertEquals(expected, actual[j]);
                    if (nativeExpected && !org.joml.Options.USE_MATH_FMA) assertEquals(expected, raw[j]);
                }
            }
        }
    }

    private static float reference(Matrix4f m, double[] b, int j, double x, double y, double z, int w, int h) {
        float l = w, r = 0, t = h, bottom = 0;
        for (int i = 0; i < 8; i++) {
            Vector4f p = m.transform(new Vector4f(
                (float) (b[j + (i & 1) * 3] - x),
                (float) (b[j + 1 + ((i >> 1) & 1) * 3] - y),
                (float) (b[j + 2 + ((i >> 2) & 1) * 3] - z), 1));
            if (p.w <= 1e-4f) return (float) w * h;
            float u = (.5f * (p.x / p.w) + .5f) * w, v = (.5f * (p.y / p.w) + .5f) * h;
            l = Math.min(l, u);
            r = Math.max(r, u);
            t = Math.min(t, v);
            bottom = Math.max(bottom, v);
        }
        return Math.max(0, Math.min(w, r) - Math.max(0, l))
            * Math.max(0, Math.min(h, bottom) - Math.max(0, t));
    }

    @Test
    void invalidBatchDoesNotWriteOutput() {
        RustPortalMath.preload().join();
        float[] areas = {-1};
        for (int n : new int[]{-1, 0, 2, 5}) {
            assertFalse(RustPortalMath.computeAreas(new float[16], new double[6], n, 0, 0, 0, 1, 1, areas));
        }
        assertFalse(RustPortalMath.computeAreas(new float[15], new double[6], 1, 0, 0, 0, 1, 1, areas));
        assertFalse(RustPortalMath.computeAreas(new float[16], new double[6], 1, 0, 0, 0, 0, 1, areas));
        assertEquals(-1, areas[0]);
    }

    @Test
    void freshJvmFallbacks(@TempDir Path temp) throws Exception {
        String cp = Stream.of(RustPortalMathTest.class, PortalProjection.class, Matrix4f.class)
            .map(c -> Path.of(java.net.URI.create(c.getProtectionDomain().getCodeSource().getLocation()
                .toExternalForm())).toString()).collect(Collectors.joining(File.pathSeparator));
        var dll = RustPortalMath.class.getResource("/qouteall/imm_ptl/native/ip-portal-math.dll");
        if (dll != null && dll.getProtocol().equals("file")) {
            cp += File.pathSeparator + Path.of(dll.toURI()).getParent().getParent().getParent().getParent();
        }
        for (String mode : new String[]{"disabled", "fma", "digest"}) {
            Path tmp = Files.createDirectory(temp.resolve(mode));
            if (mode.equals("digest")) {
                Files.write(tmp.resolve("ip-portal-math-" + RustPortalMathBinary.SHA256 + ".dll"),
                    new byte[RustPortalMathBinary.LENGTH]);
            }
            Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", cp, "-Djava.io.tmpdir=" + tmp, "-Dimm_ptl.disableRust=" + mode.equals("disabled"),
                "-Djoml.useMathFma=" + mode.equals("fma"), RustPortalMathTest.class.getName(), mode)
                .redirectErrorStream(true).start();
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), mode + " " + new String(process.getInputStream().readAllBytes()));
        }
    }

    public static void main(String[] args) {
        if (args[0].equals("fma")) {
            if (!org.joml.Options.USE_MATH_FMA) throw new AssertionError();
        } else {
            RustPortalMath.preload().join();
            if (RustPortalMath.isAvailable()) throw new AssertionError();
        }
        float[] a = new float[3];
        double[] b = {-.5,-.5,0,.5,.5,0, 1,1,1,2,2,2, -1,-1,0,1,1,0};
        if (new PortalProjection().compute(new Matrix4f(), b, 3, 0, 0, 0, 100, 100, a)
            || !Arrays.equals(a, new float[]{2500, 0, 10000})) throw new AssertionError();
    }
}
