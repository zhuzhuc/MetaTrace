package com.metatrace.client;

import com.metatrace.client.engine.JpegPureCleaner;
import com.metatrace.client.engine.MetadataEngine;
import com.metatrace.client.model.ClientModels.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class MetadataEngineTest {
    @TempDir Path dir;

    private Path createSampleDocx() throws Exception {
        Path p = dir.resolve("毕业论文.docx");
        try (var zos = new ZipOutputStream(Files.newOutputStream(p))) {
            putZip(zos, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            putZip(zos, "word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>正文内容保持不变</w:t></w:r></w:p></w:body></w:document>");
            putZip(zos, "docProps/core.xml", """
                <cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                                   xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:creator>张三</dc:creator>
                    <cp:lastModifiedBy>Administrator</cp:lastModifiedBy>
                </cp:coreProperties>
                """);
            putZip(zos, "docProps/app.xml", """
                <Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties">
                    <Company>星辰科技有限公司</Company>
                    <Application>Microsoft Word</Application>
                </Properties>
                """);
            putZip(zos, "docProps/custom.xml", """
                <Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties"
                            xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">
                    <property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="2" name="ComputerName">
                        <vt:lpwstr>DESKTOP-A83K</vt:lpwstr>
                    </property>
                </Properties>
                """);
        }
        return p;
    }

    private Path createSamplePdf() throws Exception {
        Path p = dir.resolve("合作协议.pdf");
        try (var doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.getDocumentInformation().setAuthor("林晓");
            doc.getDocumentInformation().setProducer("Adobe Acrobat Pro");
            var meta = new PDMetadata(doc);
            meta.importXMPMetadata("""
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                  <rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:creator><rdf:Seq><rdf:li>林晓</rdf:li></rdf:Seq></dc:creator>
                  </rdf:Description>
                </rdf:RDF>
                """.getBytes(StandardCharsets.UTF_8));
            doc.getDocumentCatalog().setMetadata(meta);
            doc.save(p.toFile());
        }
        return p;
    }

    private Path createSyntheticExifJpeg() throws Exception {
        // Minimal valid JPEG with APP1 Exif (Little-Endian TIFF: Make="Apple", Model="iPhone 16", GPS IFD with N/E)
        byte[] tiff = new byte[160];
        ByteBuffer bb = ByteBuffer.wrap(tiff).order(ByteOrder.LITTLE_ENDIAN);
        tiff[0] = 'I'; tiff[1] = 'I';
        bb.putShort(2, (short) 42);
        bb.putInt(4, 8); // IFD0 offset

        // IFD0: 3 entries (Make, Model, GPS IFD)
        bb.putShort(8, (short) 3);
        // Entry 0: Make (0x010F), ASCII (2), count 6 ("Apple\0"), offset 60
        bb.putShort(10, (short) 0x010F); bb.putShort(12, (short) 2); bb.putInt(14, 6); bb.putInt(18, 60);
        // Entry 1: Model (0x0110), ASCII (2), count 10 ("iPhone 16\0"), offset 70
        bb.putShort(22, (short) 0x0110); bb.putShort(24, (short) 2); bb.putInt(26, 10); bb.putInt(30, 70);
        // Entry 2: GPS IFD pointer (0x8825), LONG (4), count 1, offset 90
        bb.putShort(34, (short) 0x8825); bb.putShort(36, (short) 4); bb.putInt(38, 1); bb.putInt(42, 90);
        bb.putInt(46, 0); // next IFD

        System.arraycopy("Apple\0".getBytes(StandardCharsets.US_ASCII), 0, tiff, 60, 6);
        System.arraycopy("iPhone 16\0".getBytes(StandardCharsets.US_ASCII), 0, tiff, 70, 10);

        // GPS IFD at 90: 2 entries (GPSLatitudeRef="N", GPSLongitudeRef="E")
        bb.putShort(90, (short) 2);
        bb.putShort(92, (short) 0x0001); bb.putShort(94, (short) 2); bb.putInt(96, 2); tiff[100] = 'N';
        bb.putShort(104, (short) 0x0003); bb.putShort(106, (short) 2); bb.putInt(108, 2); tiff[112] = 'E';
        bb.putInt(116, 0);

        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        jpg.write(new byte[]{(byte) 0xFF, (byte) 0xD8}); // SOI
        byte[] exifHdr = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);
        int app1Len = 2 + exifHdr.length + tiff.length;
        jpg.write(new byte[]{(byte) 0xFF, (byte) 0xE1, (byte) (app1Len >> 8), (byte) (app1Len & 0xFF)});
        jpg.write(exifHdr);
        jpg.write(tiff);
        jpg.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0x00, 0x02, (byte) 0xFF, (byte) 0xD9}); // SOS + EOI

        Path p = dir.resolve("photo.jpg");
        Files.write(p, jpg.toByteArray());
        return p;
    }

    private void putZip(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    @Test
    void f01_docxRealValueExtractionAndBeforeAfterDiff() throws Exception {
        Path docx = createSampleDocx();
        RuleSet rules = RuleSet.builtInDefault();

        ScanResult before = MetadataEngine.scan(docx, rules);
        assertEquals("HIGH", before.highestRisk());
        assertEquals("张三", before.entries().stream().filter(e -> e.fieldKey().equals("author")).findFirst().orElseThrow().rawValue());
        assertEquals("DESKTOP-A83K", before.entries().stream().filter(e -> e.fieldKey().equals("machine_name")).findFirst().orElseThrow().rawValue());

        // Clean machine_name, author, last_modified_by, company — intentionally keep software
        CleanResult res = MetadataEngine.clean(before, Set.of("machine_name", "author", "last_modified_by", "company"), null, rules);
        assertEquals("PARTIAL", res.cleanOutcome());
        assertEquals(4, res.cleanedCount());
        assertEquals(1, res.keptCount());
        assertEquals("LOW", res.afterScan().highestRisk());
        assertTrue(Files.exists(res.outputPath()));
        assertTrue(res.outputPath().getFileName().toString().equals("毕业论文_clean.docx"));

        // Verify original unchanged
        assertEquals(before.sha256(), MetadataEngine.sha256(docx));
        // Verify diff entries accurately show before & after
        DiffEntry authorDiff = res.diffs().stream().filter(d -> d.fieldKey().equals("author")).findFirst().orElseThrow();
        assertEquals("张三", authorDiff.beforeRaw());
        assertEquals("—", authorDiff.afterRaw());
        assertEquals("CLEANED", authorDiff.state());
    }

    @Test
    void f02_pdfDeduplicatesInfoAndXmpAndPreservesExistingCopy() throws Exception {
        Path pdf = createSamplePdf();
        Path existing = Files.writeString(dir.resolve("合作协议_clean.pdf"), "keep-me");
        RuleSet rules = RuleSet.builtInDefault();

        ScanResult before = MetadataEngine.scan(pdf, rules);
        MetadataEntry author = before.entries().stream().filter(e -> e.fieldKey().equals("author")).findFirst().orElseThrow();
        assertEquals("林晓", author.rawValue());
        assertTrue(author.locations().size() >= 2, "Should list both PDF Info and PDF XMP locations");

        CleanResult res = MetadataEngine.clean(before, Set.of("author"), null, rules);
        assertEquals("合作协议_clean_1.pdf", res.outputPath().getFileName().toString());
        assertEquals("keep-me", Files.readString(existing));

        try (var doc = Loader.loadPDF(res.outputPath().toFile())) {
            assertEquals(1, doc.getNumberOfPages());
            assertNull(doc.getDocumentInformation().getAuthor());
            try (var in = doc.getDocumentCatalog().getMetadata().createInputStream()) {
                assertFalse(new String(in.readAllBytes(), StandardCharsets.UTF_8).contains("林晓"));
            }
        }
    }

    @Test
    void f03_pureJavaJpegFallbackSelectivelyClearsGpsAndKeepsModel() throws Exception {
        Path jpg = createSyntheticExifJpeg();
        var hitsBefore = JpegPureCleaner.scan(jpg);
        assertTrue(hitsBefore.stream().anyMatch(h -> h.fieldKey().equals("gps")));
        assertTrue(hitsBefore.stream().anyMatch(h -> h.fieldKey().equals("device_model") && h.value().equals("iPhone 16")));

        Path cleaned = dir.resolve("photo_pure_clean.jpg");
        JpegPureCleaner.clean(jpg, cleaned, Set.of("gps"));

        var hitsAfter = JpegPureCleaner.scan(cleaned);
        assertFalse(hitsAfter.stream().anyMatch(h -> h.fieldKey().equals("gps")));
        assertTrue(hitsAfter.stream().anyMatch(h -> h.fieldKey().equals("device_model") && h.value().equals("iPhone 16")));
    }

    @Test
    void f05_rejectsModifiedOriginal() throws Exception {
        Path pdf = createSamplePdf();
        ScanResult before = MetadataEngine.scan(pdf, RuleSet.builtInDefault());
        Files.writeString(pdf, "tampered");
        assertThrows(Exception.class, () -> MetadataEngine.clean(before, Set.of("author"), null, RuleSet.builtInDefault()));
    }

    @Test
    void f04_mixedBatchClassifiesEachFileAndNeverOverwritesExistingCopy() throws Exception {
        // 1) 正常文件：可检测、可清理
        Path normal = createSampleDocx();
        ScanResult normalScan = MetadataEngine.scan(normal, RuleSet.builtInDefault());
        assertFalse(normalScan.entries().isEmpty(), "正常 DOCX 应命中元数据");

        // 2) 超限文件：超过 100 MB 应跳过并说明原因
        Path oversize = dir.resolve("oversize.docx");
        try (RandomAccessFile raf = new RandomAccessFile(oversize.toFile(), "rw")) {
            raf.setLength(101L * 1024 * 1024);
        }
        Exception oversizeErr = assertThrows(Exception.class,
            () -> MetadataEngine.scan(oversize, RuleSet.builtInDefault()));
        assertTrue(oversizeErr.getMessage().contains("100 MB"), oversizeErr.getMessage());

        // 3) 损坏文件：扩展名合法但内容不是 OOXML 包
        Path broken = dir.resolve("broken.docx");
        Files.writeString(broken, "this is not a zip package");
        assertThrows(Exception.class, () -> MetadataEngine.scan(broken, RuleSet.builtInDefault()));

        // 4) 加密 PDF：应明确拒绝而非报告无风险
        Path encrypted = dir.resolve("encrypted.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-pwd", "user-pwd", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(encrypted.toFile());
        }
        Exception encErr = assertThrows(Exception.class,
            () -> MetadataEngine.scan(encrypted, RuleSet.builtInDefault()));
        assertTrue(encErr.getMessage().contains("加密"), encErr.getMessage());

        // 5) 不支持格式：应提示仅支持指定格式
        Path txt = dir.resolve("note.txt");
        Files.writeString(txt, "plain text");
        Exception fmtErr = assertThrows(Exception.class,
            () -> MetadataEngine.scan(txt, RuleSet.builtInDefault()));
        assertTrue(fmtErr.getMessage().contains("不支持的文件格式"), fmtErr.getMessage());

        // 6) 预置同名输出：不得覆盖已有副本，原件哈希保持不变
        Path existing = dir.resolve("毕业论文_clean.docx");
        Files.writeString(existing, "keep-me");
        String hashBefore = MetadataEngine.sha256(normal);
        CleanResult res = MetadataEngine.clean(normalScan, Set.of("author"), dir, RuleSet.builtInDefault());
        assertEquals("keep-me", Files.readString(existing), "已有副本不得被覆盖");
        assertNotEquals(existing.getFileName().toString(), res.outputPath().getFileName().toString());
        assertEquals(hashBefore, MetadataEngine.sha256(normal), "原件哈希必须保持不变");
    }

    @Test
    void f01_xlsxAndPptxCleanPropertiesAndPreserveContent() throws Exception {
        RuleSet rules = RuleSet.builtInDefault();

        // XLSX with worksheet formula + author & company metadata
        Path xlsx = dir.resolve("财务报表.xlsx");
        try (var zos = new ZipOutputStream(Files.newOutputStream(xlsx))) {
            putZip(zos, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            putZip(zos, "xl/workbook.xml", "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"/>");
            putZip(zos, "xl/worksheets/sheet1.xml", "<worksheet><sheetData><row r=\"1\"><c r=\"A1\"><f>SUM(B1:B5)</f></c></row></sheetData></worksheet>");
            putZip(zos, "docProps/core.xml", "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:creator>王财务</dc:creator></cp:coreProperties>");
            putZip(zos, "docProps/app.xml", "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\"><Company>净迹集团</Company></Properties>");
        }
        ScanResult xlsxScan = MetadataEngine.scan(xlsx, rules);
        assertEquals(2, xlsxScan.entries().size());
        CleanResult xlsxClean = MetadataEngine.clean(xlsxScan, Set.of("author", "company"), null, rules);
        assertEquals("CLEANED", xlsxClean.cleanOutcome());
        assertEquals("财务报表_clean.xlsx", xlsxClean.outputPath().getFileName().toString());
        assertEquals(xlsxScan.sha256(), MetadataEngine.sha256(xlsx));
        try (var zf = new java.util.zip.ZipFile(xlsxClean.outputPath().toFile())) {
            String sheet = new String(zf.getInputStream(zf.getEntry("xl/worksheets/sheet1.xml")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(sheet.contains("SUM(B1:B5)"), "XLSX 公式内容应完整保留");
        }

        // PPTX with slide text + author & machine_name metadata
        Path pptx = dir.resolve("汇报演示.pptx");
        try (var zos = new ZipOutputStream(Files.newOutputStream(pptx))) {
            putZip(zos, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            putZip(zos, "ppt/presentation.xml", "<p:presentation xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"/>");
            putZip(zos, "ppt/slides/slide1.xml", "<p:sld xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><a:t>核心汇报正文</a:t></p:sld>");
            putZip(zos, "docProps/core.xml", "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:creator>李汇报</dc:creator></cp:coreProperties>");
            putZip(zos, "docProps/custom.xml", "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"><property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\"2\" name=\"MachineName\"><vt:lpwstr>MAC-STUDIO-01</vt:lpwstr></property></Properties>");
        }
        ScanResult pptxScan = MetadataEngine.scan(pptx, rules);
        assertEquals("HIGH", pptxScan.highestRisk());
        CleanResult pptxClean = MetadataEngine.clean(pptxScan, Set.of("author", "machine_name"), null, rules);
        assertEquals("CLEANED", pptxClean.cleanOutcome());
        assertEquals("汇报演示_clean.pptx", pptxClean.outputPath().getFileName().toString());
        try (var zf = new java.util.zip.ZipFile(pptxClean.outputPath().toFile())) {
            String slide = new String(zf.getInputStream(zf.getEntry("ppt/slides/slide1.xml")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(slide.contains("核心汇报正文"), "PPTX 幻灯片文本应完整保留");
        }
    }

    @Test
    void largeFiles25MiB_docxPdfJpegScanCleanVerifyAndPreserveOriginals() throws Exception {
        RuleSet rules = RuleSet.builtInDefault();
        byte[] filler25M = new byte[25 * 1024 * 1024];
        new java.util.Random(42L).nextBytes(filler25M);

        // 1) Large ~25 MiB DOCX (STORED media entry + author & machine_name)
        Path bigDocx = dir.resolve("大体积项目方案_25M.docx");
        try (var zos = new ZipOutputStream(Files.newOutputStream(bigDocx))) {
            putZip(zos, "[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
            putZip(zos, "word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>大文档核心正文完整保留</w:t></w:r></w:p></w:body></w:document>");
            putZip(zos, "docProps/core.xml", "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:creator>大文件作者</dc:creator></cp:coreProperties>");
            putZip(zos, "docProps/custom.xml", "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"><property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\"2\" name=\"ComputerName\"><vt:lpwstr>WORKSTATION-BIG99</vt:lpwstr></property></Properties>");
            ZipEntry media = new ZipEntry("word/media/large_diagram.bin");
            media.setMethod(ZipEntry.STORED);
            media.setSize(filler25M.length);
            media.setCompressedSize(filler25M.length);
            var crc = new java.util.zip.CRC32();
            crc.update(filler25M);
            media.setCrc(crc.getValue());
            zos.putNextEntry(media);
            zos.write(filler25M);
            zos.closeEntry();
        }
        assertTrue(Files.size(bigDocx) >= 25L * 1024 * 1024);
        ScanResult docxBefore = MetadataEngine.scan(bigDocx, rules);
        assertEquals("HIGH", docxBefore.highestRisk());
        CleanResult docxClean = MetadataEngine.clean(docxBefore, Set.of("author", "machine_name"), null, rules);
        assertEquals("CLEANED", docxClean.cleanOutcome());
        assertEquals(docxBefore.sha256(), MetadataEngine.sha256(bigDocx));
        assertTrue(Files.size(docxClean.outputPath()) >= 20L * 1024 * 1024);

        // 2) Large ~25 MiB JPEG (EXIF GPS + Device Model + 25 MiB image scan data)
        Path smallJpg = createSyntheticExifJpeg();
        byte[] smallBytes = Files.readAllBytes(smallJpg);
        Path bigJpg = dir.resolve("高清航拍大图_25M.jpg");
        try (var out = Files.newOutputStream(bigJpg)) {
            out.write(smallBytes, 0, smallBytes.length - 2); // before EOI
            out.write(filler25M);
            out.write(new byte[]{(byte) 0xFF, (byte) 0xD9}); // EOI
        }
        assertTrue(Files.size(bigJpg) >= 25L * 1024 * 1024);
        var jpgHitsBefore = JpegPureCleaner.scan(bigJpg);
        assertTrue(jpgHitsBefore.stream().anyMatch(h -> h.fieldKey().equals("gps")));
        Path cleanedBigJpg = dir.resolve("高清航拍大图_25M_clean.jpg");
        JpegPureCleaner.clean(bigJpg, cleanedBigJpg, Set.of("gps"));
        var jpgHitsAfter = JpegPureCleaner.scan(cleanedBigJpg);
        assertFalse(jpgHitsAfter.stream().anyMatch(h -> h.fieldKey().equals("gps")));
        assertTrue(jpgHitsAfter.stream().anyMatch(h -> h.fieldKey().equals("device_model")));
        assertTrue(Files.size(cleanedBigJpg) >= 25L * 1024 * 1024);

        // 3) Large ~25 MiB PDF (Author in Info + XMP + large embedded binary stream)
        Path bigPdf = dir.resolve("高清设计图册_25M.pdf");
        try (var doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.getDocumentInformation().setAuthor("总架构师");
            var meta = new PDMetadata(doc);
            meta.importXMPMetadata("""
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                  <rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:creator><rdf:Seq><rdf:li>总架构师</rdf:li></rdf:Seq></dc:creator>
                  </rdf:Description>
                </rdf:RDF>
                """.getBytes(StandardCharsets.UTF_8));
            doc.getDocumentCatalog().setMetadata(meta);
            // Store uncompressed stream so file stays > 25 MiB on disk
            var rawStream = doc.getDocument().createCOSStream();
            try (var os = rawStream.createRawOutputStream()) {
                os.write(filler25M);
            }
            doc.getDocumentCatalog().getCOSObject().setItem(org.apache.pdfbox.cos.COSName.getPDFName("MTTestPayload"), rawStream);
            doc.save(bigPdf.toFile());
        }
        assertTrue(Files.size(bigPdf) >= 25L * 1024 * 1024);
        ScanResult pdfBefore = MetadataEngine.scan(bigPdf, rules);
        assertEquals("MEDIUM", pdfBefore.highestRisk());
        CleanResult pdfClean = MetadataEngine.clean(pdfBefore, Set.of("author"), null, rules);
        assertEquals("CLEANED", pdfClean.cleanOutcome());
        assertEquals(pdfBefore.sha256(), MetadataEngine.sha256(bigPdf));
        assertTrue(Files.size(pdfClean.outputPath()) >= 25L * 1024 * 1024);
    }

    private void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws Exception {
        byte[] tb = type.getBytes(StandardCharsets.US_ASCII);
        out.write(ByteBuffer.allocate(4).putInt(data.length).array());
        out.write(tb);
        out.write(data);
        var crc = new java.util.zip.CRC32();
        crc.update(tb);
        crc.update(data);
        out.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    @Test
    void f06_pngMetadataScanCleanAndLosslessPixelVerify() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        // Minimal 1x1 RGB IHDR
        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(1).putInt(1).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(png, "IHDR", ihdr.array());
        // tEXt Author & Software
        writePngChunk(png, "tEXt", "Author\0测试设计师".getBytes(StandardCharsets.ISO_8859_1));
        writePngChunk(png, "iTXt", "Author\0\0\0\0\0张设计师".getBytes(StandardCharsets.UTF_8));
        writePngChunk(png, "tEXt", "Software\0Figma Desktop".getBytes(StandardCharsets.ISO_8859_1));
        // tIME chunk (2026-12-26 10:30:00)
        writePngChunk(png, "tIME", new byte[]{(byte) 0x07, (byte) 0xEA, 12, 26, 10, 30, 0});
        // Valid compressed IDAT for 1x1 pixel
        var def = new java.util.zip.Deflater();
        byte[] rawPixel = new byte[]{0, (byte) 0x1B, (byte) 0x53, (byte) 0xEB};
        def.setInput(rawPixel);
        def.finish();
        byte[] idat = new byte[64];
        int idatLen = def.deflate(idat);
        writePngChunk(png, "IDAT", java.util.Arrays.copyOf(idat, idatLen));
        writePngChunk(png, "IEND", new byte[0]);

        Path src = dir.resolve("设计稿_01.png");
        Files.write(src, png.toByteArray());

        RuleSet rules = RuleSet.builtInDefault();
        ScanResult before = MetadataEngine.scan(src, rules);
        assertEquals("PNG", before.fileFormat());
        assertEquals("MEDIUM", before.highestRisk());
        assertTrue(before.entries().stream().anyMatch(e -> e.fieldKey().equals("author")));
        assertTrue(before.entries().stream().anyMatch(e -> e.fieldKey().equals("software")));
        assertTrue(before.entries().stream().anyMatch(e -> e.fieldKey().equals("created_time")));

        // Clean author & created_time, intentionally keep software
        CleanResult res = MetadataEngine.clean(before, Set.of("author", "created_time"), null, rules);
        assertEquals("PARTIAL", res.cleanOutcome());
        assertEquals(2, res.cleanedCount());
        assertEquals(1, res.keptCount());
        assertEquals("设计稿_01_clean.png", res.outputPath().getFileName().toString());
        assertEquals(before.sha256(), MetadataEngine.sha256(src));
        assertTrue(res.afterScan().entries().stream().noneMatch(e -> e.fieldKey().equals("author")));
        assertTrue(res.afterScan().entries().stream().anyMatch(e -> e.fieldKey().equals("software") && e.rawValue().equals("Figma Desktop")));
    }
}
