package com.metatrace.client.engine;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Pure-Java JPEG EXIF (TIFF IFD0 / ExifIFD / GPSIFD) and APP1 XMP metadata reader & cleaner.
 * Serves as a zero-dependency cross-platform fallback (especially on Windows) when ExifTool is not installed.
 * Preserves compressed JPEG image data, ICC profiles (APP2), JFIF (APP0), and EXIF Orientation tag.
 */
public final class JpegPureCleaner {
    private static final byte[] EXIF_HEADER = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] XMP_HEADER = "http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII);

    // TIFF / EXIF Tag IDs
    private static final int TAG_MAKE = 0x010F;
    private static final int TAG_MODEL = 0x0110;
    private static final int TAG_ARTIST = 0x013B;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_GPS_IFD = 0x8825;
    private static final int TAG_DATETIME_ORIGINAL = 0x9003;
    private static final int TAG_GPS_LAT_REF = 0x0001;
    private static final int TAG_GPS_LAT = 0x0002;
    private static final int TAG_GPS_LON_REF = 0x0003;
    private static final int TAG_GPS_LON = 0x0004;

    private JpegPureCleaner() {}

    public record JpegTagHit(String fieldKey, String value, String location) {}

    public static List<JpegTagHit> scan(Path file) throws IOException {
        byte[] data = Files.readAllBytes(file);
        if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            throw new IOException("不是有效的 JPEG 文件");
        }
        List<JpegTagHit> hits = new ArrayList<>();
        int pos = 2;
        while (pos + 4 <= data.length) {
            if ((data[pos] & 0xFF) != 0xFF) break;
            int marker = data[pos + 1] & 0xFF;
            if (marker == 0xDA || marker == 0xD9) break; // SOS or EOI
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                pos += 2;
                continue;
            }
            int segLen = ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            if (segLen < 2 || pos + 2 + segLen > data.length) break;
            int payloadStart = pos + 4;
            int payloadLen = segLen - 2;

            if (marker == 0xE1) {
                if (startsWith(data, payloadStart, payloadLen, EXIF_HEADER)) {
                    parseExifTiff(data, payloadStart + 6, payloadLen - 6, hits, null);
                } else if (startsWith(data, payloadStart, payloadLen, XMP_HEADER)) {
                    String xmp = new String(data, payloadStart + XMP_HEADER.length, payloadLen - XMP_HEADER.length, StandardCharsets.UTF_8);
                    parseXmpSnippet(xmp, hits);
                }
            }
            pos += 2 + segLen;
        }
        return hits;
    }

    public static void clean(Path src, Path dst, Set<String> removeKeys) throws IOException {
        byte[] data = Files.readAllBytes(src);
        if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            throw new IOException("不是有效的 JPEG 文件");
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        out.write(0xFF);
        out.write(0xD8);

        int pos = 2;
        while (pos + 2 <= data.length) {
            if ((data[pos] & 0xFF) != 0xFF) {
                out.write(data, pos, data.length - pos);
                break;
            }
            int marker = data[pos + 1] & 0xFF;
            if (marker == 0xDA || marker == 0xD9) {
                out.write(data, pos, data.length - pos);
                break;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                out.write(data, pos, 2);
                pos += 2;
                continue;
            }
            if (pos + 4 > data.length) {
                out.write(data, pos, data.length - pos);
                break;
            }
            int segLen = ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            if (segLen < 2 || pos + 2 + segLen > data.length) {
                out.write(data, pos, data.length - pos);
                break;
            }

            int payloadStart = pos + 4;
            int payloadLen = segLen - 2;

            if (marker == 0xE1 && startsWith(data, payloadStart, payloadLen, EXIF_HEADER)) {
                byte[] copy = Arrays.copyOfRange(data, payloadStart + 6, payloadStart + payloadLen);
                parseExifTiff(copy, 0, copy.length, new ArrayList<>(), removeKeys);
                out.write(0xFF);
                out.write(0xE1);
                int newSegLen = 2 + EXIF_HEADER.length + copy.length;
                out.write((newSegLen >> 8) & 0xFF);
                out.write(newSegLen & 0xFF);
                out.write(EXIF_HEADER);
                out.write(copy);
            } else if (marker == 0xE1 && startsWith(data, payloadStart, payloadLen, XMP_HEADER)) {
                String xmp = new String(data, payloadStart + XMP_HEADER.length, payloadLen - XMP_HEADER.length, StandardCharsets.UTF_8);
                String cleanedXmp = cleanXmpSnippet(xmp, removeKeys);
                byte[] xmpBytes = cleanedXmp.getBytes(StandardCharsets.UTF_8);
                int newSegLen = 2 + XMP_HEADER.length + xmpBytes.length;
                if (newSegLen <= 65535) {
                    out.write(0xFF);
                    out.write(0xE1);
                    out.write((newSegLen >> 8) & 0xFF);
                    out.write(newSegLen & 0xFF);
                    out.write(XMP_HEADER);
                    out.write(xmpBytes);
                }
            } else {
                out.write(data, pos, 2 + segLen);
            }
            pos += 2 + segLen;
        }

        Files.write(dst, out.toByteArray());
    }

    private static void parseExifTiff(byte[] buf, int tiffStart, int tiffLen, List<JpegTagHit> hits, Set<String> removeKeys) {
        if (tiffLen < 8) return;
        ByteOrder order;
        if (buf[tiffStart] == 'I' && buf[tiffStart + 1] == 'I') {
            order = ByteOrder.LITTLE_ENDIAN;
        } else if (buf[tiffStart] == 'M' && buf[tiffStart + 1] == 'M') {
            order = ByteOrder.BIG_ENDIAN;
        } else {
            return;
        }
        ByteBuffer bb = ByteBuffer.wrap(buf, tiffStart, tiffLen).slice().order(order);
        if (bb.getShort(2) != 42) return;
        int ifd0Offset = bb.getInt(4);
        if (ifd0Offset < 8 || ifd0Offset + 2 > tiffLen) return;

        int exifIfdOffset = -1;
        int gpsIfdOffset = -1;

        int count = Short.toUnsignedInt(bb.getShort(ifd0Offset));
        for (int i = 0; i < count; i++) {
            int entryPos = ifd0Offset + 2 + i * 12;
            if (entryPos + 12 > tiffLen) break;
            int tag = Short.toUnsignedInt(bb.getShort(entryPos));
            int type = Short.toUnsignedInt(bb.getShort(entryPos + 2));
            int valCount = bb.getInt(entryPos + 4);

            if (tag == TAG_EXIF_IFD) {
                exifIfdOffset = bb.getInt(entryPos + 8);
            } else if (tag == TAG_GPS_IFD) {
                gpsIfdOffset = bb.getInt(entryPos + 8);
                if (removeKeys != null && removeKeys.contains("gps")) {
                    // Zero out GPS IFD pointer and GPS entries
                    wipeIfd(buf, tiffStart, tiffLen, order, gpsIfdOffset);
                    bb.putShort(entryPos, (short) 0x0000);
                    bb.putInt(entryPos + 8, 0);
                }
            } else if (tag == TAG_MAKE) {
                handleAsciiTag(buf, tiffStart, tiffLen, bb, entryPos, type, valCount, "camera_make", "EXIF:Make", hits, removeKeys);
            } else if (tag == TAG_MODEL) {
                handleAsciiTag(buf, tiffStart, tiffLen, bb, entryPos, type, valCount, "device_model", "EXIF:Model", hits, removeKeys);
            } else if (tag == TAG_ARTIST) {
                handleAsciiTag(buf, tiffStart, tiffLen, bb, entryPos, type, valCount, "author", "EXIF:Artist", hits, removeKeys);
            }
        }

        if (exifIfdOffset >= 8 && exifIfdOffset + 2 <= tiffLen) {
            int ec = Short.toUnsignedInt(bb.getShort(exifIfdOffset));
            for (int i = 0; i < ec; i++) {
                int entryPos = exifIfdOffset + 2 + i * 12;
                if (entryPos + 12 > tiffLen) break;
                int tag = Short.toUnsignedInt(bb.getShort(entryPos));
                int type = Short.toUnsignedInt(bb.getShort(entryPos + 2));
                int valCount = bb.getInt(entryPos + 4);
                if (tag == TAG_DATETIME_ORIGINAL) {
                    handleAsciiTag(buf, tiffStart, tiffLen, bb, entryPos, type, valCount, "capture_time", "EXIF:DateTimeOriginal", hits, removeKeys);
                }
            }
        }

        if (removeKeys == null && gpsIfdOffset >= 8 && gpsIfdOffset + 2 <= tiffLen) {
            String gpsVal = readGpsSummary(buf, tiffStart, tiffLen, bb, gpsIfdOffset);
            if (gpsVal != null) {
                hits.add(new JpegTagHit("gps", gpsVal, "EXIF:GPS"));
            }
        }
    }

    private static void handleAsciiTag(
        byte[] buf, int tiffStart, int tiffLen, ByteBuffer bb,
        int entryPos, int type, int valCount,
        String fieldKey, String location,
        List<JpegTagHit> hits, Set<String> removeKeys
    ) {
        if (type != 2 || valCount <= 0) return;
        int dataPos = valCount <= 4 ? (entryPos + 8) : bb.getInt(entryPos + 8);
        if (dataPos < 0 || dataPos + valCount > tiffLen) return;
        String value = readAscii(buf, tiffStart + dataPos, valCount).trim();
        if (value.isEmpty()) return;
        if (removeKeys == null) {
            hits.add(new JpegTagHit(fieldKey, value, location));
        } else if (removeKeys.contains(fieldKey)) {
            Arrays.fill(buf, tiffStart + dataPos, tiffStart + dataPos + valCount, (byte) 0);
            bb.putShort(entryPos, (short) 0x0000);
            bb.putInt(entryPos + 4, 0);
            bb.putInt(entryPos + 8, 0);
        }
    }

    private static String readGpsSummary(byte[] buf, int tiffStart, int tiffLen, ByteBuffer bb, int gpsOffset) {
        int count = Short.toUnsignedInt(bb.getShort(gpsOffset));
        if (count == 0) return null;
        String latRef = "N", lonRef = "E";
        Double lat = null, lon = null;
        boolean hasAnyGps = false;

        for (int i = 0; i < count; i++) {
            int ep = gpsOffset + 2 + i * 12;
            if (ep + 12 > tiffLen) break;
            int tag = Short.toUnsignedInt(bb.getShort(ep));
            int type = Short.toUnsignedInt(bb.getShort(ep + 2));
            int vc = bb.getInt(ep + 4);
            if (tag == 0) continue;
            hasAnyGps = true;
            if (tag == TAG_GPS_LAT_REF && type == 2 && vc >= 1) {
                String r = readAscii(buf, tiffStart + ep + 8, Math.min(vc, 4)).trim();
                if (!r.isEmpty()) latRef = r;
            } else if (tag == TAG_GPS_LON_REF && type == 2 && vc >= 1) {
                String r = readAscii(buf, tiffStart + ep + 8, Math.min(vc, 4)).trim();
                if (!r.isEmpty()) lonRef = r;
            } else if (tag == TAG_GPS_LAT && type == 5 && vc >= 3) {
                lat = readRationalDms(bb, bb.getInt(ep + 8), tiffLen);
            } else if (tag == TAG_GPS_LON && type == 5 && vc >= 3) {
                lon = readRationalDms(bb, bb.getInt(ep + 8), tiffLen);
            }
        }
        if (!hasAnyGps) return null;
        if (lat != null && lon != null) {
            return String.format(Locale.ROOT, "%.4f° %s, %.4f° %s", lat, latRef, lon, lonRef);
        }
        return "GPS 定位标签已检出";
    }

    private static Double readRationalDms(ByteBuffer bb, int offset, int tiffLen) {
        if (offset < 0 || offset + 24 > tiffLen) return null;
        double d = rational(bb, offset);
        double m = rational(bb, offset + 8);
        double s = rational(bb, offset + 16);
        return d + m / 60.0 + s / 3600.0;
    }

    private static double rational(ByteBuffer bb, int off) {
        long num = Integer.toUnsignedLong(bb.getInt(off));
        long den = Integer.toUnsignedLong(bb.getInt(off + 4));
        return den == 0 ? 0.0 : (double) num / (double) den;
    }

    private static void wipeIfd(byte[] buf, int tiffStart, int tiffLen, ByteOrder order, int offset) {
        if (offset < 8 || offset + 2 > tiffLen) return;
        ByteBuffer bb = ByteBuffer.wrap(buf, tiffStart, tiffLen).slice().order(order);
        int count = Short.toUnsignedInt(bb.getShort(offset));
        int end = Math.min(tiffLen, offset + 2 + count * 12);
        Arrays.fill(buf, tiffStart + offset, tiffStart + end, (byte) 0);
    }

    private static void parseXmpSnippet(String xmp, List<JpegTagHit> hits) {
        extractXmlTag(xmp, "exif:GPSLatitude").ifPresent(lat ->
            hits.add(new JpegTagHit("gps", lat, "XMP:exif:GPSLatitude")));
        extractXmlTag(xmp, "tiff:Model").ifPresent(v -> hits.add(new JpegTagHit("device_model", v, "XMP:tiff:Model")));
        extractXmlTag(xmp, "tiff:Make").ifPresent(v -> hits.add(new JpegTagHit("camera_make", v, "XMP:tiff:Make")));
        extractXmlTag(xmp, "dc:creator").ifPresent(v -> hits.add(new JpegTagHit("author", v.replaceAll("<[^>]+>", "").trim(), "XMP:dc:creator")));
        extractXmlTag(xmp, "exif:DateTimeOriginal").ifPresent(v -> hits.add(new JpegTagHit("capture_time", v, "XMP:exif:DateTimeOriginal")));
    }

    private static String cleanXmpSnippet(String xmp, Set<String> removeKeys) {
        String res = xmp;
        if (removeKeys.contains("gps")) {
            res = res.replaceAll("(?s)<exif:GPS[^>]*>.*?</exif:GPS[^>]*>", "");
            res = res.replaceAll("\\s+exif:GPS[A-Za-z]+=\"[^\"]*\"", "");
        }
        if (removeKeys.contains("device_model")) {
            res = res.replaceAll("(?s)<tiff:Model>.*?</tiff:Model>", "");
            res = res.replaceAll("\\s+tiff:Model=\"[^\"]*\"", "");
        }
        if (removeKeys.contains("camera_make")) {
            res = res.replaceAll("(?s)<tiff:Make>.*?</tiff:Make>", "");
            res = res.replaceAll("\\s+tiff:Make=\"[^\"]*\"", "");
        }
        if (removeKeys.contains("author")) {
            res = res.replaceAll("(?s)<dc:creator>.*?</dc:creator>", "");
        }
        if (removeKeys.contains("capture_time")) {
            res = res.replaceAll("(?s)<exif:DateTimeOriginal>.*?</exif:DateTimeOriginal>", "");
            res = res.replaceAll("(?s)<photoshop:DateCreated>.*?</photoshop:DateCreated>", "");
            res = res.replaceAll("\\s+exif:DateTimeOriginal=\"[^\"]*\"", "");
        }
        return res;
    }

    private static Optional<String> extractXmlTag(String xml, String tag) {
        var m = java.util.regex.Pattern.compile("(?s)<" + tag + "[^>]*>(.*?)</" + tag + ">").matcher(xml);
        if (m.find()) {
            String val = m.group(1).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
            if (!val.isEmpty()) return Optional.of(val);
        }
        var attr = java.util.regex.Pattern.compile(tag + "=\"([^\"]+)\"").matcher(xml);
        if (attr.find() && !attr.group(1).isBlank()) return Optional.of(attr.group(1).trim());
        return Optional.empty();
    }

    private static String readAscii(byte[] buf, int off, int len) {
        int end = off;
        while (end < off + len && buf[end] != 0) end++;
        return new String(buf, off, end - off, StandardCharsets.UTF_8);
    }

    private static boolean startsWith(byte[] data, int off, int len, byte[] prefix) {
        if (len < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[off + i] != prefix[i]) return false;
        }
        return true;
    }
}
