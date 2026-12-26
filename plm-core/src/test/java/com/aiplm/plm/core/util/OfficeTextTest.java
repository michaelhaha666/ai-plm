package com.aiplm.plm.core.util;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfficeTextTest {

    private static byte[] zip(String... namesAndTexts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            for (int i = 0; i < namesAndTexts.length; i += 2) {
                z.putNextEntry(new ZipEntry(namesAndTexts[i]));
                z.write(namesAndTexts[i + 1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @Test
    void readsTheBodyAndSkipsOtherParts() throws Exception {
        String text = OfficeText.read(zip(
                "word/styles.xml", "<x><t>style name</t></x>",
                "word/document.xml", "<w:d xmlns:w='w'><w:p><w:r><w:t>高强度</w:t></w:r><w:r><w:t>螺栓</w:t></w:r></w:p><w:p><w:t>M8</w:t></w:p></w:d>"));
        assertTrue(text.contains("高强度螺栓"), text);
        assertFalse(text.contains("螺栓M8"), "paragraphs must stay separate");
        assertFalse(text.contains("style name"), text);
    }

    @Test
    void readsSharedStringsAndSlides() throws Exception {
        String text = OfficeText.read(zip("xl/sharedStrings.xml", "<s><si><t>torque</t></si></s>", "ppt/slides/slide1.xml", "<s><p><t>agenda</t></p></s>"));
        assertTrue(text.contains("torque") && text.contains("agenda"), text);
    }

    /** A document must not be able to read files of the server. */
    @Test
    void externalEntitiesAreNotResolved() throws Exception {
        byte[] file = zip("word/document.xml", "<!DOCTYPE d [<!ENTITY e SYSTEM 'file:///etc/hostname'>]><d><p><t>a&e;b</t></p></d>");
        String text;
        try {
            text = OfficeText.read(file);
        } catch (Exception e) {
            return; // refusing the file is fine as well
        }
        assertTrue(text.replaceAll("\\s", "").matches("a?b?"), text);
    }
}
