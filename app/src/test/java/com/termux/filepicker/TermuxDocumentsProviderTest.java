package com.termux.filepicker;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.file.Files;

public class TermuxDocumentsProviderTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void getFileForDocIdStaysInsideBaseDirectory() throws Exception {
        File home = temporaryFolder.newFolder("home");
        File inside = temporaryFolder.newFile("home/inside.txt");
        Assert.assertEquals(inside.getCanonicalFile(),
            TermuxDocumentsProvider.getFileForDocId(inside.getAbsolutePath(), home));

        File outside = temporaryFolder.newFile("outside.txt");
        assertOutsideRejected(outside.getAbsolutePath(), home);
        assertOutsideRejected(new File(home, "../outside.txt").getPath(), home);
        assertOutsideRejected(new File(home, "inside.txt/../../outside.txt").getPath(), home);

        File symlink = new File(home, "escape");
        Files.createSymbolicLink(symlink.toPath(), outside.toPath());
        assertOutsideRejected(symlink.getAbsolutePath(), home);
    }

    private static void assertOutsideRejected(String docId, File home) {
        try {
            TermuxDocumentsProvider.getFileForDocId(docId, home);
            Assert.fail("Expected path to be rejected: " + docId);
        } catch (FileNotFoundException expected) {
        }
    }

    @Test
    public void validateDisplayNameRejectsPathComponents() throws Exception {
        TermuxDocumentsProvider.validateDisplayName("notes.txt");
        for (String invalid : new String[]{null, "", ".", "..", "../escape", "dir/file", "bad\u0000name"}) {
            try {
                TermuxDocumentsProvider.validateDisplayName(invalid);
                Assert.fail("Expected display name to be rejected: " + invalid);
            } catch (FileNotFoundException expected) {
            }
        }
    }

}
