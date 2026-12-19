package com.sse.library.user;


import com.sse.library.security.JwtService;
import com.sse.library.storage.OssStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:user_module;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.port=1",
        "spring.mail.host=127.0.0.1",
        "spring.mail.port=1",
        "library.jwt.secret=fixture-key-for-testing-only-with-more-than-32-bytes"
})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Sql("/user-module-schema.sql")
class UserModuleTest {

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private JwtService jwt;
    @Autowired private ObjectMapper json;
    @MockitoBean private VerificationCodeService codes;
    @MockitoBean private OssStorage storage;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    private User alice;
    private User bob;
    private User admin;
    private User disabled;

    @BeforeEach
    void seed() {
        alice = user("Alice", "alice@example.test", "user", "active", "avatars/alice.png");
        bob = user("Bob", "bob@example.test", "user", "active", "");
        admin = user("Admin", "admin@example.test", "admin", "active", "");
        disabled = user("Disabled", "disabled@example.test", "user", "disabled", "");

        when(storage.readUrl(any())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return key == null || key.isEmpty() ? "" : "https://storage.example.test/" + key;
        });
        when(storage.uploadAvatar(any())).thenReturn("avatars/new.png");
    }

    @Test
    void sendsVerificationOnlyForEligibleEmailAndPurpose() throws Exception {
        mvc.perform(post("/api/VCode").contentType("application/json")
                        .content("""
                                {"email":"fresh@example.test","usage":"register"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.success").value(true));
        verify(codes).send("fresh@example.test", "register");

        mvc.perform(post("/api/VCode").contentType("application/json")
                        .content("""
                                {"email":"alice@example.test","usage":"register"}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("邮箱已被注册"));

        mvc.perform(post("/api/VCode").contentType("application/json")
                        .content("""
                                {"email":"alice@example.test","usage":"reset-password"}
                                """))
                .andExpect(status().isOk());
        verify(codes).send("alice@example.test", "reset-password");

        mvc.perform(post("/api/VCode").contentType("application/json")
                        .content("""
                                {"email":"missing@example.test","usage":"reset-password"}
                                """))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/VCode").contentType("application/json")
                        .content("""
                                {"email":"fresh@example.test","usage":"unknown"}
                                """))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/VCode").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void registersWithBcryptAndLogsInUsingTheOriginalContract() throws Exception {
        MockMultipartFile image = new MockMultipartFile("userAvatar", "avatar.png", "image/png", new byte[]{1, 2});
        when(codes.consume("fresh@example.test", "register", "827461")).thenReturn(true);

        mvc.perform(multipart("/api/register").file(image)
                        .param("email", "fresh@example.test").param("username", "Fresh")
                        .param("password", "secret123").param("Code", "000000"))
                .andExpect(status().isBadRequest());
        verify(storage, never()).uploadAvatar(any());

        mvc.perform(multipart("/api/register").file(image)
                        .param("email", "fresh@example.test").param("username", "Fresh")
                        .param("password", "secret123").param("Code", "827461"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").isNumber())
                .andExpect(jsonPath("$.data.userAvatar").value("https://storage.example.test/avatars/new.png"))
                .andExpect(jsonPath("$.data.role").value("user"))
                .andExpect(jsonPath("$.data.status").value("active"))
                .andExpect(jsonPath("$.data.password").doesNotExist());

        User created = users.findByEmail("fresh@example.test").orElseThrow();
        assertThat(created.avatar()).isEqualTo("avatars/new.png");
        assertThat(created.password()).startsWith("$2a$");
        assertThat(passwordEncoder.matches("secret123", created.password())).isTrue();

        var response = mvc.perform(post("/api/login").contentType("application/json").content("""
                        {"email":"fresh@example.test","password":"secret123"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.userId").value(created.id().intValueExact()))
                .andExpect(jsonPath("$.data.user.userAvatar").value("https://storage.example.test/avatars/new.png"))
                .andExpect(jsonPath("$.data.user.password").doesNotExist())
                .andReturn().getResponse();
        var token = json.readTree(response.getContentAsString()).at("/data/token").asText();
        assertThat(jwt.verify(token)).isEqualTo(created.id());

        mvc.perform(post("/api/login").contentType("application/json").content("""
                        {"email":"fresh@example.test","password":"invalid"}
                        """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("密码错误"));

        mvc.perform(post("/api/login").contentType("application/json").content("""
                        {"email":"disabled@example.test","password":"secret123"}
                        """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void passwordResetValidatesCodeAndCannotCreateMissingUser() throws Exception {
        when(codes.consume("alice@example.test", "reset-password", "827461")).thenReturn(true);

        mvc.perform(put("/api/Password").contentType("application/json").content("""
                        {"email":"alice@example.test","newPassword":"newpass123","Code":"000000"}
                        """))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/Password").contentType("application/json").content("""
                        {"email":"alice@example.test","newPassword":"newpass123","Code":"827461"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.success").value(true));
        assertThat(passwordEncoder.matches("newpass123", users.findById(alice.id()).orElseThrow().password())).isTrue();
        mvc.perform(post("/api/login").contentType("application/json").content("""
                        {"email":"alice@example.test","password":"secret123"}
                        """))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/Password").contentType("application/json").content("""
                        {"email":"disabled@example.test","newPassword":"newpass123","Code":"827461"}
                        """))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/Password").contentType("application/json").content("""
                        {"email":"missing@example.test","newPassword":"newpass123","Code":"827461"}
                        """))
                .andExpect(status().isNotFound());
        assertThat(users.listAll()).hasSize(4);
    }

    @Test
    void protectsAdminRoutesAndRechecksCurrentAccountPermissions() throws Exception {
        mvc.perform(get("/api/admin/usersList")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/usersList").header("Authorization", "Basic invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Token格式错误"));
        mvc.perform(get("/api/admin/usersList").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/usersList").header("Authorization", bearer(alice)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/usersList").header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4));

        String oldToken = bearer(alice);
        mvc.perform(put("/api/admin/user").header("Authorization", bearer(admin))
                        .param("userId", alice.id().toString()).param("status", "unknown"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/user").header("Authorization", bearer(admin))
                        .param("userId", alice.id().toString()).param("status", "disabled"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("disabled"));
        mvc.perform(get("/api/user").header("Authorization", oldToken))
                .andExpect(status().isUnauthorized());

        mvc.perform(put("/api/admin/user").header("Authorization", bearer(admin))
                        .param("userId", alice.id().toString()).param("status", "active"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/user").header("Authorization", oldToken))
                .andExpect(status().isOk());
    }

    @Test
    void homepageReadsOwnCollectionsAndHistoryAndOmitsPasswordHash() throws Exception {
        jdbc.update("INSERT INTO categories (id,name) VALUES (1,'Science')");
        jdbc.update("INSERT INTO documents (id,name,type,category_id,status,cover) VALUES (10,'Book A','book',1,'open','covers/a.png')");
        jdbc.update("INSERT INTO documents (id,name,type,category_id,status) VALUES (11,'Book B','book',1,'open')");
        jdbc.update("INSERT INTO favorites (id,user_id,source_id,source_type) VALUES (1,?,10,'document')", alice.id());
        jdbc.update("INSERT INTO favorites (id,user_id,source_id,source_type) VALUES (2,?,11,'document')", bob.id());
        jdbc.update("INSERT INTO view_histories (id,user_id,source_id,source_type,updated_at) VALUES (1,?,10,'document','2026-01-01 12:00:00')", alice.id());
        jdbc.update("INSERT INTO view_histories (id,user_id,source_id,source_type,updated_at) VALUES (2,?,11,'document','2026-01-02 12:00:00')", alice.id());
        jdbc.update("INSERT INTO view_histories (id,user_id,source_id,source_type,deleted_at) VALUES (3,?,11,'document',CURRENT_TIMESTAMP)", alice.id());

        mvc.perform(get("/api/user/{id}", alice.id()).header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userBrief.username").value("Alice"))
                .andExpect(jsonPath("$.data.password").isEmpty())
                .andExpect(jsonPath("$.data.collectionList.length()").value(1))
                .andExpect(jsonPath("$.data.collectionList[0].category").value("Science"))
                .andExpect(jsonPath("$.data.collectionList[0].cover").value("https://storage.example.test/covers/a.png"))
                .andExpect(jsonPath("$.data.historyList.length()").value(2))
                .andExpect(jsonPath("$.data.historyList[0].documentId").value(11));
        mvc.perform(get("/api/user/{id}", bob.id()).header("Authorization", bearer(alice)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void updatesOnlyOwnProfileAndSearchesActiveAccounts() throws Exception {
        mvc.perform(put("/api/user/{id}", bob.id()).header("Authorization", bearer(alice))
                        .param("userName", "Changed"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/user/{id}", alice.id()).header("Authorization", bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("没有需要更新的信息"));
        mvc.perform(put("/api/user/{id}", alice.id()).header("Authorization", bearer(alice))
                        .param("userName", "Bob"))
                .andExpect(status().isUnprocessableEntity());

        MockMultipartFile avatar = new MockMultipartFile("userAvatar", "new.png", "image/png", new byte[]{3});
        mvc.perform(multipart(HttpMethod.PUT, "/api/user/{id}", alice.id()).file(avatar)
                        .header("Authorization", bearer(alice)).param("userName", "AliceNew"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userAvatar").value("https://storage.example.test/avatars/new.png"));
        assertThat(users.findById(alice.id()).orElseThrow().username()).isEqualTo("AliceNew");
        verify(storage).deleteAvatarQuietly("avatars/alice.png");

        mvc.perform(get("/api/user").header("Authorization", bearer(alice)).param("username", "Alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].username").value("AliceNew"));
        mvc.perform(get("/api/user").header("Authorization", bearer(alice))
                        .param("userId", disabled.id().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        mvc.perform(options("/api/login").header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    private User user(String username, String email, String role, String status, String avatar) {
        User user = users.create(username, passwordEncoder.encode("secret123"), email, avatar);
        jdbc.update("UPDATE users SET role = ?, status = ? WHERE id = ?", role, status, user.id());
        return users.findById(user.id()).orElseThrow();
    }

    private String bearer(User user) {
        return "Bearer " + jwt.issue(user);
    }
}
