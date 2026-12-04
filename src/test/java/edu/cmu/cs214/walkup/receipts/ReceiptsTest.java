package edu.cmu.cs214.walkup.receipts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReceiptsTest {

    @TempDir
    Path tmp;

    @Test
    void createsItsDirectory() throws Exception {
        Path dir = tmp.resolve("receipts");

        new Receipts(dir.toString());

        assertTrue(Files.isDirectory(dir));
    }

    @Test
    void writtenReceiptReadsBack() throws Exception {
        Receipts receipts = new Receipts(tmp.toString());

        String fileName = receipts.write("wr-1a2b3c4d", "Ana\nWean 5202\n");

        assertEquals("wr-1a2b3c4d.txt", fileName);
        assertEquals("Ana\nWean 5202\n",
                new String(receipts.read(fileName), StandardCharsets.UTF_8));
    }

    @Test
    void readRejectsParentDirectoryTraversal() throws Exception {
        Receipts receipts = new Receipts(tmp.resolve("receipts").toString());
        Path outside = tmp.resolve("secret.txt");
        Files.writeString(outside, "outside");

        assertThrows(IOException.class, () -> receipts.read("../secret.txt"));
    }

    @Test
    void readRejectsAbsolutePaths() throws Exception {
        Receipts receipts = new Receipts(tmp.resolve("receipts").toString());

        assertThrows(IOException.class, () -> receipts.read("/etc/passwd"));
    }

    @Test
    void readRejectsNestedTraversalSegments() throws Exception {
        Receipts receipts = new Receipts(tmp.resolve("receipts").toString());
        Files.writeString(tmp.resolve("nested-secret.txt"), "nested");

        assertThrows(IOException.class, () -> receipts.read("foo/../../nested-secret.txt"));
    }
}
