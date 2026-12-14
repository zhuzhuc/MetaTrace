import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;
import org.apache.pdfbox.Loader;

public final class Metadata {
    public record Scan(Path path, String hash, List<String> fields) {}
    static IOException invalid() { return new IOException("格式不匹配、文件受保护或结构不受支持"); }

    static String fingerprint(Path p) throws Exception {
        var md = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(p),md)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(md.digest());
    }

    public static Scan scan(Path file) throws Exception {
        Path p = file.toAbsolutePath();
        if (!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS) || Files.size(p)>100_000_000)
            throw new IOException("仅支持 100 MB 以内的普通文件");
        String hash = fingerprint(p);
        var fields = process(p,null,Set.of());
        if (!hash.equals(fingerprint(p))) throw new IOException("文件已变化，请重新检测");
        return new Scan(p,hash,List.copyOf(fields));
    }

    public static Path clean(Scan before, Set<String> remove) throws Exception {
        Path p = before.path();
        if (remove.isEmpty() || !before.fields().containsAll(remove)) throw invalid();
        String name = p.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String suffix = name.substring(dot);
        Path tmp = Files.createTempFile(p.getParent(),".metatrace-",suffix);
        try {
            if (!before.hash().equals(fingerprint(p))) throw new IOException("原件已变化，请重新检测");
            process(p,tmp,remove);
            var expected = new HashSet<>(before.fields());
            expected.removeAll(remove);
            if (!expected.equals(new HashSet<>(scan(tmp).fields())) || !before.hash().equals(fingerprint(p)))
                throw new IOException("复检失败或原件发生变化，未导出");
            for (int n=0; n<10000; n++) {
                Path target = p.resolveSibling(name.substring(0,dot)+"_clean"+(n==0?"":"_"+n)+suffix);
                try { return Files.move(tmp,target); }
                catch (FileAlreadyExistsException ignored) { }
            }
            throw new IOException("输出文件重名过多");
        } finally { Files.deleteIfExists(tmp); }
    }

    private static Set<String> process(Path p, Path out, Set<String> remove) throws Exception {
        String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
        var hits = new LinkedHashSet<String>();
        switch (name.substring(name.lastIndexOf('.')+1)) {
            case "pdf" -> {
                try (var doc = Loader.loadPDF(p.toFile())) {
                    if (doc.isEncrypted() || !doc.getSignatureDictionaries().isEmpty() || doc.getNumberOfPages()==0) throw invalid();
                    var info = doc.getDocumentInformation();
                    for (String key : List.of("Author","Creator","Producer")) {
                        String field = fieldName(key);
                        if (!Objects.toString(info.getCustomMetadataValue(key),"").isBlank()) hits.add(field);
                        if (remove.contains(field)) info.getCOSObject().removeItem(org.apache.pdfbox.cos.COSName.getPDFName(key));
                    }
                    var meta = doc.getDocumentCatalog().getMetadata();
                    if (meta!=null) try (var stream = meta.createInputStream()) {
                        byte[] bytes = xml(stream.readNBytes(4_000_001),hits,remove,true);
                        if (out!=null) meta.importXMPMetadata(bytes);
                    }
                    if (out!=null) doc.save(out.toFile());
                }
            }
            case "docx","xlsx","pptx" -> {
                String main = name.endsWith(".docx")?"word/document.xml":name.endsWith(".xlsx")?"xl/workbook.xml":"ppt/presentation.xml";
                try (var zip = new ZipFile(p.toFile());
                     var dest = out==null?null:new ZipOutputStream(Files.newOutputStream(out))) {
                    if (zip.getEntry(main)==null || zip.getEntry("[Content_Types].xml")==null || zip.size()>20000) throw invalid();
                    long total=0;
                    var entries=zip.entries();
                    while (entries.hasMoreElements()) {
                        var e=entries.nextElement();
                        String key=e.getName();
                        String lower=key.toLowerCase(Locale.ROOT);
                        if (lower.contains("_xmlsignatures") || lower.endsWith("vbaproject.bin") ||
                            e.getSize()<0 || (total+=e.getSize())>400_000_000) throw invalid();
                        if (dest!=null) dest.putNextEntry(new ZipEntry(key));
                        try (var in=zip.getInputStream(e)) {
                            if (Set.of("docProps/core.xml","docProps/app.xml","docProps/custom.xml").contains(key)) {
                                byte[] bytes=xml(in.readNBytes(4_000_001),hits,remove,false);
                                if (dest!=null) dest.write(bytes);
                            } else if (dest!=null) {
                                byte[] buffer=new byte[32768];
                                long left=e.getSize();
                                for(int n;(n=in.read(buffer))!=-1;) {
                                    if ((left-=n)<0) throw invalid();
                                    dest.write(buffer,0,n);
                                }
                                if(left!=0) throw invalid();
                            }
                        }
                    }
                }
            }
            case "jpg","jpeg" -> jpeg(p,out,hits,remove);
            default -> throw invalid();
        }
        return hits;
    }

    private static String fieldName(String key) {
        return switch(key) {
            case "creator","Author" -> "作者";
            case "lastModifiedBy" -> "最后修改者";
            case "Company" -> "公司";
            case "MachineName","ComputerName" -> "计算机名";
            case "Creator","CreatorTool","Producer" -> "生成软件";
            default -> null;
        };
    }

    private static byte[] xml(byte[] bytes,Set<String> hits,Set<String> remove,boolean xmp) throws Exception {
        if (bytes.length>4_000_000) throw invalid();
        var factory=DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth","128");
        var doc=factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        var all=doc.getElementsByTagName("*");
        for (int j=all.getLength()-1;j>=0;j--) {
            Element el=(Element)all.item(j);
            String key=el.getLocalName();
            if ("property".equals(key)) key=el.getAttribute("name");
            String field=fieldName(key);
            if (field!=null && !el.getTextContent().isBlank()) {
                hits.add(field);
                if (remove.contains(field)) el.getParentNode().removeChild(el);
            }
            if (xmp) for (int k=el.getAttributes().getLength()-1;k>=0;k--) {
                Attr attr=(Attr)el.getAttributes().item(k);
                String f=fieldName(attr.getLocalName());
                if (f!=null && !attr.getValue().isBlank()) {
                    hits.add(f);
                    if (remove.contains(f)) el.removeAttributeNode(attr);
                }
            }
        }
        if (remove.isEmpty()) return bytes;
        var result=new ByteArrayOutputStream();
        TransformerFactory.newInstance().newTransformer().transform(new DOMSource(doc),new StreamResult(result));
        return result.toByteArray();
    }

    static final Map<String,List<String>> tags=Map.of(
        "GPS 坐标",List.of("GPS:all","XMP-exif:GPS*"),
        "作者",List.of("EXIF:Artist","XMP-dc:Creator"),
        "设备型号",List.of("EXIF:Model","XMP-tiff:Model"),
        "拍摄时间",List.of("EXIF:DateTimeOriginal","XMP-exif:DateTimeOriginal","XMP-photoshop:DateCreated"));

    static void jpeg(Path p, Path out, Set<String> hits,Set<String> remove) throws Exception {
        try(var in=Files.newInputStream(p)) {
            if(in.read()!=255 || in.read()!=216 || in.read()!=255) throw invalid();
        }
        if(out!=null) Files.copy(p,out,StandardCopyOption.REPLACE_EXISTING);
        var args=new ArrayList<String>();
        args.add(Files.isExecutable(Path.of("/opt/homebrew/bin/exiftool"))?"/opt/homebrew/bin/exiftool":"exiftool");
        args.addAll(List.of("-s","-a","-overwrite_original"));
        if(out==null) args.addAll(List.of("-Error","-Warning"));
        tags.forEach((field,keys)->{
            if(out==null || remove.contains(field)) for(String tag:keys) args.add("-"+tag+(out==null?"":"="));
        });
        args.add((out==null?p:out).toString());
        Process proc;
        try { proc=new ProcessBuilder(args).redirectErrorStream(true).start(); }
        catch(IOException e) { throw new IOException("JPEG 处理需要安装 ExifTool"); }
        try {
            try(var lines=proc.inputReader()) {
                for(String line;(line=lines.readLine())!=null;) {
                    String tag=line.split(":",2)[0].strip();
                    if(tag.equals("Error") || tag.equals("Warning")) throw invalid();
                    if(tag.startsWith("GPS")) hits.add("GPS 坐标");
                    if(tag.equals("Artist") || tag.equals("Creator")) hits.add("作者");
                    if(tag.equals("Model")) hits.add("设备型号");
                    if(tag.equals("DateTimeOriginal") || tag.equals("DateCreated")) hits.add("拍摄时间");
                }
            }
            if(proc.waitFor()!=0) throw invalid();
        } finally { proc.destroyForcibly(); }
    }
}
