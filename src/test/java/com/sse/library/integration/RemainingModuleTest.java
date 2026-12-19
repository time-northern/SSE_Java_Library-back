package com.sse.library.integration;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sse.library.ai.*;
import com.sse.library.security.JwtService;
import com.sse.library.storage.OssStorage;
import com.sse.library.user.User;
import com.sse.library.user.UserRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "spring.datasource.url=jdbc:h2:mem:remaining_module;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa","spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.data.redis.host=127.0.0.1","spring.data.redis.port=1","spring.mail.host=127.0.0.1",
        "library.jwt.secret=fixture-only-for-isolated-module-tests-32-bytes",
        "library.dashscope.api-key="
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Sql({"/document-module-schema.sql","/remaining-module-schema.sql"})
class RemainingModuleTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired AiContentService aiContent;
    @LocalServerPort int port;
    @MockitoBean OssStorage storage;
    @MockitoBean StringRedisTemplate redis;
    @MockitoBean AiClient ai;
    @MockitoBean VectorStore vectors;
    @MockitoBean PdfText pdf;
    @MockitoBean VectorIndexService index;

    User alice,bob,admin;

    @BeforeEach
    void seed() {
        alice=users.create("Alice","fixture-hash","alice@example.test","avatars/alice.png");
        bob=users.create("Bob","fixture-hash","bob@example.test","");
        admin=users.create("Admin","fixture-hash","admin@example.test","");
        jdbc.update("UPDATE users SET role='admin' WHERE id=?",admin.id());
        admin=users.findById(admin.id()).orElseThrow();
        jdbc.update("INSERT INTO categories (id,name,is_course) VALUES (10,'Science',false)");
        jdbc.update("""
                INSERT INTO documents (id,category_id,uploader_id,type,name,status,read_counts,url)
                VALUES (100,10,?,'book','Book','open',12,'files/book.pdf'),
                       (101,10,?,'book','Pending','pending',0,'files/pending.pdf')
                """,alice.id(),alice.id());
        when(storage.readUrl(any())).thenAnswer(invocation -> {
            String key=invocation.getArgument(0); return key==null || key.isEmpty()?"": "https://storage.example.test/"+key;
        });
        when(ai.configured()).thenReturn(true);
        when(ai.chat(anyList())).thenReturn("测试回复");
        when(ai.embeddings(anyList())).thenAnswer(invocation -> ((List<?>)invocation.getArgument(0)).stream().map(t -> List.of(1f,2f)).toList());
        when(vectors.search(anyBoolean(),anyList(),anyInt())).thenReturn(List.of());
        when(pdf.extract(anyString())).thenReturn("测试 PDF 正文");
        doAnswer(invocation -> {
            BiConsumer<String,String> output=invocation.getArgument(3);
            output.accept("thinking","思考内容");
            output.accept("message","回答内容");
            return null;
        }).when(ai).stream(anyList(),anyBoolean(),any(),any());
    }

    @Test
    void postsLikesAndFavoritesPreserveCountsHistoryAndNotifications() throws Exception {
        BigInteger post=createPost(alice);
        mvc.perform(get("/api/getPosts").param("key","Title").param("order","hot").header("Authorization",bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].readCount").value(0));
        mvc.perform(get("/api/post/{id}",post).header("Authorization",bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.documentList.length()").value(1))
                .andExpect(jsonPath("$.data.documentList[0].category").value("10"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM view_histories WHERE source_type='post'",Integer.class)).isEqualTo(1);
        mvc.perform(post("/api/user/like").header("Authorization",bearer(bob)).param("postId",post.toString()).param("userId",bob.id().toString()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/user/like").header("Authorization",bearer(bob)).param("postId",post.toString()).param("userId",bob.id().toString()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/user/checkLike").header("Authorization",bearer(bob)).param("postId",post.toString()).param("userId",bob.id().toString()))
                .andExpect(jsonPath("$.data.isLiked").value(true));
        mvc.perform(delete("/api/user/like").header("Authorization",bearer(bob)).contentType("application/json")
                .content("{\"postId\":"+post+",\"userId\":"+bob.id()+"}"))
                .andExpect(status().isOk());
        String favorite="{\"sourceId\":100,\"userId\":"+bob.id()+",\"type\":\"document\"}";
        mvc.perform(post("/api/user/collect").header("Authorization",bearer(bob)).contentType("application/json").content(favorite))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].collections").value(1));
        mvc.perform(get("/api/user/checkFavorite").header("Authorization",bearer(bob)).param("userId",bob.id().toString()).param("sourceId","100"))
                .andExpect(jsonPath("$.data.judgement").value(true));
        jdbc.update("UPDATE documents SET status='closed' WHERE id=100");
        mvc.perform(delete("/api/user/collect").header("Authorization",bearer(bob)).contentType("application/json").content(favorite))
                .andExpect(status().isOk());
        jdbc.update("UPDATE documents SET status='open' WHERE id=100");
        mvc.perform(post("/api/user/collect").header("Authorization",bearer(bob)).contentType("application/json").content(favorite))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorites",Integer.class)).isEqualTo(1);
        String postFavorite="{\"sourceId\":"+post+",\"userId\":"+bob.id()+",\"type\":\"post\"}";
        mvc.perform(post("/api/user/collect").header("Authorization",bearer(bob)).contentType("application/json").content(postFavorite))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].collectCount").value(1));
        mvc.perform(get("/api/user/postList/{id}",bob.id()).header("Authorization",bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.collectPostList[0].postId").value(post.intValue()));
        mvc.perform(get("/api/getReminder").header("Authorization",bearer(alice)).param("userId",alice.id().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(4));
        BigInteger reminder=jdbc.queryForObject("SELECT MIN(id) FROM notifications",BigInteger.class);
        mvc.perform(post("/api/markRead").header("Authorization",bearer(bob)).contentType("application/json")
                .content("{\"reminderId\":"+reminder+"}")).andExpect(status().isNotFound());
        mvc.perform(post("/api/markRead").header("Authorization",bearer(alice)).contentType("application/json")
                .content("{\"reminderId\":"+reminder+"}")).andExpect(status().isOk());
        mvc.perform(get("/api/unreadMessage").header("Authorization",bearer(alice)).param("id",alice.id().toString()).param("Type","reminder"))
                .andExpect(jsonPath("$.data").value(3));
        mvc.perform(delete("/api/post").header("Authorization",bearer(bob)).param("postId",post.toString())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/post").header("Authorization",bearer(alice)).param("postId",post.toString())).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_documents WHERE deleted_at IS NULL",Integer.class)).isZero();
    }

    @Test
    void commentRoutesCheckOwnerParentAndPermissionsAndKeepCounters() throws Exception {
        BigInteger post=createPost(alice);
        String body=commentBody(bob,post,"post",null,"Hello");
        mvc.perform(post("/api/user/comments").header("Authorization",bearer(alice)).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        MvcResult created=mvc.perform(post("/api/user/comments").header("Authorization",bearer(bob)).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].commenter.username").value("Bob")).andReturn();
        BigInteger parent=json.readTree(created.getResponse().getContentAsString()).at("/data/0/commentId").bigIntegerValue();
        mvc.perform(post("/api/user/comments").header("Authorization",bearer(alice)).contentType("application/json")
                .content(commentBody(alice,BigInteger.valueOf(100),"document",parent,"Wrong"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/user/comments").header("Authorization",bearer(alice)).contentType("application/json")
                .content(commentBody(alice,post,"post",parent,"Reply"))).andExpect(status().isOk());
        mvc.perform(get("/api/comments/post/{id}",post).header("Authorization",bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get("/api/comments/document/100").header("Authorization",bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get("/api/comment/{id}",parent).header("Authorization",bearer(alice)))
                .andExpect(jsonPath("$.data.content").value("Hello"));
        mvc.perform(get("/api/user/{id}/comments",bob.id()).header("Authorization",bearer(alice)))
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get("/api/admin/comments").header("Authorization",bearer(bob))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/comments").header("Authorization",bearer(admin)))
                .andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(delete("/api/user/comment").header("Authorization",bearer(alice)).param("commentId",parent.toString()))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/user/comment").header("Authorization",bearer(bob)).param("commentId",parent.toString()))
                .andExpect(jsonPath("$.code").value(0));
        BigInteger reply=jdbc.queryForObject("SELECT id FROM comments WHERE deleted_at IS NULL",BigInteger.class);
        mvc.perform(delete("/api/admin/comment").header("Authorization",bearer(admin)).param("comment_id",reply.toString()))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(jdbc.queryForObject("SELECT comment_count FROM posts WHERE id=?",Integer.class,post)).isZero();
    }

    @Test
    void chatRoutesUseUnorderedSessionAndDeliverWebSocketMessage() throws Exception {
        String create="{\"myId\":"+alice.id()+",\"oppositeId\":"+bob.id()+"}";
        BigInteger session=readId(mvc.perform(post("/api/createChat").header("Authorization",bearer(alice))
                .contentType("application/json").content(create)).andExpect(status().isOk()).andReturn(),"/data/sessionId");
        mvc.perform(post("/api/createChat").header("Authorization",bearer(bob)).contentType("application/json")
                .content("{\"myId\":"+bob.id()+",\"oppositeId\":"+alice.id()+"}"))
                .andExpect(jsonPath("$.data.sessionId").value(session.intValue()));
        CompletableFuture<String> pushed=new CompletableFuture<>();
        CompletableFuture<Void> ready=new CompletableFuture<>();
        WebSocket socket=HttpClient.newHttpClient().newWebSocketBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(5))
                .buildAsync(URI.create("ws://127.0.0.1:"+port+"/api/ws?token="+jwt.issue(bob)),new WebSocket.Listener() {
                    final StringBuilder data=new StringBuilder();
                    @Override public CompletionStage<?> onText(WebSocket ws,CharSequence text,boolean last) {
                        data.append(text); if(last) pushed.complete(data.toString()); ws.request(1);
                        return CompletableFuture.completedFuture(null);
                    }
                    @Override public CompletionStage<?> onPong(WebSocket ws,java.nio.ByteBuffer payload) {
                        ready.complete(null);
                        ws.request(1);
                        return CompletableFuture.completedFuture(null);
                    }
                }).get(5,TimeUnit.SECONDS);
        try {
            socket.sendPing(java.nio.ByteBuffer.wrap(new byte[]{1})).get(5,TimeUnit.SECONDS);
            ready.get(5,TimeUnit.SECONDS);
            mvc.perform(post("/api/chat/message").header("Authorization",bearer(alice)).param("sessionId",session.toString())
                    .param("receiverId",admin.id().toString()).param("content","Wrong")).andExpect(status().isBadRequest());
            mvc.perform(post("/api/chat/message").header("Authorization",bearer(alice)).contentType("application/json")
                    .content("{\"sessionId\":"+session+",\"receiverId\":"+bob.id()+",\"content\":\"Hello\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.messageId").isString());
            assertThat(json.readTree(pushed.get(5,TimeUnit.SECONDS)).at("/data/content").asText()).isEqualTo("Hello");
            mvc.perform(get("/api/chat/sessions").header("Authorization",bearer(bob)).param("userId",bob.id().toString()))
                    .andExpect(jsonPath("$.data[0].unreadCount").value(1));
            mvc.perform(get("/api/chat/globalSearch").header("Authorization",bearer(bob)).param("searchKey","Hello"))
                    .andExpect(jsonPath("$.data[0].userId1").value(alice.id().intValue()));
            mvc.perform(post("/api/markSessionRead").header("Authorization",bearer(admin)).param("sessionId",session.toString()))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/chat/messages").header("Authorization",bearer(bob)).param("sessionId",session.toString()).param("userId",bob.id().toString()))
                    .andExpect(jsonPath("$.data[0].status").value("unread"));
            mvc.perform(post("/api/markSessionRead").header("Authorization",bearer(bob)).contentType("application/json")
                    .content("{\"sessionId\":"+session+"}")).andExpect(status().isOk());
            mvc.perform(get("/api/unreadMessage").header("Authorization",bearer(bob)).param("id",bob.id().toString()).param("Type","message"))
                    .andExpect(jsonPath("$.data").value(0));
        } finally { socket.abort(); }
    }

    @Test
    void aiSessionCrudStreamAndHistoryProtectOwnerAndPersistTerminalStatus() throws Exception {
        BigInteger sid=createSession(alice);
        mvc.perform(get("/api/ai/chat/sessions").header("Authorization",bearer(alice)).param("userId",alice.id().toString()))
                .andExpect(jsonPath("$.data[0].aiSessionName").value("新对话"));
        mvc.perform(put("/api/ai/chat/sessions").header("Authorization",bearer(alice)).contentType("application/json")
                .content("{\"userId\":"+alice.id()+",\"sessionId\":"+sid+",\"newTitle\":\"Topic\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/ai/chat/sessions/{sid}/messages",sid).header("Authorization",bearer(bob)).contentType("application/json")
                .content(question(bob))).andExpect(status().isUnauthorized());
        MvcResult stream=mvc.perform(post("/api/ai/chat/sessions/{sid}/messages",sid).header("Authorization",bearer(alice))
                .contentType("application/json").content(question(alice))).andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(stream)).andExpect(status().isOk()).andExpect(content().string(containsString("event:message")))
                .andExpect(content().string(containsString("event:end")));
        mvc.perform(get("/api/ai/chat/sessions/{sid}/messages",sid).header("Authorization",bearer(alice)))
                .andExpect(jsonPath("$.data.data.length()").value(2)).andExpect(jsonPath("$.data.data[1].state").value("success"));
        mvc.perform(post("/api/ai/chat/sessions/{sid}/stop",sid).header("Authorization",bearer(alice))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/ai/chat/sessions/{sid}",sid).header("Authorization",bearer(alice))
                .contentType("application/json").content("{\"userId\":"+alice.id()+"}")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_messages WHERE deleted_at IS NULL",Integer.class)).isZero();
    }

    @Test
    void aiStopCancelsOnlyOwnersRunningTaskAndPersistsPartialReply() throws Exception {
        CountDownLatch started=new CountDownLatch(1);
        doAnswer(invocation -> {
            AiClient.StreamControl control=invocation.getArgument(2);
            BiConsumer<String,String> output=invocation.getArgument(3);
            output.accept("message","partial");
            started.countDown();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while (!control.cancelled() && System.nanoTime()<deadline) {
                try { Thread.sleep(10); }
                catch (InterruptedException exception) { break; }
            }
            return null;
        }).when(ai).stream(anyList(),anyBoolean(),any(),any());
        BigInteger sid=createSession(alice);
        MvcResult stream=mvc.perform(post("/api/ai/chat/sessions/{sid}/messages",sid).header("Authorization",bearer(alice))
                .contentType("application/json").content(question(alice))).andExpect(request().asyncStarted()).andReturn();
        assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
        mvc.perform(post("/api/ai/chat/sessions/{sid}/stop",sid).header("Authorization",bearer(bob))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/chat/sessions/{sid}/stop",sid).header("Authorization",bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("interrupted"));
        mvc.perform(asyncDispatch(stream)).andExpect(status().isOk());
        mvc.perform(get("/api/ai/chat/sessions/{sid}/messages",sid).header("Authorization",bearer(alice)))
                .andExpect(jsonPath("$.data.data[1].content").value("partial")).andExpect(jsonPath("$.data.data[1].state").value("interrupted"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void summaryCacheStreamDemoAndRecommendationRespectContracts() throws Exception {
        ValueOperations<String,String> values=mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        AtomicReference<String> cached=new AtomicReference<>();
        doAnswer(invocation -> { cached.set(invocation.getArgument(1)); return null; })
                .when(values).set(eq("ai_summary:document:100"),anyString(),any(java.time.Duration.class));
        when(values.get("ai_summary:document:100")).thenAnswer(invocation -> cached.get());
        mvc.perform(post("/api/ai/document/100/summary").header("Authorization",bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.fromcache").value(false));
        mvc.perform(post("/api/ai/document/100/summary").header("Authorization",bearer(bob)))
                .andExpect(jsonPath("$.data.fromcache").value(true));
        mvc.perform(post("/api/ai/document/101/summary").header("Authorization",bearer(bob))).andExpect(status().isForbidden());
        BigInteger post=createPost(alice);
        mvc.perform(post("/api/ai/post/{id}/summary",post).header("Authorization",bearer(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.contentType").value("post"));
        MvcResult stream=mvc.perform(post("/api/document/100/summary/stream").header("Authorization",bearer(bob)))
                .andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(stream)).andExpect(content().string(containsString("event:end")));
        mvc.perform(get("/api/ai/chat/test-title")).andExpect(status().isOk()).andExpect(jsonPath("$.title").value("测试回复"));
        MvcResult demo=mvc.perform(get("/api/ai/chat/test")).andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(demo)).andExpect(content().string(containsString("event:message")));
        mvc.perform(get("/api/ai/{id}/book-recommendations",bob.id()).header("Authorization",bearer(bob)))
                .andExpect(jsonPath("$.data[0].infoBrief.documentId").value(100));
        jdbc.update("INSERT INTO view_histories (user_id,source_id,source_type) VALUES (?,100,'document')",bob.id());
        when(vectors.search(eq(true),anyList(),eq(10))).thenReturn(List.of(new VectorStore.Hit(BigInteger.valueOf(101),"hidden"),new VectorStore.Hit(BigInteger.valueOf(100),"book")));
        mvc.perform(get("/api/ai/{id}/book-recommendations",bob.id()).header("Authorization",bearer(bob)))
                .andExpect(jsonPath("$.data.length()").value(1));
    }

    @Test
    void videoLinkCannotSummarizeOrRetrieveAnotherDocumentsPdf() throws Exception {
        jdbc.update("""
                INSERT INTO documents (id,category_id,uploader_id,type,name,status,url)
                VALUES (102,10,?,'video','Redirect','open','https://storage.example.test/files/pending.pdf')
                """,bob.id());
        mvc.perform(post("/api/ai/document/102/summary").header("Authorization",bearer(bob)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/document/102/summary/stream").header("Authorization",bearer(bob)))
                .andExpect(status().isBadRequest());
        verify(pdf,never()).extract(anyString());
        when(vectors.search(eq(false),anyList(),eq(3))).thenReturn(List.of(
                new VectorStore.Hit(BigInteger.valueOf(102),"video reference"),
                new VectorStore.Hit(BigInteger.valueOf(101),"private PDF"),
                new VectorStore.Hit(BigInteger.valueOf(100),"public PDF")));
        assertThat(aiContent.enhance("Question")).contains("public PDF")
                .doesNotContain("private PDF","video reference");
    }

    private BigInteger createPost(User user) throws Exception {
        return readId(mvc.perform(post("/api/post").header("Authorization",bearer(user)).contentType("application/json")
                .content("{\"senderId\":"+user.id()+",\"title\":\"Title\",\"content\":\"Body\",\"documents\":[100,101]}"))
                .andExpect(status().isOk()).andReturn(),"/data/postId");
    }
    private BigInteger createSession(User user) throws Exception {
        return readId(mvc.perform(post("/api/ai/chat/sessions").header("Authorization",bearer(user)).contentType("application/json")
                .content("{\"userId\":"+user.id()+"}")).andExpect(status().isOk()).andReturn(),"/data/aiSessionId");
    }
    private String question(User user) { return "{\"userId\":"+user.id()+",\"question\":\"Question\",\"isThink\":true}"; }
    private String commentBody(User user,BigInteger source,String type,BigInteger parent,String text) {
        return "{\"parentId\":"+parent+",\"commenter\":{\"userId\":"+user.id()+",\"username\":\""+user.username()+"\"},"
                +"\"sourceData\":{\"sourceId\":"+source+",\"sourceType\":\""+type+"\"},\"content\":\""+text+"\"}";
    }
    private BigInteger readId(MvcResult result,String path) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).at(path).bigIntegerValue();
    }
    private String bearer(User user) { return "Bearer "+jwt.issue(user); }
}
