package com.sse.library.ai;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sse.library.common.ApiException;
import com.sse.library.common.SqlRows;
import com.sse.library.document.DocumentService;
import com.sse.library.document.DocumentViews;
import com.sse.library.security.AuthenticatedUser;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import static com.sse.library.common.SqlRows.*;

@Service
@Profile("!bootstrap")
public class AiContentService {
    static final String SUMMARY_PROMPT="你是专业的文献与教材摘要助手。基于正文输出结构化中文摘要，信息不足时如实说明，不编造事实，不寒暄，不使用Markdown格式。";
    static final String CHAT_PROMPT="你是专业的图书馆智能助手，友好、准确地回答图书馆资源、服务和学习问题。不确定时如实告知用户。使用标准Markdown格式。";
    private final SqlRows sql;
    private final AiClient ai;
    private final VectorStore vectors;
    private final PdfText pdf;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final DocumentService documents;

    public AiContentService(SqlRows sql,AiClient ai,VectorStore vectors,PdfText pdf,StringRedisTemplate redis,
                            ObjectMapper json,DocumentService documents) {
        this.sql=sql; this.ai=ai; this.vectors=vectors; this.pdf=pdf; this.redis=redis; this.json=json; this.documents=documents;
    }

    public record Cache(String summary,BigInteger summaryId,String srcHash) {}

    public Map<String,Object> summary(AuthenticatedUser user,String type,BigInteger id,boolean regenerate) {
        String source=source(user,type,id);
        String hash=hash(source), key="ai_summary:"+type+":"+id;
        if (!regenerate) {
            try {
                String raw=redis.opsForValue().get(key);
                if (raw!=null) {
                    Cache cached=json.readValue(raw,Cache.class);
                    if (hash.equals(cached.srcHash())) return summaryView(type,id,cached,true);
                }
            } catch (Exception ignored) {}
        }
        String text=ai.chat(summaryMessages(source));
        Instant now=Instant.now();
        Cache value=new Cache(text,BigInteger.valueOf(now.getEpochSecond()).multiply(BigInteger.valueOf(1_000_000_000)).add(BigInteger.valueOf(now.getNano())),hash);
        try { redis.opsForValue().set(key,json.writeValueAsString(value),Duration.ofDays(7)); } catch (Exception ignored) {}
        return summaryView(type,id,value,false);
    }

    private Map<String,Object> summaryView(String type,BigInteger id,Cache cached,boolean hit) {
        return object("fromcache",hit,"contentType",type,"contentId",id,"summaryId",cached.summaryId(),"summary",cached.summary());
    }

    public String source(AuthenticatedUser user,String type,BigInteger id) {
        if ("document".equals(type)) {
            Row d=sql.require(404,"文档不存在","SELECT * FROM documents WHERE id=? AND deleted_at IS NULL",id);
            if (!"open".equals(d.text("status")) && !user.userId().equals(d.id("uploader_id")) && !"admin".equals(user.role()))
                throw new ApiException(403,"无权对此文档生成摘要");
            if (!PdfText.isFileDocument(d.text("type"))) {
                throw new ApiException(400,"仅支持系统上传的 PDF 文档生成摘要");
            }
            return PdfText.truncate(pdf.extract(d.text("url")),80000);
        }
        if ("post".equals(type)) {
            Row p=sql.require(404,"帖子不存在","SELECT * FROM posts WHERE id=? AND deleted_at IS NULL",id);
            return PdfText.truncate("标题："+p.text("title")+"\n\n正文：\n"+p.text("content"),80000);
        }
        throw new ApiException(400,"无效的内容类型");
    }

    public List<AiClient.Message> summaryMessages(String text) {
        return List.of(new AiClient.Message("system",SUMMARY_PROMPT),new AiClient.Message("user","请根据以下素材输出摘要：\n\n"+text));
    }

    public String enhance(String question) {
        try {
            var vector=ai.embeddings(List.of(question)).get(0);
            List<String> texts=vectors.search(false,vector,3).stream()
                    .filter(hit -> sql.find("""
                            SELECT url FROM documents WHERE id=? AND status='open' AND deleted_at IS NULL
                            AND type IN ('book','file')
                            """,hit.id()).map(row -> PdfText.isPdf(row.text("url"))).orElse(false))
                    .map(VectorStore.Hit::content).toList();
            if (!texts.isEmpty()) return "请结合以下参考资料回答问题。如果没有相关信息，请明确告知，不要编造。\n参考资料：\n"
                    +String.join("\n\n---\n\n",texts)+"\n我的问题："+question;
        } catch (RuntimeException ignored) {}
        return question;
    }

    public List<DocumentViews.Detail> recommend(BigInteger user) {
        var recent=sql.query("""
                SELECT d.*,c.name AS category_name FROM
                  (SELECT source_id,updated_at,id FROM view_histories WHERE user_id=? AND source_type='document' AND deleted_at IS NULL
                   ORDER BY updated_at DESC,id DESC LIMIT 20) h
                JOIN documents d ON d.id=h.source_id AND d.deleted_at IS NULL AND d.type='book' AND d.status='open'
                LEFT JOIN categories c ON c.id=d.category_id AND c.deleted_at IS NULL
                ORDER BY h.updated_at DESC,h.id DESC LIMIT 10
                """,user);
        List<BigInteger> ids=new ArrayList<>();
        if (!recent.isEmpty()) {
            List<List<Float>> embedded=ai.embeddings(recent.stream()
                    .map(r -> r.text("name")+" "+r.text("category_name")+" "+r.text("introduction")).toList());
            List<Float> average=new ArrayList<>(Collections.nCopies(embedded.get(0).size(),0f));
            for (var vector:embedded) for (int i=0;i<vector.size();i++) average.set(i,average.get(i)+vector.get(i)/embedded.size());
            try { ids.addAll(vectors.search(true,average,10).stream().map(VectorStore.Hit::id).toList()); } catch (RuntimeException ignored) {}
        }
        List<DocumentViews.Detail> candidates=documents.openBooks(ids);
        if (candidates.isEmpty()) candidates=documents.openBooks(sql.query("""
                SELECT id FROM documents WHERE type='book' AND status='open' AND deleted_at IS NULL
                ORDER BY read_counts DESC,id DESC LIMIT 10
                """).stream().map(r -> r.id("id")).toList());
        if (candidates.isEmpty()) return List.of();
        Map<BigInteger,DocumentViews.Detail> allowed=new LinkedHashMap<>();
        candidates.forEach(d -> allowed.put(d.infoBrief().documentId(),d));
        String prompt="你是图书推荐助手。用户近期关注："+recent.stream().map(r -> r.text("name")).toList()
                +"。从候选中挑选并重排，只输出逗号分隔的ID："
                +candidates.stream().map(d -> "["+d.infoBrief().documentId()+"] "+d.infoBrief().name()+" 作者："+d.author()).toList();
        try {
            String output=ai.chat(List.of(new AiClient.Message("user",prompt)));
            Set<BigInteger> seen=new LinkedHashSet<>();
            var matcher=Pattern.compile("[0-9]+").matcher(output);
            while (matcher.find()) {
                BigInteger id=new BigInteger(matcher.group());
                if (allowed.containsKey(id)) seen.add(id);
            }
            if (!seen.isEmpty()) return seen.stream().map(allowed::get).toList();
        } catch (RuntimeException ignored) {}
        return candidates;
    }

    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
}
