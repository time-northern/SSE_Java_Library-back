package com.sse.library.ai;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.sse.library.storage.OssStorage;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PdfTextTest {
    @TempDir Path directory;

    @Test
    void extractsRealPdfThroughStorageAndRemovesTemporaryFile() throws Exception {
        Path sample=directory.resolve("fixture.pdf");
        try (PDDocument document=new PDDocument()) {
            PDPage page=new PDPage();
            document.addPage(page);
            try (PDPageContentStream graphics=new PDPageContentStream(document,page)) {
                graphics.beginText();
                graphics.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                graphics.newLineAtOffset(30,700);
                graphics.showText("Library PDF text");
                graphics.endText();
            }
            document.save(sample.toFile());
        }
        OssStorage storage=mock(OssStorage.class);
        doAnswer(invocation -> {
            Files.copy(sample,invocation.getArgument(1),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return null;
        }).when(storage).downloadDocument(eq("files/sample.PDF"),any(Path.class));
        assertThat(new PdfText(storage).extract("files/sample.PDF")).isEqualTo("Library PDF text");
        var capture=org.mockito.ArgumentCaptor.forClass(Path.class);
        verify(storage).downloadDocument(eq("files/sample.PDF"),capture.capture());
        assertThat(Files.exists(capture.getValue())).isFalse();
    }

    @Test
    void chunksUnicodeCodePointsWithSpecifiedOverlapAndTruncatesSummary() {
        List<String> chunks=VectorIndexService.chunks("😀".repeat(501));
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).codePointCount(0,chunks.get(0).length())).isEqualTo(500);
        assertThat(chunks.get(1).codePointCount(0,chunks.get(1).length())).isEqualTo(51);
        assertThat(PdfText.truncate("😀".repeat(5),4)).startsWith("😀".repeat(4)+"\n");
    }
}
