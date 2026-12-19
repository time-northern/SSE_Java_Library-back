package com.sse.library.ai;

import java.io.*;
import java.nio.file.*;
import java.util.Locale;
import java.net.URI;
import com.sse.library.common.ApiException;
import com.sse.library.storage.OssStorage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
public class PdfText {
    private final OssStorage storage;
    public PdfText(OssStorage storage) { this.storage=storage; }

    public static boolean isFileDocument(String type) {
        return "book".equals(type) || "file".equals(type);
    }

    public static boolean isPdf(String key) {
        try {
            String path=URI.create(key.strip().replace(" ","%20")).getPath();
            return path!=null && path.toLowerCase(Locale.ROOT).endsWith(".pdf");
        } catch (IllegalArgumentException exception) {
            return key.toLowerCase(Locale.ROOT).endsWith(".pdf");
        }
    }

    public String extract(String key) {
        if (!isPdf(key)) throw new ApiException(400,"仅支持通过 PDF 链接存储的文档生成摘要");
        Path temporary=null;
        try {
            temporary=Files.createTempFile("library-pdf-",".pdf");
            storage.downloadDocument(key,temporary);
            try (var document=Loader.loadPDF(temporary.toFile())) {
                String text=new PDFTextStripper().getText(document).strip()
                        .replaceAll("[\\r\\n]+","\n").replaceAll("[ \\t]+"," ");
                if (text.isBlank()) throw new ApiException(400,"未能从 PDF 中解析出有效文本");
                return text;
            }
        } catch (IOException exception) {
            throw new ApiException(502,"文档下载或解析失败");
        } finally {
            if (temporary!=null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
        }
    }

    public static String truncate(String value,int limit) {
        if (value.codePointCount(0,value.length())<=limit) return value;
        return value.substring(0,value.offsetByCodePoints(0,limit))+
                "\n\n【说明：正文过长，已截断后续部分；摘要仅基于以上片段。】";
    }
}
