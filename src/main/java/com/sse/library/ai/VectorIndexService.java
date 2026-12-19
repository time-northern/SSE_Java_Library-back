package com.sse.library.ai;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.*;

import com.sse.library.common.SqlRows;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
public class VectorIndexService {
    private static final Logger LOG=LoggerFactory.getLogger(VectorIndexService.class);
    private final SqlRows sql;
    private final AiClient ai;
    private final VectorStore store;
    private final PdfText pdf;
    private final ExecutorService executor=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(100));

    public VectorIndexService(SqlRows sql,AiClient ai,VectorStore store,PdfText pdf) {
        this.sql=sql; this.ai=ai; this.store=store; this.pdf=pdf;
    }

    public void schedule(BigInteger documentId) {
        if (!ai.configured()) return;
        try {
            executor.execute(() -> {
                try { refresh(documentId); } catch (RuntimeException exception) { LOG.warn("Document vector refresh failed"); }
            });
        } catch (RejectedExecutionException exception) { LOG.warn("Document vector queue is full"); }
    }

    void refresh(BigInteger id) {
        var row=sql.find("""
                SELECT d.*,c.name AS category_name FROM documents d LEFT JOIN categories c ON d.category_id=c.id AND c.deleted_at IS NULL
                WHERE d.id=? AND d.deleted_at IS NULL AND d.status='open'
                """,id);
        // Remove old vectors before embedding a replacement; private data is never indexed.
        store.replace(false,id,List.of(),List.of());
        store.replace(true,id,List.of(),List.of());
        if (row.isEmpty()) return;
        var d=row.get();
        if ("book".equals(d.text("type"))) {
            List<String> text=List.of(d.text("name")+" "+d.text("category_name")+" "+d.text("introduction"));
            store.replace(true,id,text,ai.embeddings(text));
        }
        if (PdfText.isFileDocument(d.text("type")) && PdfText.isPdf(d.text("url"))) {
            List<String> chunks=chunks(pdf.extract(d.text("url")));
            if (!chunks.isEmpty()) store.replace(false,id,chunks,ai.embeddings(chunks));
        }
    }

    static List<String> chunks(String value) {
        int[] points=value.codePoints().toArray();
        List<String> result=new ArrayList<>();
        for (int i=0;i<points.length;i+=450) {
            int end=Math.min(points.length,i+500);
            result.add(new String(points,i,end-i));
            if (end==points.length) break;
        }
        return result;
    }

    @PreDestroy public void close() { executor.shutdownNow(); }
}
