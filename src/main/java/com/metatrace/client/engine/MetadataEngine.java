package com.metatrace.client.engine;

import com.metatrace.client.model.ClientModels.*;
import static com.metatrace.client.model.ClientModels.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.w3c.dom.*;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class MetadataEngine {
    private static final long MAX_FILE_SIZE = 100L * 1024 * 1024; // 100 MB

    private static final Map<String, String> DEFAULT_LABELS = Map.ofEntries(
        Map.entry("gps", "GPS 坐标"),
        Map.entry("machine_name", "计算机名"),
        Map.entry("author", "作者"),
        Map.entry("last_modified_by", "最后修改者"),
        Map.entry("company", "所属公司"),
        Map.entry("device_model", "设备型号"),
        Map.entry("camera_make", "相机厂商"),
        Map.entry("capture_time", "拍摄时间"),
        Map.entry("software", "生成软件"),
        Map.entry("created_time", "创建时间"),
        Map.entry("title", "文档标题"),
        Map.entry("subject", "文档主题"),
        Map.entry("keywords", "关键词")
    );

    private static final Map<String, List<String>> EXIFTOOL_TAGS = Map.of(
        "gps", List.of("GPS:all", "XMP-exif:GPS*"),
        "author", List.of("EXIF:Artist", "XMP-dc:Creator"),
        "device_model", List.of("EXIF:Model", "XMP-tiff:Model"),
        "camera_make", List.of("EXIF:Make", "XMP-tiff:Make"),
        "capture_time", List.of("EXIF:DateTimeOriginal", "XMP-exif:DateTimeOriginal", "XMP-photoshop:DateCreated")
    );

    private MetadataEngine() {}

    public static IOException unsupported(String msg) {
        return new IOException(msg);
    }

    public static String detectFormat(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0) return "";
        String ext = name.substring(dot + 1);
        return switch (ext) {
            case "docx" -> "DOCX";
            case "xlsx" -> "XLSX";
            case "pptx" -> "PPTX";
            case "pdf" -> "PDF";
            case "jpg", "jpeg" -> "JPEG";
            case "png" -> "PNG";
            default -> "";
        };
    }

    public static String sha256(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(file), md)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(md.digest());
    }

    public static ScanResult scan(Path file, RuleSet ruleSet) throws Exception {
        Path abs = file.toAbsolutePath().normalize();
        if (!Files.isRegularFile(abs, LinkOption.NOFOLLOW_LINKS)) {
            throw unsupported("不支持符号链接或非普通文件");
        }
        if (Files.size(abs) > MAX_FILE_SIZE) {
            throw unsupported("单文件超过 100 MB 限制，已跳过");
        }
        String fmt = detectFormat(abs);
        if (fmt.isEmpty()) {
            throw unsupported("不支持的文件格式（仅支持 DOCX / XLSX / PPTX / PDF / JPG / JPEG / PNG）");
        }

        RuleSet effectiveRules = ruleSet != null ? ruleSet : RuleSet.builtInDefault();
        String hashBefore = sha256(abs);

        Map<String, HitAccumulator> rawHits = new LinkedHashMap<>();
        processFile(abs, null, fmt, Set.of(), rawHits);

        if (!hashBefore.equals(sha256(abs))) {
            throw new IOException("检测期间原文件发生变化，请重新检测");
        }

        List<String> disabledLabels = new ArrayList<>();
        Map<String, RuleField> ruleMap = new LinkedHashMap<>();
        for (RuleField rf : effectiveRules.items()) {
            ruleMap.put(rf.fieldKey().toLowerCase(Locale.ROOT), rf);
            if (!rf.enabled() && rf.appliesTo(fmt)) {
                disabledLabels.add(rf.fieldLabel());
            }
        }

        boolean ruleDefinesPng = effectiveRules.items().stream().anyMatch(rf -> rf.appliesTo("PNG"));
        List<MetadataEntry> entries = new ArrayList<>();
        for (var e : rawHits.entrySet()) {
            String key = e.getKey();
            RuleField rf = ruleMap.get(key);
            // If rule exists for this format and is disabled, skip per spec 4.1
            if (rf != null && !rf.enabled()) continue;
            if (rf != null) {
                boolean applies = rf.appliesTo(fmt)
                    || ("PNG".equals(fmt) && !ruleDefinesPng && (rf.appliesTo("JPEG") || rf.appliesTo("PDF")));
                if (!applies) continue;
            }

            String label = rf != null ? rf.fieldLabel() : DEFAULT_LABELS.getOrDefault(key, key);
            String risk = rf != null ? rf.riskLevel() : defaultRisk(key);
            String rawVal = e.getValue().combinedValue();
            String masked = maskValue(key, rawVal);
            entries.add(new MetadataEntry(key, label, rawVal, masked, List.copyOf(e.getValue().locations), risk));
        }

        entries.sort(Comparator
            .comparingInt((MetadataEntry m) -> -riskRank(m.riskLevel()))
            .thenComparing(m -> {
                RuleField rf = ruleMap.get(m.fieldKey());
                return rf != null ? rf.sortOrder() : 99;
            }));

        return new ScanResult(abs, fmt, hashBefore, effectiveRules.versionNumber(), List.copyOf(entries), List.copyOf(disabledLabels));
    }

    public static CleanResult clean(ScanResult before, Set<String> removeKeys, Path outputDir, RuleSet ruleSet) throws Exception {
        if (removeKeys == null || removeKeys.isEmpty()) {
            throw new IOException("请至少勾选一个需要清除的元数据字段");
        }
        Path src = before.path();
        if (!before.sha256().equals(sha256(src))) {
            throw new IOException("原文件自检测后已被修改，请重新检测后再清理");
        }

        Path targetDir = (outputDir != null && Files.isDirectory(outputDir)) ? outputDir.toAbsolutePath().normalize() : src.getParent();
        String fileName = src.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        String baseName = fileName.substring(0, dot);
        String ext = fileName.substring(dot);

        Path tmp = Files.createTempFile(targetDir, ".metatrace-clean-", ext);
        try {
            processFile(src, tmp, before.fileFormat(), removeKeys, new LinkedHashMap<>());

            // Real re-verification on the generated copy!
            ScanResult afterScan = scan(tmp, ruleSet);

            // Verify every requested field is genuinely gone
            Set<String> remainingKeys = new HashSet<>();
            for (MetadataEntry entry : afterScan.entries()) {
                remainingKeys.add(entry.fieldKey());
            }
            List<String> residualRequested = removeKeys.stream().filter(remainingKeys::contains).toList();
            if (!residualRequested.isEmpty()) {
                throw new IOException("复检未通过：仍有目标字段残留 (" + String.join(", ", residualRequested) + ")，已取消导出");
            }
            if (!before.sha256().equals(sha256(src))) {
                throw new IOException("处理期间原文件发生变化，已删除临时副本");
            }

            // Atomic non-overwriting publish: 原名_clean.ext, 原名_clean_1.ext ...
            Path finalOut = publish(tmp, targetDir, baseName, ext);

            // Re-anchor afterScan path to final output path
            ScanResult verifiedAfter = new ScanResult(
                finalOut, afterScan.fileFormat(), afterScan.sha256(),
                afterScan.ruleVersionNumber(), afterScan.entries(), afterScan.disabledRuleLabels()
            );

            // Build side-by-side Before / After diff
            Map<String, MetadataEntry> afterMap = new HashMap<>();
            for (MetadataEntry e : verifiedAfter.entries()) afterMap.put(e.fieldKey(), e);

            List<DiffEntry> diffs = new ArrayList<>();
            for (MetadataEntry b : before.entries()) {
                MetadataEntry a = afterMap.get(b.fieldKey());
                if (a == null) {
                    diffs.add(new DiffEntry(
                        b.fieldKey(), b.fieldLabel(), b.riskLevel(), b.locations(),
                        b.rawValue(), b.maskedValue(), "—", "—", "CLEANED"
                    ));
                } else {
                    String st = removeKeys.contains(b.fieldKey()) ? "RESIDUAL" : "KEPT";
                    diffs.add(new DiffEntry(
                        b.fieldKey(), b.fieldLabel(), b.riskLevel(), b.locations(),
                        b.rawValue(), b.maskedValue(), a.rawValue(), a.maskedValue(), st
                    ));
                }
            }

            String outcome = verifiedAfter.entries().isEmpty() ? "CLEANED" : "PARTIAL";
            return new CleanResult(src, finalOut, before, verifiedAfter, Set.copyOf(removeKeys), List.copyOf(diffs), outcome);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // Serialize only name allocation and publication, not parsing or rechecking.
    private static synchronized Path publish(Path tmp, Path dir, String base, String ext) throws IOException {
        for (int n = 0; n < 10000; n++) {
            Path candidate = dir.resolve(base + "_clean" + (n == 0 ? "" : "_" + n) + ext);
            try {
                return Files.move(tmp, candidate);
            } catch (FileAlreadyExistsException ignored) {
                // A previous file in the same or another batch used this name.
            }
        }
        throw new IOException("目标目录同名副本过多，无法生成输出文件");
    }

    private static void processFile(Path src, Path out, String fmt, Set<String> removeKeys, Map<String, HitAccumulator> hits) throws Exception {
        switch (fmt) {
            case "PDF" -> processPdf(src, out, removeKeys, hits);
            case "DOCX", "XLSX", "PPTX" -> processOoxml(src, out, fmt, removeKeys, hits);
            case "JPEG" -> processJpeg(src, out, removeKeys, hits);
            case "PNG" -> processPng(src, out, removeKeys, hits);
            default -> throw unsupported("不支持的文件格式: " + fmt);
        }
    }

    private static void processPng(Path src, Path out, Set<String> removeKeys, Map<String, HitAccumulator> hits) throws Exception {
        if (out == null) {
            for (var h : PngMetadataCleaner.scan(src)) {
                recordHit(hits, h.fieldKey(), h.value(), h.location());
            }
        } else {
            PngMetadataCleaner.clean(src, out, removeKeys);
        }
    }

    private static void processPdf(Path src, Path out, Set<String> removeKeys, Map<String, HitAccumulator> hits) throws Exception {
        PDDocument doc;
        try {
            doc = Loader.loadPDF(src.toFile());
        } catch (InvalidPasswordException e) {
            // PDFBox 在打开阶段即拒绝无密码访问，需转为可读的跳过原因
            throw unsupported("PDF 已加密，首版跳过");
        }
        try (doc) {
            if (doc.isEncrypted()) throw unsupported("PDF 已加密，首版跳过");
            if (!doc.getSignatureDictionaries().isEmpty()) throw unsupported("PDF 包含数字签名，首版跳过以防破坏签名");
            if (doc.getNumberOfPages() == 0) throw unsupported("PDF 结构异常（无页面）");

            var info = doc.getDocumentInformation();
            Map<String, String> infoKeys = new LinkedHashMap<>();
            infoKeys.put("Author", "author");
            infoKeys.put("Creator", "software");
            infoKeys.put("Producer", "software");
            infoKeys.put("Title", "title");
            infoKeys.put("Subject", "subject");
            infoKeys.put("Keywords", "keywords");
            infoKeys.put("CreationDate", "created_time");

            for (var entry : infoKeys.entrySet()) {
                String pdfKey = entry.getKey();
                String fieldKey = entry.getValue();
                String val = info.getCustomMetadataValue(pdfKey);
                if (val == null && "CreationDate".equals(pdfKey) && info.getCreationDate() != null) {
                    val = info.getCreationDate().toInstant().toString();
                }
                if (val != null && !val.isBlank()) {
                    recordHit(hits, fieldKey, val.trim(), "PDF Info:" + pdfKey);
                }
                if (out != null && removeKeys.contains(fieldKey)) {
                    info.getCOSObject().removeItem(COSName.getPDFName(pdfKey));
                }
            }

            var xmpMeta = doc.getDocumentCatalog().getMetadata();
            if (xmpMeta != null) {
                byte[] xmpBytes;
                try (var in = xmpMeta.createInputStream()) {
                    xmpBytes = in.readNBytes(4_000_001);
                }
                byte[] updated = processXml(xmpBytes, hits, removeKeys, true, "PDF XMP");
                if (out != null) {
                    xmpMeta.importXMPMetadata(updated);
                }
            }

            if (out != null) {
                doc.save(out.toFile());
            }
        }
    }

    private static void processOoxml(Path src, Path out, String fmt, Set<String> removeKeys, Map<String, HitAccumulator> hits) throws Exception {
        String requiredMain = switch (fmt) {
            case "DOCX" -> "word/document.xml";
            case "XLSX" -> "xl/workbook.xml";
            default -> "ppt/presentation.xml";
        };

        try (var zip = new ZipFile(src.toFile());
             var dest = out == null ? null : new ZipOutputStream(Files.newOutputStream(out))) {
            if (zip.getEntry(requiredMain) == null || zip.getEntry("[Content_Types].xml") == null || zip.size() > 20000) {
                throw unsupported("Office 文档结构校验失败或已加密");
            }
            long totalUncompressed = 0;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("_xmlsignatures")) throw unsupported("Office 文档包含数字签名，已跳过");
                if (lower.endsWith("vbaproject.bin")) throw unsupported("Office 宏文档暂不支持自动清理，已跳过");
                if (e.getSize() < 0 || (totalUncompressed += e.getSize()) > 400_000_000L) {
                    throw unsupported("文档解压体积异常，已拒绝");
                }
                boolean isProp = Set.of("docProps/core.xml", "docProps/app.xml", "docProps/custom.xml").contains(name);
                if (dest != null) {
                    ZipEntry outEntry = new ZipEntry(name);
                    if (!isProp && e.getMethod() == ZipEntry.STORED && e.getCrc() >= 0 && e.getSize() >= 0) {
                        outEntry.setMethod(ZipEntry.STORED);
                        outEntry.setSize(e.getSize());
                        outEntry.setCompressedSize(e.getSize());
                        outEntry.setCrc(e.getCrc());
                    }
                    dest.putNextEntry(outEntry);
                }
                try (InputStream in = zip.getInputStream(e)) {
                    if (isProp) {
                        byte[] raw = in.readNBytes(4_000_001);
                        byte[] processed = processXml(raw, hits, removeKeys, false, name);
                        if (dest != null) dest.write(processed);
                    } else if (dest != null) {
                        byte[] buf = new byte[32768];
                        long remaining = e.getSize();
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            remaining -= n;
                            if (remaining < 0) throw unsupported("压缩包流长度不匹配");
                            dest.write(buf, 0, n);
                        }
                    }
                }
            }
        }
    }

    private static byte[] processXml(byte[] bytes, Map<String, HitAccumulator> hits, Set<String> removeKeys, boolean xmp, String locationPrefix) throws Exception {
        if (bytes.length > 4_000_000) throw unsupported("XML 元数据块过大");
        var dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", "128");

        Document doc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        NodeList all = doc.getElementsByTagName("*");
        for (int i = all.getLength() - 1; i >= 0; i--) {
            Element el = (Element) all.item(i);
            String tagName = el.getLocalName();
            String customPropName = null;
            if ("property".equals(tagName)) {
                customPropName = el.getAttribute("name");
                tagName = customPropName;
            }
            String fieldKey = mapXmlTagToFieldKey(tagName);
            if (fieldKey != null) {
                String txt = el.getTextContent() == null ? "" : el.getTextContent().replaceAll("\\s+", " ").trim();
                if (!txt.isEmpty()) {
                    recordHit(hits, fieldKey, txt, locationPrefix + ":" + (customPropName != null ? customPropName : el.getLocalName()));
                    if (removeKeys.contains(fieldKey) && el.getParentNode() != null) {
                        el.getParentNode().removeChild(el);
                    }
                }
            }
            if (xmp && el.hasAttributes()) {
                NamedNodeMap attrs = el.getAttributes();
                for (int k = attrs.getLength() - 1; k >= 0; k--) {
                    Attr attr = (Attr) attrs.item(k);
                    String fk = mapXmlTagToFieldKey(attr.getLocalName());
                    if (fk != null && attr.getValue() != null && !attr.getValue().isBlank()) {
                        recordHit(hits, fk, attr.getValue().trim(), locationPrefix + ":@" + attr.getLocalName());
                        if (removeKeys.contains(fk)) {
                            el.removeAttributeNode(attr);
                        }
                    }
                }
            }
        }

        if (removeKeys.isEmpty()) return bytes;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        TransformerFactory.newInstance().newTransformer().transform(new DOMSource(doc), new StreamResult(baos));
        return baos.toByteArray();
    }

    private static String mapXmlTagToFieldKey(String name) {
        if (name == null) return null;
        return switch (name) {
            case "creator", "Author" -> "author";
            case "lastModifiedBy" -> "last_modified_by";
            case "Company" -> "company";
            case "MachineName", "ComputerName", "HostName" -> "machine_name";
            case "Creator", "CreatorTool", "Producer", "Application" -> "software";
            case "created", "CreateDate", "CreationDate" -> "created_time";
            case "title", "Title" -> "title";
            case "subject", "Subject" -> "subject";
            case "keywords", "Keywords" -> "keywords";
            default -> null;
        };
    }

    private static void processJpeg(Path src, Path out, Set<String> removeKeys, Map<String, HitAccumulator> hits) throws Exception {
        try (InputStream in = Files.newInputStream(src)) {
            if (in.read() != 0xFF || in.read() != 0xD8 || in.read() != 0xFF) {
                throw unsupported("不是有效的 JPEG 图像文件");
            }
        }

        String exiftool = resolveExifToolBinary();
        if (exiftool == null) {
            // Seamless cross-platform Pure-Java fallback (ideal for Windows without ExifTool)
            if (out == null) {
                for (JpegPureCleaner.JpegTagHit h : JpegPureCleaner.scan(src)) {
                    recordHit(hits, h.fieldKey(), h.value(), h.location());
                }
            } else {
                JpegPureCleaner.clean(src, out, removeKeys);
            }
            return;
        }

        if (out != null) {
            Files.copy(src, out, StandardCopyOption.REPLACE_EXISTING);
        }

        List<String> args = new ArrayList<>();
        args.add(exiftool);
        args.addAll(List.of("-s", "-a", "-G1", "-overwrite_original"));
        if (out == null) {
            args.addAll(List.of("-Error", "-Warning", "-GPSPosition", "-GPSLatitude", "-GPSLongitude"));
            EXIFTOOL_TAGS.values().forEach(list -> list.forEach(tag -> args.add("-" + tag)));
        } else {
            EXIFTOOL_TAGS.forEach((fieldKey, tagList) -> {
                if (removeKeys.contains(fieldKey)) {
                    for (String tag : tagList) args.add("-" + tag + "=");
                }
            });
        }
        args.add((out == null ? src : out).toString());

        Process proc = new ProcessBuilder(args).redirectErrorStream(true).start();
        String gpsPos = null, gpsLat = null, gpsLon = null;
        try {
            try (BufferedReader br = proc.inputReader()) {
                String line;
                while ((line = br.readLine()) != null) {
                    int colon = line.indexOf(':');
                    if (colon < 0) continue;
                    String left = line.substring(0, colon).trim();
                    String val = line.substring(colon + 1).trim();
                    if (val.isEmpty()) continue;

                    String group = "";
                    String tag = left;
                    if (left.startsWith("[") && left.contains("]")) {
                        int close = left.indexOf(']');
                        group = left.substring(1, close).trim();
                        tag = left.substring(close + 1).trim();
                    }
                    if ("Error".equalsIgnoreCase(tag)) throw unsupported("JPEG 文件结构错误: " + val);
                    if (out != null) continue;

                    String loc = group.isEmpty() ? tag : group + ":" + tag;
                    if ("GPSPosition".equals(tag)) gpsPos = val;
                    else if ("GPSLatitude".equals(tag)) gpsLat = val;
                    else if ("GPSLongitude".equals(tag)) gpsLon = val;
                    else if (tag.startsWith("GPS")) recordHit(hits, "gps", val, loc);
                    else if ("Artist".equals(tag) || "Creator".equals(tag)) recordHit(hits, "author", val, loc);
                    else if ("Model".equals(tag)) recordHit(hits, "device_model", val, loc);
                    else if ("Make".equals(tag)) recordHit(hits, "camera_make", val, loc);
                    else if ("DateTimeOriginal".equals(tag) || "DateCreated".equals(tag)) recordHit(hits, "capture_time", val, loc);
                }
            }
            if (proc.waitFor() != 0) throw unsupported("JPEG 元数据处理失败");
        } finally {
            proc.destroyForcibly();
        }

        if (out == null) {
            if (gpsPos != null) {
                hits.remove("gps");
                recordHit(hits, "gps", gpsPos, "EXIF:GPSPosition");
            } else if (gpsLat != null && gpsLon != null) {
                hits.remove("gps");
                recordHit(hits, "gps", gpsLat + ", " + gpsLon, "EXIF:GPSLatitude/Longitude");
            }
        }
    }

    public static String resolveExifToolBinary() {
        boolean isWin = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        List<Path> candidates = isWin
            ? List.of(
                Path.of("tools", "exiftool.exe"),
                Path.of("exiftool.exe"),
                Path.of("C:\\Program Files\\ExifTool\\exiftool.exe")
            )
            : List.of(
                Path.of("/opt/homebrew/bin/exiftool"),
                Path.of("/usr/local/bin/exiftool"),
                Path.of("/usr/bin/exiftool")
            );
        for (Path c : candidates) {
            if (Files.isExecutable(c)) return c.toAbsolutePath().toString();
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String binName = isWin ? "exiftool.exe" : "exiftool";
            for (String dir : pathEnv.split(File.pathSeparator)) {
                Path p = Path.of(dir, binName);
                if (Files.isExecutable(p)) return p.toAbsolutePath().toString();
            }
        }
        return null;
    }

    private static void recordHit(Map<String, HitAccumulator> hits, String fieldKey, String value, String location) {
        hits.computeIfAbsent(fieldKey, k -> new HitAccumulator()).add(value, location);
    }

    private static String defaultRisk(String fieldKey) {
        return switch (fieldKey) {
            case "gps", "machine_name" -> "HIGH";
            case "author", "last_modified_by", "company", "device_model" -> "MEDIUM";
            default -> "LOW";
        };
    }

    private static final class HitAccumulator {
        final LinkedHashSet<String> values = new LinkedHashSet<>();
        final LinkedHashSet<String> locations = new LinkedHashSet<>();

        void add(String value, String location) {
            if (value != null && !value.isBlank()) values.add(value.trim());
            if (location != null && !location.isBlank()) locations.add(location);
        }

        String combinedValue() {
            return String.join(" / ", values);
        }
    }
}
