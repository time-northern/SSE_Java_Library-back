package com.sse.library.ai;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.function.BiConsumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sse.library.common.ApiException;
import com.sse.library.config.LibraryProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
public class AiClient {
    public record Message(String role,String content) {}
    private final LibraryProperties.Dashscope settings;
    private final int dimension;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AiClient(LibraryProperties properties,ObjectMapper json) {
        this.settings=properties.dashscope(); this.dimension=properties.milvus().vectorDimension(); this.json=json;
    }

    public boolean configured() { return settings.apiKey()!=null && !settings.apiKey().isBlank(); }

    public String chat(List<Message> messages) {
        JsonNode result=request(settings.endpoint(),Map.of("model",settings.model(),"messages",messages,"stream",false));
        JsonNode content=result.path("choices").path(0).path("message").path("content");
        if (!content.isTextual()) throw failure();
        return content.asText();
    }

    public List<List<Float>> embeddings(List<String> texts) {
        List<List<Float>> vectors=new ArrayList<>();
        for (int start=0;start<texts.size();start+=20) {
            var batch=texts.subList(start,Math.min(start+20,texts.size()));
            List<Map<String,String>> contents=batch.stream().map(t -> Map.of("text",t)).toList();
            var data=request(settings.embeddingEndpoint(),Map.of("model",settings.embeddingModel(),"input",Map.of("contents",contents),
                    "parameters",Map.of("dimension",dimension))).path("output").path("embeddings");
            if (!data.isArray() || data.size()!=batch.size()) throw failure();
            for (JsonNode item:data) {
                JsonNode values=item.path("embedding");
                if (!values.isArray() || values.size()!=dimension) throw failure();
                List<Float> vector=new ArrayList<>(dimension);
                for (JsonNode value:values) {
                    if (!value.isNumber() || !Float.isFinite(value.floatValue())) throw failure();
                    vector.add(value.floatValue());
                }
                vectors.add(vector);
            }
        }
        return vectors;
    }

    public void stream(List<Message> messages,boolean think,StreamControl control,BiConsumer<String,String> output) {
        control.thread=Thread.currentThread();
        try {
            if (control.cancelled) return;
            HttpResponse<InputStream> response=http.send(build(settings.endpoint(),
                    Map.of("model",settings.model(),"messages",messages,"stream",true,"enable_thinking",think)),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body=response.body(); BufferedReader reader=new BufferedReader(new InputStreamReader(body,StandardCharsets.UTF_8))) {
                control.body=body;
                if (response.statusCode()!=200) throw failure();
                String line;
                while (!control.cancelled && (line=reader.readLine())!=null) {
                    if (!line.startsWith("data:")) continue;
                    String data=line.substring(5).strip();
                    if ("[DONE]".equals(data)) return;
                    JsonNode item;
                    try { item=json.readTree(data); } catch (IOException malformed) { continue; }
                    JsonNode choice=item.path("choices").path(0), delta=choice.path("delta");
                    String reasoning=delta.path("reasoning_content").asText("");
                    String text=delta.path("content").asText("");
                    if (think && !reasoning.isEmpty()) output.accept("thinking",reasoning);
                    if (!text.isEmpty()) output.accept("message",text);
                    String reason=choice.path("finish_reason").asText("");
                    if ("stop".equals(reason)) return;
                }
                if (!control.cancelled) throw failure();
            }
        } catch (IOException | InterruptedException exception) {
            if (!control.cancelled) throw failure();
        } finally {
            control.body=null; control.thread=null;
            Thread.interrupted();
        }
    }

    private JsonNode request(String endpoint,Object body) {
        try {
            HttpResponse<String> response=http.send(build(endpoint,body),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode()!=200) throw failure();
            return json.readTree(response.body());
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            throw failure();
        }
    }

    private HttpRequest build(String endpoint,Object body) throws IOException {
        if (!configured()) throw new ApiException(500,"AI 服务尚未配置");
        return HttpRequest.newBuilder(URI.create(endpoint)).timeout(Duration.ofSeconds(120))
                .header("Authorization","Bearer "+settings.apiKey()).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body),StandardCharsets.UTF_8)).build();
    }

    private static ApiException failure() { return new ApiException(500,"AI 服务调用失败"); }

    public static class StreamControl {
        private volatile boolean cancelled;
        private volatile InputStream body;
        private volatile Thread thread;
        public boolean cancelled() { return cancelled; }
        void attach() { thread=Thread.currentThread(); }
        void detach() { thread=null; Thread.interrupted(); }
        public void cancel() {
            cancelled=true;
            Thread active=thread;
            if (active!=null && active!=Thread.currentThread()) active.interrupt();
            InputStream current=body;
            if (current!=null) try { current.close(); } catch (IOException ignored) {}
        }
    }
}
