package com.sse.library.document;

import java.math.BigInteger;
import java.util.*;

import com.sse.library.category.CategoryRepository;
import com.sse.library.common.ApiException;
import com.sse.library.history.ViewHistoryRepository;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.storage.OssStorage;
import com.sse.library.user.User;
import com.sse.library.user.UserRepository;
import com.sse.library.user.UserViews;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
@Profile("!bootstrap")
public class DocumentService {
    private static final long MAX_FILE_SIZE = 160L * 1024 * 1024;
    private static final Set<String> TYPES = Set.of("book", "file", "video");
    private static final Set<String> STATUSES = Set.of("pending", "open", "closed", "withdrawn");
    private final DocumentRepository documents;
    private final CategoryRepository categories;
    private final UserRepository users;
    private final ViewHistoryRepository history;
    private final OssStorage storage;
    private final TransactionTemplate transactions;

    public DocumentService(DocumentRepository documents, CategoryRepository categories, UserRepository users,
                           ViewHistoryRepository history, OssStorage storage, TransactionTemplate transactions) {
        this.documents = documents;
        this.categories = categories;
        this.users = users;
        this.history = history;
        this.storage = storage;
        this.transactions = transactions;
    }

    public record Fields(BigInteger categoryId, String type, String name, String isbn, String author,
                         String introduction, String createYear, String videoURL,
                         MultipartFile file, MultipartFile cover, List<String> tags) {}

    public BigInteger upload(AuthenticatedUser principal, BigInteger uploaderId, Fields fields) {
        requireSelf(principal, uploaderId);
        requireUploader(uploaderId);
        var category = categories.require(fields.categoryId());
        validate(fields);
        if (fields.type() == null || fields.name() == null || fields.name().isEmpty()) {
            throw new ApiException(400, "文档名称和类型不能为空");
        }
        requireSource(fields.type(), fields.file(), fields.videoURL());
        UploadedObjects objects = new UploadedObjects();
        try {
            String url = fields.file() == null ? text(fields.videoURL()) : objects.newFile(fields.file(), category.name());
            String cover = fields.cover() == null ? "" : objects.newCover(fields.cover(), category.name());
            Document d = new Document(null, fields.type(), fields.name(), text(fields.isbn()),
                    fields.author() == null ? "佚名" : fields.author(), uploaderId, category.id(), cover,
                    text(fields.introduction()), text(fields.createYear()), "pending", 0, 0, url, null);
            return transactions.execute(status -> {
                BigInteger id = documents.create(d);
                if (fields.tags() != null) {
                    documents.replaceTags(id, fields.tags());
                }
                return id;
            });
        } catch (RuntimeException exception) {
            objects.rollback();
            throw exception;
        }
    }

    public void modify(AuthenticatedUser principal, BigInteger id, Fields fields) {
        validate(fields);
        UploadedObjects objects = new UploadedObjects();
        try {
            transactions.executeWithoutResult(status -> {
                Document old = documents.require(id, true);
                if (!canManage(principal, old)) {
                    throw new ApiException(403, "无权修改该文档");
                }
                requireUploader(old.uploaderId());
                var category = categories.require(fields.categoryId() == null ? old.categoryId() : fields.categoryId());
                String type = provided(fields.type(), old.type());
                boolean replace = fields.file() != null || fields.videoURL() != null;
                if (replace) {
                    requireSource(type, fields.file(), fields.videoURL());
                } else if (!type.equals(old.type()) && ("video".equals(type) || "video".equals(old.type()))) {
                    throw new ApiException(400, "更换文档类型时需要提供相应的文件或视频链接");
                }
                String url = old.url();
                String cover = old.cover();
                if (fields.cover() != null) {
                    cover = objects.newCover(fields.cover(), category.name());
                    objects.oldCover = old.cover();
                }
                if (replace) {
                    url = fields.videoURL() != null && "video".equals(type) ? fields.videoURL()
                            : objects.newFile(fields.file(), category.name());
                    if (!"video".equals(old.type())) {
                        objects.oldFile = old.url();
                    }
                }
                Document updated = new Document(id, type, provided(fields.name(), old.name()),
                        provided(fields.isbn(), old.bookISBN()), provided(fields.author(), old.author()),
                        old.uploaderId(), category.id(), cover, provided(fields.introduction(), old.introduction()),
                        provided(fields.createYear(), old.createYear()), replace ? "pending" : old.status(),
                        old.readCounts(), old.collections(), url, old.createdAt());
                documents.update(updated);
                if (fields.tags() != null) {
                    documents.replaceTags(id, fields.tags());
                }
            });
        } catch (RuntimeException exception) {
            objects.rollback();
            throw exception;
        }
        objects.cleanupOld();
    }

