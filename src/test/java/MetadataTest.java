import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDMetadata;

class MetadataTest {
    @TempDir Path dir;

    Path fixture() throws Exception {
        Path p = dir.resolve("sample.pdf");
        try (var doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.getDocumentInformation().setAuthor("Sample");
            doc.getDocumentInformation().setProducer("Test");
            var meta = new PDMetadata(doc);
            meta.importXMPMetadata("""
                <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                 <rdf:Description xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <dc:creator><rdf:Seq><rdf:li>Sample</rdf:li></rdf:Seq></dc:creator>
                 </rdf:Description>
                </rdf:RDF>
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            doc.getDocumentCatalog().setMetadata(meta);
            doc.save(p.toFile());
        }
        return p;
    }

    @Test void cleanBothStoresAndPreserveExistingOutput() throws Exception {
        var before = Metadata.scan(fixture());
        Path previous = Files.writeString(dir.resolve("sample_clean.pdf"),"keep");
        var copy = Metadata.clean(before,Set.of("作者"));
        assertEquals("sample_clean_1.pdf",copy.getFileName().toString());
        assertEquals("keep",Files.readString(previous));
        assertEquals(List.of("生成软件"),Metadata.scan(copy).fields());
        assertEquals(before,Metadata.scan(before.path()));
        try (var doc = org.apache.pdfbox.Loader.loadPDF(copy.toFile())) {
            assertNull(doc.getDocumentInformation().getAuthor());
            try(var in=doc.getDocumentCatalog().getMetadata().createInputStream()) {
                assertFalse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).contains("Sample"));
            }
        }
    }

    @Test void rejectChangedOriginal() throws Exception {
        var before = Metadata.scan(fixture());
        Files.writeString(before.path(),"changed");
        assertThrows(java.io.IOException.class,()->Metadata.clean(before,Set.of("作者")));
        try(var files=Files.list(dir)) { assertEquals(1,files.count()); }
    }
}
