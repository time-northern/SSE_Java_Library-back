package com.sse.library.document;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.sse.library.category.CategoryHeatService;
import com.sse.library.ai.VectorIndexService;
import com.sse.library.common.ApiException;
import com.sse.library.common.ApiResponse;
import com.sse.library.common.ResourceId;
import com.sse.library.security.AdminEndpoint;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.user.UserViews;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
@Profile("!bootstrap")
public class DocumentController {
    private final DocumentService documents;
    private final CategoryHeatService heat;
    private final ObjectMapper json;
    private final VectorIndexService index;

    public DocumentController(DocumentService documents, CategoryHeatService heat, ObjectMapper json, VectorIndexService index) {
        this.documents = documents;
        this.heat = heat;
        this.json = json;
        this.index = index;
    }

    @PostMapping("/user/document")
    public ApiResponse<Map<String, BigInteger>> upload(
            @RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal,
            @RequestParam String categoryId, @RequestParam String type, @RequestParam String name,
            @RequestParam String uploaderId, @RequestParam(required = false) MultipartFile file,
            @RequestParam(required = false) MultipartFile cover, @RequestParam(required = false) String ISBN,
            @RequestParam(required = false) String introduction, @RequestParam(required = false) String videoURL,
            @RequestParam(required = false) String author, @RequestParam(required = false) String createYear,
            HttpServletRequest request) {
        List<String> tags = new ArrayList<>();
        // Gin accepts repeated tags; Axios multipart serialization also uses tags[].
        for (String parameter : List.of("tags", "tags[]")) {
            String[] values = request.getParameterValues(parameter);
            if (values != null) {
                tags.addAll(Arrays.asList(values));
            }
        }
        var fields = new DocumentService.Fields(requiredId(categoryId), type, name, ISBN, author,
                introduction, createYear, videoURL, file, cover, tags);
        BigInteger id = documents.upload(principal, requiredId(uploaderId), fields);
        heat.invalidate();
        return ApiResponse.success("文档创建成功", Map.of("documentId", id));
    }

    @PutMapping("/document")
    public ApiResponse<Void> modify(
            @RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal,
            @RequestParam String documentId, @RequestParam(required = false) String categoryId,
            @RequestParam(required = false) String type, @RequestParam(required = false) String name,
            @RequestParam(required = false) String ISBN, @RequestParam(required = false) String author,
            @RequestParam(required = false) String introduction, @RequestParam(required = false) String createYear,
            @RequestParam(required = false) String videoURL, @RequestParam(required = false) String vedioURL,
            @RequestParam(required = false) MultipartFile file, @RequestParam(required = false) MultipartFile cover,
            @RequestParam(required = false) String tags) {
        var fields = new DocumentService.Fields(optionalId(categoryId), type, name, ISBN, author,
                introduction, createYear, videoURL == null ? vedioURL : videoURL, file, cover, parseTags(tags));
        documents.modify(principal, requiredId(documentId), fields);
        heat.invalidate();
        index.schedule(requiredId(documentId));
        return ApiResponse.success("文档更新成功", null);
    }

    @DeleteMapping("/user/withdrawUpload")
    public ApiResponse<Void> withdraw(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal,
                                       @RequestParam String documentId, @RequestParam String userId) {
        documents.withdraw(principal, requiredId(userId), requiredId(documentId));
        heat.invalidate();
        index.schedule(requiredId(documentId));
        return ApiResponse.success("撤回成功", null);
    }

    @GetMapping("/user/document")
    public ApiResponse<List<UserViews.DocumentBrief>> uploaded(
            @RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal, @RequestParam String userId) {
        return ApiResponse.success("获取用户上传文档成功", documents.uploaded(principal, ResourceId.parse(userId)));
    }

    @GetMapping("/document/{id}")
    public ApiResponse<DocumentViews.Detail> detail(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser principal,
                                                    @PathVariable String id) {
        return ApiResponse.success("文档获取成功", documents.visit(principal, ResourceId.parse(id)));
    }

    @GetMapping("/searchdoc")
    public ApiResponse<List<DocumentViews.Detail>> search(@RequestParam(required = false) String categoryId,
            @RequestParam(required = false) String key, @RequestParam(required = false) String typeOfKey,
            @RequestParam(required = false) String type, @RequestParam(required = false) String year) {
        return ApiResponse.success("文档获取成功", documents.search(optionalId(categoryId), key, typeOfKey, type, year));
    }

    public record StatusRequest(BigInteger documentId, String status) {}

    @AdminEndpoint
    @PutMapping("/admin/document/status")
    public ApiResponse<Void> changeStatus(@RequestBody StatusRequest request) {
        BigInteger id = request.documentId() == null ? BigInteger.ZERO : ResourceId.parse(request.documentId().toString());
        documents.changeStatus(id, request.status());
        heat.invalidate();
        index.schedule(id);
        return ApiResponse.success("文档状态更新成功", null);
    }

    @AdminEndpoint
    @GetMapping("/admin/docList")
    public ApiResponse<List<DocumentViews.Detail>> all() {
        return ApiResponse.success("文档列表获取成功", documents.all());
    }

    @GetMapping("/documents")
    public ApiResponse<List<DocumentViews.Detail>> list(
            @RequestParam(name = "is_suggest", required = false) String suggest,
            @RequestParam(required = false) String categoryId) {
        boolean value = false;
        if (suggest != null && !suggest.isEmpty()) {
            value = switch (suggest) {
                case "1", "t", "T", "true", "True", "TRUE" -> true;
                case "0", "f", "F", "false", "False", "FALSE" -> false;
                default -> throw new ApiException(400, "参数解析失败");
            };
        }
        return ApiResponse.success("文档列表获取成功", documents.list(value, optionalId(categoryId)));
    }

    private static BigInteger requiredId(String value) {
        BigInteger id = ResourceId.parse(value);
        if (id.signum() == 0) {
            throw new ApiException(400, "参数解析失败");
        }
        return id;
    }

    private static BigInteger optionalId(String value) {
        return value == null || value.isEmpty() ? null : ResourceId.parse(value);
    }

    private List<String> parseTags(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            JsonNode node = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(value);
            List<String> tags = new ArrayList<>();
            if (node != null && node.isNull()) {
                return tags;
            }
            if (node == null || !node.isArray()) {
                throw new ApiException(400, "标签格式错误");
            }
            for (JsonNode tag : node) {
                if (!tag.isTextual()) {
                    throw new ApiException(400, "标签格式错误");
                }
                tags.add(tag.textValue());
            }
            return tags;
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new ApiException(400, "标签格式错误");
        }
    }
}
