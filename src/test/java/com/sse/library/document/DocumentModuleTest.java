package com.sse.library.document;

import java.math.BigInteger;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import com.sse.library.common.ApiException;
import com.sse.library.history.ViewHistoryRepository;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.security.JwtService;
import com.sse.library.storage.OssStorage;
import com.sse.library.user.User;
import com.sse.library.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:document_module;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.mail.host=127.0.0.1",
        "library.jwt.secret=fixture-key-for-isolated-tests-only-32-bytes"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Sql("/document-module-schema.sql")
class DocumentModuleTest {
    @Autowired MockMvc mvc;
    @Autowired ViewHistoryRepository history;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired DocumentService documents;
    @MockitoBean OssStorage storage;
    @MockitoBean StringRedisTemplate redis;
    @MockitoBean com.sse.library.ai.VectorIndexService index;

    private User alice, bob, admin;

    @BeforeEach
    void seed() {
        alice = users.create("Alice", "fixture-hash", "alice@example.test", "avatars/a.png");
        bob = users.create("Bob", "fixture-hash", "bob@example.test", "");
        admin = users.create("Admin", "fixture-hash", "admin@example.test", "");
        admin = users.updateStatus(admin.id(), "active");
        jdbc.update("UPDATE users SET role='admin' WHERE id=?", admin.id());
        admin = users.findById(admin.id()).orElseThrow();

        jdbc.update("INSERT INTO categories (id,name,is_course,parent_id) VALUES (10,'Science',false,NULL),(11,'Physics',true,10),(12,'Optics',true,11),(13,'Orphan',false,99)");
        when(storage.readUrl(any())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return key == null || key.isEmpty() ? "" : "https://storage.example.test/" + key;
        });
        when(storage.uploadDocument(any(), anyString())).thenReturn("files/Physics/new.pdf");
        when(storage.uploadCover(any(), anyString())).thenReturn("covers/Physics/new.png");
    }

    @Test
    void categoryTreeSearchAndCountsIncludeAllDescendantsButOnlyOpenDocuments() throws Exception {
        seedDocument(100, 10, "Physics book", "open", 3);
        seedDocument(101, 11, "Mechanics", "open", 7);
        seedDocument(102, 12, "Lens", "open", 11);
        seedDocument(103, 12, "Closed", "closed", 100);
        mvc.perform(get("/api/category")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/category").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].fileCounts").value(3))
                .andExpect(jsonPath("$.data[0].readCounts").value(21))
                .andExpect(jsonPath("$.data[0].isCourse").value(false))
                .andExpect(jsonPath("$.data[0].children[0].children[0].id").value(12))
                .andExpect(jsonPath("$.data[0].children[0].children[0].children").doesNotExist())
                .andExpect(jsonPath("$.data[1].id").value(13));
        mvc.perform(get("/api/category/11").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fileCounts").value(2));
        mvc.perform(get("/api/searchcat").param("name","Physics").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(11))
                .andExpect(jsonPath("$.data[0].children").doesNotExist());
        mvc.perform(get("/api/searchcat").param("name","Lens").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(10));
        mvc.perform(get("/api/searchcat").param("name","unmatched").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void categoryMutationsPreserveFormContractAndRejectCyclesAndDuplicateNames() throws Exception {
        mvc.perform(post("/api/category").header("Authorization", bearer(alice)).contentType("application/json")
                .content("{\"name\":\"New\",\"isCourse\":false,\"parentCatId\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.success").value(true));
        assertThat(jdbc.queryForObject("SELECT parent_id FROM categories WHERE name='New'", BigInteger.class)).isNull();
        mvc.perform(post("/api/category").header("Authorization", bearer(alice)).contentType("application/json")
                .content("{\"name\":\"New\",\"isCourse\":true}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/api/category").header("Authorization", bearer(alice)).contentType("application/json")
                .content("{\"name\":\"Incomplete\"}")).andExpect(status().isBadRequest());
        mvc.perform(put("/api/category").header("Authorization", bearer(alice)).param("id","10").param("parentId","12"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/category").header("Authorization", bearer(alice)).param("id","11").param("parentId","0")
                .param("isCourse","1").param("description","New description"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.isCourse").value("true"))
                .andExpect(jsonPath("$.data.parentId").value(0));
        mvc.perform(delete("/api/category").header("Authorization", bearer(alice)).param("name","New"))
                .andExpect(status().isOk());
        verify(redis, atLeast(3)).delete("hot_categories_zset");
    }

    @Test
    @SuppressWarnings("unchecked")
    void hotCategoriesUseRedisRankingAndDegradeOnCacheFailure() throws Exception {
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.hasKey("hot_categories_zset")).thenReturn(false);
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.reverseRange("hot_categories_zset",0,0)).thenReturn(
                Set.of("{\"categoryId\":11,\"name\":\"Physics\",\"isCourse\":true,\"readCounts\":30}"));
        mvc.perform(get("/api/user/hotCategories").param("count","1").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].id").value(11));
        verify(redis).execute(any(org.springframework.data.redis.core.script.RedisScript.class), eq(List.of("hot_categories_zset")), any(Object[].class));
        when(redis.hasKey("hot_categories_zset")).thenThrow(new IllegalStateException("fixture"));
        mvc.perform(get("/api/user/hotCategories").param("count","invalid").header("Authorization", bearer(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void uploadBindsMultipartTagsAndRejectsImpersonationAndEmptyFiles() throws Exception {
        mvc.perform(multipart("/api/user/document").file(file()).header("Authorization", bearer(alice))
                .param("categoryId","11").param("type","book").param("name","New").param("uploaderId",bob.id().toString()))
                .andExpect(status().isUnauthorized());
        mvc.perform(multipart("/api/user/document").file(new MockMultipartFile("file",new byte[0]))
                .header("Authorization", bearer(alice)).param("categoryId","11").param("type","book")
                .param("name","New").param("uploaderId",alice.id().toString())).andExpect(status().isBadRequest());
        verify(storage, never()).uploadDocument(any(),anyString());
        mvc.perform(multipart("/api/user/document").file(file()).header("Authorization", bearer(alice))
                .param("categoryId","11").param("type","book").param("name","New")
                .param("uploaderId",alice.id().toString()).param("tags[]","science","lens","lens"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.documentId").isNumber());
        assertThat(jdbc.queryForObject("SELECT status FROM documents WHERE name='New'",String.class)).isEqualTo("pending");
        assertThat(jdbc.queryForObject("SELECT author FROM documents WHERE name='New'",String.class)).isEqualTo("佚名");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document_tag",Integer.class)).isEqualTo(2);
        mvc.perform(post("/api/user/document").header("Authorization", bearer(alice)).param("categoryId","11")
                .param("type","video").param("name","Video").param("uploaderId",alice.id().toString())
                .param("videoURL","https://video.example.test/watch")).andExpect(status().isOk());
    }

    @Test
    void documentsRespectOwnershipStatusAndTagReplacement() throws Exception {
        seedDocument(100,11,"Physics","open",3);
        mvc.perform(put("/api/document").header("Authorization", bearer(bob)).param("documentId","100").param("name","Hijacked"))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/document").header("Authorization", bearer(alice)).param("documentId","100").param("tags","bad"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/document").header("Authorization", bearer(alice)).param("documentId","100")
                .param("name","Updated").param("tags","[\"physics\",\"optics\"]")).andExpect(status().isOk());
        mvc.perform(put("/api/document").header("Authorization", bearer(admin)).param("documentId","100")
                .param("tags","[\"physics\"]")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document_tag WHERE deleted_at IS NULL",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM documents WHERE id=100",String.class)).isEqualTo("open");
        mvc.perform(multipart(HttpMethod.PUT,"/api/document").file(file()).header("Authorization", bearer(alice))
                .param("documentId","100").param("tags","[]")).andExpect(status().isOk());
        verify(storage).uploadDocument(any(),eq("Physics"));
        verify(storage).deleteDocumentQuietly("files/old.pdf");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document_tag WHERE deleted_at IS NULL",Integer.class)).isZero();
        mvc.perform(get("/api/document/100").header("Authorization", bearer(bob))).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/document/status").header("Authorization", bearer(bob)).contentType("application/json")
                .content("{\"documentId\":100,\"status\":\"open\"}")).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/document/status").header("Authorization", bearer(admin)).contentType("application/json")
                .content("{\"documentId\":100,\"status\":\"open\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/admin/docList").header("Authorization", bearer(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].infoBrief.status").value("open"));
        mvc.perform(delete("/api/user/withdrawUpload").header("Authorization", bearer(bob))
                .param("documentId","100").param("userId",bob.id().toString())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/user/withdrawUpload").header("Authorization", bearer(alice))
                .param("documentId","100").param("userId",alice.id().toString())).andExpect(status().isOk());
        mvc.perform(get("/api/user/document").header("Authorization", bearer(alice)).param("userId",alice.id().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].status").value("withdrawn"));
    }

    @Test
    void documentSearchAndListKeepFilterDepthAndEmptyShapes() throws Exception {
        seedDocument(100,10,"Science","open",3);
        seedDocument(101,11,"Physics","open",7);
        seedDocument(102,12,"Optics","open",11);
        seedDocument(103,11,"Closed","closed",100);
        mvc.perform(put("/api/document").header("Authorization", bearer(alice)).param("documentId","101")
                .param("tags","[\"light\",\"lighting\"]")).andExpect(status().isOk());
        mvc.perform(get("/api/searchdoc").header("Authorization", bearer(alice)).param("key","light").param("typeOfKey","tag")
                .param("categoryId","11").param("year","2025").param("type","null"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].tags.length()").value(2));
        mvc.perform(get("/api/documents").header("Authorization", bearer(alice)).param("is_suggest","true").param("categoryId","10"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get("/api/documents").header("Authorization", bearer(alice)).param("is_suggest","true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].infoBrief.documentId").value(102));
        mvc.perform(get("/api/searchdoc").header("Authorization", bearer(alice)).param("key","unmatched"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get("/api/documents").header("Authorization", bearer(alice)).param("categoryId","999"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void repeatedAndConcurrentVisitsIncrementReadsAndReactivateOneHistoryRow() throws Exception {
        seedDocument(100,11,"Physics","open",3);
        jdbc.update("INSERT INTO view_histories (user_id,source_id,source_type,deleted_at) VALUES (?,100,'document',CURRENT_TIMESTAMP)", bob.id());
        jdbc.update("INSERT INTO posts (id,sender_id,title,content) VALUES (200,?,'Related','Text')", alice.id());
        jdbc.update("INSERT INTO post_documents (post_id,document_id) VALUES (200,100)");
        when(storage.downloadUrl("files/old.pdf")).thenReturn("https://storage.example.test/files/old.pdf?attachment=fixture");
        mvc.perform(get("/api/document/100").header("Authorization", bearer(bob))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.infoBrief.readCounts").value(4))
                .andExpect(jsonPath("$.data.URL").value("https://storage.example.test/files/old.pdf"))
                .andExpect(jsonPath("$.data.downloadURL").value("https://storage.example.test/files/old.pdf?attachment=fixture"))
                .andExpect(jsonPath("$.data.postList[0].postId").value(200));
        var pool = Executors.newFixedThreadPool(4);
        try {
            Callable<DocumentViews.Detail> visit = () -> documents.visit(
                    new AuthenticatedUser(bob.id(), bob.username(), bob.role()), BigInteger.valueOf(100));
            for (var future : pool.invokeAll(List.of(visit, visit, visit, visit))) {
                assertThat(future.get()).isNotNull();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT read_counts FROM documents WHERE id=100",Integer.class)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM view_histories WHERE source_id=100 AND deleted_at IS NULL",Integer.class)).isEqualTo(1);
        mvc.perform(get("/api/user/{id}",bob.id()).header("Authorization", bearer(bob))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.historyList[0].documentId").value(100));
    }

    @Test
    void concurrentFirstVisitsUseOneHistoryRowWithoutAUniqueIndex() throws Exception {
        seedDocument(100,11,"Physics","open",0);
        var pool = Executors.newFixedThreadPool(4);
        try {
            Callable<Void> visit = () -> {
                history.record(bob.id(), BigInteger.valueOf(100), "document");
                return null;
            };
            for (var future : pool.invokeAll(List.of(visit, visit, visit, visit))) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM view_histories WHERE source_id=100",Integer.class))
                .isEqualTo(1);
    }

    @Test
    void uploadFailureCleansNewObjectAndDoesNotWriteDocument() throws Exception {
        when(storage.uploadCover(any(),anyString())).thenThrow(new ApiException(500,"fixture failure"));
        mvc.perform(multipart("/api/user/document").file(file())
                .file(new MockMultipartFile("cover","c.png","image/png",new byte[]{1}))
                .header("Authorization", bearer(alice)).param("categoryId","11").param("type","book")
                .param("name","New").param("uploaderId",alice.id().toString())).andExpect(status().isInternalServerError());
        verify(storage).deleteDocumentQuietly("files/Physics/new.pdf");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM documents",Integer.class)).isZero();
    }

    @Test
    void transactionFailureRollsBackDocumentAndTagsAndCleansUploadedFile() throws Exception {
        jdbc.execute("ALTER TABLE document_tag ADD CONSTRAINT fixture_failure CHECK (tag_id < 0)");
        mvc.perform(multipart("/api/user/document").file(file()).header("Authorization", bearer(alice))
                .param("categoryId","11").param("type","book").param("name","New")
                .param("uploaderId",alice.id().toString()).param("tags","science"))
                .andExpect(status().isInternalServerError());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM documents",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tags",Integer.class)).isZero();
        verify(storage).deleteDocumentQuietly("files/Physics/new.pdf");
    }

    @Test
    void enforcesExactMainFileSizeLimitOnUploadAndReplacement() {
        var principal = new AuthenticatedUser(alice.id(), alice.username(), alice.role());
        MultipartFile file = mock(MultipartFile.class);
        long limit = 160L * 1024 * 1024;
        when(file.getSize()).thenReturn(limit);
        var fields = new DocumentService.Fields(BigInteger.valueOf(11), "book", "Large", null,
                null, null, null, null, file, null, null);
        BigInteger id = documents.upload(principal, alice.id(), fields);
        when(file.getSize()).thenReturn(limit + 1);
        assertThatThrownBy(() -> documents.upload(principal, alice.id(), fields))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> documents.modify(principal, id, fields))
                .isInstanceOf(ApiException.class);
        verify(storage, times(1)).uploadDocument(any(),eq("Physics"));
    }

    private MockMultipartFile file() {
        return new MockMultipartFile("file","a.pdf","application/pdf",new byte[]{1});
    }

    private void seedDocument(int id, int category, String name, String status, int reads) {
        jdbc.update("""
                INSERT INTO documents (id,category_id,uploader_id,type,name,status,read_counts,url,create_year)
                VALUES (?,?,?,'book',?,?,?,'files/old.pdf','2025')
                """, id,category,alice.id(),name,status,reads);
    }

    private String bearer(User user) {
        return "Bearer " + jwt.issue(user);
    }
}