    @Transactional
    public void withdraw(AuthenticatedUser principal, BigInteger userId, BigInteger id) {
        requireSelf(principal, userId);
        Document d = documents.require(id, true);
        if (!d.uploaderId().equals(userId)) {
            throw new ApiException(403, "不允许撤回其他人的文档");
        }
        categories.require(d.categoryId());
        documents.status(id, "withdrawn");
    }

    @Transactional
    public void changeStatus(BigInteger id, String status) {
        documents.require(id, true);
        if (status != null) {
            if (!STATUSES.contains(status)) {
                throw new ApiException(400, "文档状态无效");
            }
            documents.status(id, status);
        }
    }

    @Transactional
    public DocumentViews.Detail visit(AuthenticatedUser principal, BigInteger id) {
        Document d = documents.require(id, true);
        if (!"open".equals(d.status()) && !canManage(principal, d)) {
            throw new ApiException(403, "文档不允许查看");
        }
        documents.incrementReads(id);
        history.record(principal.userId(), id, "document");
        return detail(documents.require(id, false));
    }

    public List<UserViews.DocumentBrief> uploaded(AuthenticatedUser principal, BigInteger userId) {
        requireSelf(principal, userId);
        List<UserViews.DocumentBrief> result = new ArrayList<>();
        for (Document d : documents.uploaded(userId)) {
            try {
                result.add(brief(d));
            } catch (ApiException exception) {
                if (exception.status() != 404) {
                    throw exception;
                }
            }
        }
        return result.isEmpty() ? null : result;
    }

    public List<DocumentViews.Detail> all() {
        List<DocumentViews.Detail> result = details(documents.all(), true);
        return result.isEmpty() ? null : result;
    }

    public List<DocumentViews.Detail> list(boolean suggest, BigInteger categoryId) {
        return details(documents.list(suggest, categoryId), true);
    }

    /** Read recommended books without recording a visit or exposing non-public documents. */
    public List<DocumentViews.Detail> openBooks(List<BigInteger> ids) {
        List<DocumentViews.Detail> result = new ArrayList<>();
        for (BigInteger id : new LinkedHashSet<>(ids)) {
            try {
                Document document = documents.require(id, false);
                if ("book".equals(document.type()) && "open".equals(document.status())) {
                    result.add(detail(document));
                }
            } catch (ApiException | DataAccessException ignored) {
                // Skip stale or unrenderable vector-search hits.
            }
        }
        return result;
    }

    public List<DocumentViews.Detail> search(BigInteger categoryId, String key, String typeOfKey, String type, String year) {
        if (categoryId != null) {
            categories.require(categoryId);
        }
        List<DocumentViews.Detail> result = details(documents.search(categoryId, key, typeOfKey, type, year), false);
        return result.isEmpty() ? null : result;
    }

    private List<DocumentViews.Detail> details(List<Document> rows, boolean skipInvalid) {
        List<DocumentViews.Detail> result = new ArrayList<>();
        for (Document d : rows) {
            try {
                result.add(detail(d));
            } catch (ApiException | DataAccessException exception) {
                if (!skipInvalid) {
                    throw new ApiException(500, "数据库错误");
                }
            }
        }
        return result;
    }

