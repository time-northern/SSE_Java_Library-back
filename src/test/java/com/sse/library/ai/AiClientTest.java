package com.sse.library.ai;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sse.library.config.LibraryProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AiClientTest {
    @Test
    void sendsDashscopeJsonAndParsesStreamingEventsAndEmbeddingBatches() throws Exception {
        ObjectMapper json=new ObjectMapper();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicReference<String> posted=new AtomicReference<>();
        List<Integer> batches=new CopyOnWriteArrayList<>();
        server.createContext("/chat",exchange -> {
            String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            posted.set(body);
            boolean stream=json.readTree(body).path("stream").asBoolean();
            String result=stream
                    ? "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"reason\"}}]}\n\n"
                      +"data: invalid-json\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"answer\"}}]}\n\ndata: [DONE]\n\n"
                    : "{\"choices\":[{\"message\":{\"content\":\"title\"}}]}";
            byte[] bytes=result.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);
            try(var output=exchange.getResponseBody()) { output.write(bytes); }
        });
        server.createContext("/embed",exchange -> {
            var body=json.readTree(exchange.getRequestBody());
            int count=body.path("input").path("contents").size();
            batches.add(count);
            byte[] bytes=json.writeValueAsBytes(Map.of("output",Map.of("embeddings",
                    Collections.nCopies(count,Map.of("embedding",List.of(0.5,1.0))))));
            exchange.sendResponseHeaders(200,bytes.length);
            try(var output=exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            String root="http://127.0.0.1:"+server.getAddress().getPort();
            var properties=new LibraryProperties(null,new LibraryProperties.Milvus("","fixture-knowledge","fixture-books",2),
                    new LibraryProperties.Dashscope("fixture-key","fixture-model",root+"/chat","fixture-embedding",root+"/embed"),null,null);
            AiClient client=new AiClient(properties,json);
            var messages=List.of(new AiClient.Message("user","Question"));
            assertThat(client.chat(messages)).isEqualTo("title");
            assertThat(json.readTree(posted.get()).at("/messages/0/content").asText()).isEqualTo("Question");
            List<String> events=new ArrayList<>();
            client.stream(messages,true,new AiClient.StreamControl(),(event,text) -> events.add(event+":"+text));
            assertThat(events).containsExactly("thinking:reason","message:answer");
            assertThat(json.readTree(posted.get()).path("enable_thinking").asBoolean()).isTrue();
            assertThat(client.embeddings(Collections.nCopies(21,"text"))).hasSize(21);
            assertThat(batches).containsExactly(20,1);
        } finally { server.stop(0); }
    }
}
