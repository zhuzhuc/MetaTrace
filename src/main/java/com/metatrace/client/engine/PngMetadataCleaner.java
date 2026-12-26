package com.metatrace.client.engine;

import com.metatrace.client.engine.JpegPureCleaner.JpegTagHit;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.CRC32;
import java.util.zip.InflaterInputStream;

/**
 * Pure-Java PNG chunk metadata reader & lossless selective cleaner.
 * Handles tEXt, iTXt (including XMP), zTXt, eXIf (raw TIFF EXIF), and tIME chunks.
 * Preserves IHDR, PLTE, IDAT, IEND, sRGB, iCCP, gAMA, cHRM, pHYs, tRNS verbatim.
 */
public final class PngMetadataCleaner {
    private static final byte[] PNG_SIG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private PngMetadataCleaner() {}

    public static List<JpegTagHit> scan(Path src) throws IOException {
        return process(src, null, null);
    }

    public static void clean(Path src, Path dst, Set<String> removeKeys) throws IOException {
        if (Files.exists(dst) && Files.isSameFile(src, dst)) throw new IOException("不能覆盖原文件");
        process(src, dst, removeKeys);
    }

    private static List<JpegTagHit> process(Path src, Path dst, Set<String> remove) throws IOException {
        List<JpegTagHit> hits = new ArrayList<>();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(src)));
             var out = new DataOutputStream(dst == null ? OutputStream.nullOutputStream()
                 : new BufferedOutputStream(Files.newOutputStream(dst)))) {
            byte[] sig = new byte[8];
            in.readFully(sig);
            if (!Arrays.equals(sig, PNG_SIG)) throw new IOException("不是有效的 PNG 文件");
            out.write(sig);

            boolean sawIhdr = false, sawIend = false;
            while (true) {
                int len;
                try {
                    len = in.readInt();
                } catch (EOFException eof) {
                    break;
                }
                if (len < 0 || len > 100 * 1024 * 1024) throw new IOException("PNG 块长度异常");
                byte[] typeBytes = new byte[4];
                in.readFully(typeBytes);
                String type = new String(typeBytes, StandardCharsets.US_ASCII);
                if ("IHDR".equals(type)) sawIhdr = true;

                // Stream large IDAT chunks directly without buffering entire image data
                if ("IDAT".equals(type)) {
                    if (dst != null) {
                        out.writeInt(len);
                        out.write(typeBytes);
                        copyExact(in, out, len + 4L);
                    } else {
                        in.skipNBytes(len + 4L);
                    }
                    continue;
                }

                byte[] data = new byte[len];
                in.readFully(data);
                int crc = in.readInt();

                boolean dropChunk = false;
                boolean modified = false;

                switch (type) {
                    case "tEXt" -> {
                        int nul = indexOfZero(data, 0);
                        if (nul > 0) {
                            String kw = new String(data, 0, nul, StandardCharsets.ISO_8859_1).trim();
                            String val = new String(data, nul + 1, data.length - nul - 1, StandardCharsets.ISO_8859_1).trim();
                            String fieldKey = mapPngKeyword(kw);
                            if (fieldKey != null && !val.isEmpty()) {
                                hits.add(new JpegTagHit(fieldKey, val, "PNG tEXt:" + kw));
                                if (remove != null && remove.contains(fieldKey)) dropChunk = true;
                            }
                        }
                    }
                    case "zTXt" -> {
                        int nul = indexOfZero(data, 0);
                        if (nul > 0 && nul + 2 <= data.length && data[nul + 1] == 0) {
                            String kw = new String(data, 0, nul, StandardCharsets.ISO_8859_1).trim();
                            String fieldKey = mapPngKeyword(kw);
                            if (fieldKey != null) {
                                String val = inflateText(data, nul + 2, data.length - nul - 2);
                                if (!val.isEmpty()) {
                                    hits.add(new JpegTagHit(fieldKey, val, "PNG zTXt:" + kw));
                                    if (remove != null && remove.contains(fieldKey)) dropChunk = true;
                                }
                            }
                        }
                    }
                    case "iTXt" -> {
                        int nul1 = indexOfZero(data, 0);
                        if (nul1 > 0 && nul1 + 3 <= data.length) {
                            String kw = new String(data, 0, nul1, StandardCharsets.ISO_8859_1).trim();
                            int compFlag = data[nul1 + 1] & 0xFF;
                            int compMethod = data[nul1 + 2] & 0xFF;
                            int nul2 = indexOfZero(data, nul1 + 3);
                            int nul3 = nul2 >= 0 ? indexOfZero(data, nul2 + 1) : -1;
                            if (nul3 >= 0) {
                                String val = compFlag == 0
                                    ? new String(data, nul3 + 1, data.length - nul3 - 1, StandardCharsets.UTF_8).trim()
                                    : (compMethod == 0 ? inflateText(data, nul3 + 1, data.length - nul3 - 1) : "");
                                if ("XML:com.adobe.xmp".equalsIgnoreCase(kw)) {
                                    if (!val.isEmpty()) {
                                        if (val.contains("creator") || val.contains("Author")) {
                                            hits.add(new JpegTagHit("author", extractSimpleXml(val, "creator", "Author"), "PNG iTXt:XMP"));
                                        }
                                        if (val.contains("CreatorTool") || val.contains("Software")) {
                                            hits.add(new JpegTagHit("software", extractSimpleXml(val, "CreatorTool", "Software"), "PNG iTXt:XMP"));
                                        }
                                        if (remove != null && (remove.contains("author") || remove.contains("software") || remove.contains("gps"))) {
                                            dropChunk = true;
                                        }
                                    }
                                } else {
                                    String fieldKey = mapPngKeyword(kw);
                                    if (fieldKey != null && !val.isEmpty()) {
                                        hits.add(new JpegTagHit(fieldKey, val, "PNG iTXt:" + kw));
                                        if (remove != null && remove.contains(fieldKey)) dropChunk = true;
                                    }
                                }
                            }
                        }
                    }
                    case "eXIf" -> {
                        if (data.length >= 8) {
                            JpegPureCleaner.parseExifTiff(data, 0, data.length, hits, remove);
                            if (remove != null && !remove.isEmpty()) {
                                modified = true;
                            }
                        }
                    }
                    case "tIME" -> {
                        if (data.length == 7) {
                            int y = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
                            int m = data[2] & 0xFF, d = data[3] & 0xFF, h = data[4] & 0xFF, mi = data[5] & 0xFF, s = data[6] & 0xFF;
                            String ts = String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d:%02d", y, m, d, h, mi, s);
                            hits.add(new JpegTagHit("created_time", ts, "PNG tIME"));
                            if (remove != null && remove.contains("created_time")) dropChunk = true;
                        }
                    }
                    case "IEND" -> sawIend = true;
                    default -> { /* Preserve image/color chunks verbatim */ }
                }

                if (dst != null && !dropChunk) {
                    out.writeInt(data.length);
                    out.write(typeBytes);
                    out.write(data);
                    if (modified) {
                        CRC32 c = new CRC32();
                        c.update(typeBytes);
                        c.update(data);
                        out.writeInt((int) c.getValue());
                    } else {
                        out.writeInt(crc);
                    }
                }
                if (sawIend) break;
            }
            if (!sawIhdr || !sawIend) throw new IOException("PNG 文件结构不完整");
        }
        return hits;
    }

    private static String mapPngKeyword(String keyword) {
        if (keyword == null) return null;
        return switch (keyword.trim().toLowerCase(Locale.ROOT)) {
            case "author", "artist", "creator" -> "author";
            case "software", "source", "application" -> "software";
            case "title" -> "title";
            case "description", "comment", "subject" -> "subject";
            case "creation time", "date", "created" -> "created_time";
            case "camera", "model", "device" -> "device_model";
            case "make" -> "camera_make";
            case "gps", "location" -> "gps";
            default -> null;
        };
    }

    private static int indexOfZero(byte[] data, int start) {
        for (int i = start; i < data.length; i++) {
            if (data[i] == 0) return i;
        }
        return -1;
    }

    private static String inflateText(byte[] buf, int off, int len) {
        try (var zis = new InflaterInputStream(new ByteArrayInputStream(buf, off, len))) {
            byte[] raw = zis.readNBytes(2_000_000);
            return new String(raw, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private static String extractSimpleXml(String xml, String... tags) {
        for (String t : tags) {
            int start = xml.indexOf(":" + t + ">");
            if (start < 0) start = xml.indexOf("<" + t + ">");
            if (start >= 0) {
                int gt = xml.indexOf('>', start);
                int end = xml.indexOf("</", gt + 1);
                if (gt > 0 && end > gt) {
                    String inner = xml.substring(gt + 1, end).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
                    if (!inner.isEmpty()) return inner;
                }
            }
        }
        return "XMP 元数据";
    }

    private static void copyExact(InputStream in, OutputStream out, long total) throws IOException {
        byte[] buf = new byte[32768];
        long left = total;
        while (left > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (n < 0) throw new EOFException("PNG 数据流提前结束");
            out.write(buf, 0, n);
            left -= n;
        }
    }
}
