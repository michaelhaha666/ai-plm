package com.aiplm.plm.core.util;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Text of docx, xlsx and pptx files. They are ZIP archives of XML in which the visible text always
 * stands in elements named {@code t}, so no schema library is needed.
 */
public final class OfficeText {

    public static final Set<String> SUPPORTED = Set.of("docx", "xlsx", "pptx");

    private static final Pattern PARTS = Pattern.compile(
            "word/(document|header\\d*|footer\\d*|footnotes|endnotes)\\.xml|xl/sharedStrings\\.xml|xl/worksheets/sheet\\d+\\.xml"
                    + "|ppt/slides/slide\\d+\\.xml|ppt/notesSlides/notesSlide\\d+\\.xml");
    /** Elements after which a new line starts: paragraph (Word, PowerPoint), shared string, inline string */
    private static final Set<String> BREAKS = Set.of("p", "si", "is", "br");
    /** Stops a small archive that unpacks to gigabytes */
    private static final long MAX_UNPACKED = 200L * 1024 * 1024;
    private static final int MAX_CHARS = 5_000_000;

    private OfficeText() {
    }

    public static String read(byte[] file) throws IOException, XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
            Limited in = new Limited(zip);
            for (ZipEntry e = zip.getNextEntry(); e != null && out.length() < MAX_CHARS; e = zip.getNextEntry()) {
                if (PARTS.matcher(e.getName()).matches()) {
                    text(factory.createXMLStreamReader(in), out);
                    out.append('\n');
                }
            }
        }
        return out.toString();
    }

    private static void text(XMLStreamReader r, StringBuilder out) throws XMLStreamException {
        boolean inText = false;
        while (r.hasNext() && out.length() < MAX_CHARS) {
            switch (r.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    inText = "t".equals(r.getLocalName());
                    if ("tab".equals(r.getLocalName())) {
                        out.append(' ');
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    if (inText) {
                        out.append(r.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    inText = false;
                    if (BREAKS.contains(r.getLocalName())) {
                        out.append('\n');
                    }
                }
                default -> { }
            }
        }
    }

    /** Counts what is unpacked over all entries. It does not close the archive when a parser closes it. */
    private static final class Limited extends FilterInputStream {
        private long total;

        Limited(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            count(b < 0 ? 0 : 1);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            count(Math.max(0, n));
            return n;
        }

        private void count(int n) throws IOException {
            total += n;
            if (total > MAX_UNPACKED) {
                throw new IOException("解压后超过 " + (MAX_UNPACKED >> 20) + "MB，已停止读取");
            }
        }

        @Override
        public void close() {
            // the caller closes the archive
        }
    }
}
