package edu.cmu.cs214.walkup.receipts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Receipt files for the kiosk printers. After a booking the service writes a
 * receipt named after the request id. The printer next to the kiosk fetches
 * it with {@code GET /api/receipts/<file>}.
 *
 * <p>The directory comes from the {@code RECEIPT_DIR} environment variable and
 * defaults to {@code receipts} under the working directory. It is created at
 * startup.
 */
public final class Receipts {

    /** Environment variable naming the receipt directory. */
    public static final String DIR_VARIABLE = "RECEIPT_DIR";

    private final Path baseDir;

    /** Receipts kept in {@code dir}, which is created if it does not exist. */
    public Receipts(String dir) throws IOException {
        this.baseDir = Path.of(dir).toAbsolutePath().normalize();
        Files.createDirectories(baseDir);
    }

    /** Receipts kept in {@code RECEIPT_DIR}, or in {@code receipts} if unset. */
    public static Receipts fromEnvironment() throws IOException {
        String configured = System.getenv(DIR_VARIABLE);
        return new Receipts(configured == null || configured.isBlank() ? "receipts" : configured);
    }

    /** Writes the receipt for one request and returns its file name. */
    public String write(String requestId, String text) throws IOException {
        String fileName = requestId + ".txt";
        Files.writeString(baseDir.resolve(fileName), text, StandardCharsets.UTF_8);
        return fileName;
    }

    /** Reads the receipt file the printer asks for. */
    public byte[] read(String fileName) throws IOException {
        Path resolved = baseDir.resolve(fileName).normalize();
        if (!resolved.startsWith(baseDir)) {
            throw new IOException("receipt path escapes receipt directory");
        }
        return Files.readAllBytes(resolved);
    }
}