    private DocumentViews.Detail detail(Document d) {
        User uploader = users.findById(d.uploaderId()).filter(User::active)
                .orElseThrow(() -> new ApiException(500, "数据库错误"));
        UserViews.DocumentBrief brief;
        try {
            brief = brief(d);
        } catch (ApiException exception) {
            throw new ApiException(500, "数据库错误");
        }
        List<DocumentViews.PostBrief> posts;
        try {
            posts = documents.posts(d.id());
        } catch (DataAccessException exception) {
            posts = List.of();
        }
        return new DocumentViews.Detail(brief, d.bookISBN(), d.author(),
                UserViews.brief(uploader, storage.readUrl(uploader.avatar())),
                "video".equals(d.type()) ? d.url() : storage.readUrl(d.url()),
                "video".equals(d.type()) ? null : storage.downloadUrl(d.url()), documents.tags(d.id()),
                d.introduction(), d.createYear(), posts);
    }

    private UserViews.DocumentBrief brief(Document d) {
        return new UserViews.DocumentBrief(d.name(), d.id(), d.type(), UserViews.formatTime(d.createdAt()),
                d.status(), categories.require(d.categoryId()).name(), d.collections(), d.readCounts(),
                storage.readUrl(d.cover()));
    }

    private void requireUploader(BigInteger id) {
        if (users.findById(id).filter(User::active).isEmpty()) {
            throw new ApiException(404, "上传者不存在");
        }
    }

    private static boolean canManage(AuthenticatedUser principal, Document d) {
        return principal.userId().equals(d.uploaderId()) || "admin".equals(principal.role());
    }

    private static void requireSelf(AuthenticatedUser principal, BigInteger userId) {
        if (!principal.userId().equals(userId)) {
            throw new ApiException(401, "非用户本人，不允许访问");
        }
    }

    private static void requireSource(String type, MultipartFile file, String videoURL) {
        if ("video".equals(type)) {
            if (videoURL == null || videoURL.isBlank() || file != null) {
                throw new ApiException(400, "视频资料需要提供视频链接");
            }
            try {
                var uri = java.net.URI.create(videoURL);
                if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                        || uri.getHost() == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException exception) {
                throw new ApiException(400, "视频链接格式错误");
            }
        } else if (file == null) {
            throw new ApiException(400, "请上传文档文件");
        }
    }

    private static void validate(Fields fields) {
        if (fields.type() != null && !TYPES.contains(fields.type())) {
            throw new ApiException(400, "文档类型无效");
        }
        if (fields.file() != null && (fields.file().isEmpty() || fields.file().getSize() > MAX_FILE_SIZE)) {
            throw new ApiException(400, "文件大小必须在1字节至160MB之间");
        }
        if (fields.cover() != null && fields.cover().isEmpty()) {
            throw new ApiException(400, "封面不能为空文件");
        }
        if (fields.tags() != null && fields.tags().stream().anyMatch(tag -> tag == null || tag.length() > 50)) {
            throw new ApiException(400, "标签长度不能超过50个字符");
        }
        if (fields.name() != null && fields.name().length() > 200
                || fields.isbn() != null && fields.isbn().length() > 20
                || fields.author() != null && fields.author().length() > 100
                || fields.createYear() != null && fields.createYear().length() > 10
                || fields.videoURL() != null && fields.videoURL().length() > 500) {
            throw new ApiException(400, "文档字段长度超出限制");
        }
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String provided(String value, String old) {
        return value == null ? old : value;
    }

    private class UploadedObjects {
        String newFile, newCover, oldFile, oldCover;

        String newFile(MultipartFile file, String category) {
            newFile = storage.uploadDocument(file, category);
            return newFile;
        }

        String newCover(MultipartFile file, String category) {
            newCover = storage.uploadCover(file, category);
            return newCover;
        }

        void rollback() {
            if (newFile != null) storage.deleteDocumentQuietly(newFile);
            if (newCover != null) storage.deleteCoverQuietly(newCover);
        }

        void cleanupOld() {
            if (oldFile != null && !oldFile.equals(newFile)) storage.deleteDocumentQuietly(oldFile);
            if (oldCover != null && !oldCover.equals(newCover)) storage.deleteCoverQuietly(oldCover);
        }
    }
}
