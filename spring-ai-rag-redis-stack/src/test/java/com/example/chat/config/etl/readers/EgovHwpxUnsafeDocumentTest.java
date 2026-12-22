package com.example.chat.config.etl.readers;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import kr.dogfoot.hwpxlib.object.HWPXFile;
import kr.dogfoot.hwpxlib.object.content.section_xml.paragraph.Run;
import kr.dogfoot.hwpxlib.tool.blankfilemaker.BlankFileMaker;
import kr.dogfoot.hwpxlib.writer.HWPXWriter;

/** 외부 엔티티와 압축 폭탄이 든 HWPX 를 hwpxlib 에 넘기기 전에 거부하는지 검증한다. */
class EgovHwpxUnsafeDocumentTest {

    private static final String SECTION = "Contents/section0.xml";
    private static final String BODY = "본문자리";

    @TempDir
    Path dir;

    private Map<String, byte[]> entries;

    @BeforeEach
    void createValidDocument() throws Exception {
        HWPXFile file = BlankFileMaker.make();
        Run run = file.sectionXMLFileList().get(0).addNewPara().addNewRun();
        run.charPrIDRefAnd("0");
        run.addNewT().addText(BODY);
        Path base = dir.resolve("base.hwpx");
        HWPXWriter.toFilepath(file, base.toString());

        entries = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(base.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                entries.put(entry.getName(), zip.getInputStream(entry).readAllBytes());
            }
        }
    }

    @Test
    @DisplayName("정상 문서는 통과한다")
    void acceptsValidDocument() throws Exception {
        assertThat(extract(write(0))).contains(BODY);
    }

    @ParameterizedTest
    @ValueSource(strings = { "UTF-8", "UTF-16" })
    @DisplayName("외부 엔티티를 거부한다")
    void rejectsExternalEntity(String encoding) throws Exception {
        Path secret = Files.writeString(dir.resolve("secret.txt"), "SECRET");
        String xml = new String(entries.get(SECTION), StandardCharsets.UTF_8).replace(BODY, "&x;");
        entries.put(SECTION, ("<?xml version=\"1.0\" encoding=\"" + encoding + "\"?>"
                + "<!DOCTYPE d [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]>"
                + xml.substring(xml.indexOf("?>") + 2)).getBytes(Charset.forName(encoding)));

        assertRejected(write(0));
    }

    @Test
    @DisplayName("압축 해제 크기가 한도를 넘으면 거부한다")
    void rejectsZipBomb() throws Exception {
        assertRejected(write(257));
    }

    /** 리더는 거부된 문서를 건너뛰므로 결과가 비어 있어야 한다. */
    private static void assertRejected(Path file) {
        assertThat(extract(file)).isEmpty();
    }

    private static String extract(Path file) {
        EgovHwpxReader reader = new EgovHwpxReader();
        ReflectionTestUtils.setField(reader, "hwpxDocumentPath", file.toUri().toString());
        var documents = reader.get();
        return documents.isEmpty() ? "" : documents.get(0).getText();
    }

    /** @param bombMegabytes 0 으로 채운 엔트리의 크기. 0 이면 넣지 않는다 */
    private Path write(int bombMegabytes) throws IOException {
        Path file = dir.resolve("test.hwpx");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
            if (bombMegabytes > 0) {
                out.putNextEntry(new ZipEntry("BinData/bomb.bin"));
                byte[] megabyte = new byte[1024 * 1024];
                for (int i = 0; i < bombMegabytes; i++) {
                    out.write(megabyte);
                }
                out.closeEntry();
            }
        }
        return file;
    }
}
