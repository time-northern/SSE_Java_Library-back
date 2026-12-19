package com.sse.library.category;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import com.sse.library.common.ApiResponse;
import com.sse.library.common.ResourceId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
@Profile("!bootstrap")
public class CategoryController {
    private final CategoryService categories;
    private final CategoryHeatService heat;

    public CategoryController(CategoryService categories, CategoryHeatService heat) {
        this.categories = categories;
        this.heat = heat;
    }

    @GetMapping("/category")
    public ApiResponse<List<CategoryService.View>> list() {
        return ApiResponse.success("获取分类和课程成功", categories.search(null));
    }

    @GetMapping("/category/{categoryId}")
    public ApiResponse<CategoryService.View> detail(@PathVariable String categoryId) {
        return ApiResponse.success("获取分类详情成功", categories.detail(ResourceId.parse(categoryId)));
    }

    @GetMapping("/searchcat")
    public ApiResponse<List<CategoryService.View>> search(@RequestParam(required = false) String name) {
        return ApiResponse.success("获取分类和课程成功", categories.search(name));
    }

    public record Add(@NotEmpty @Size(max = 50) String name, @NotNull Boolean isCourse,
                      String description, BigInteger parentCatId) {}

    @PostMapping("/category")
    public ApiResponse<Map<String, Boolean>> create(@Valid @RequestBody Add request) {
        BigInteger parent = request.parentCatId();
        categories.create(request.name(), request.isCourse(), request.description(),
                parent == null ? null : ResourceId.parse(parent.toString()));
        heat.invalidate();
        return ApiResponse.success("添加分类成功", Map.of("success", true));
    }

    @PutMapping("/category")
    public ApiResponse<CategoryService.Modified> modify(@RequestParam(required = false) String id,
            @RequestParam(required = false) @Size(max = 50) String name,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) String isCourse, @RequestParam(required = false) String parentId) {
        var result = categories.modify(id == null ? null : ResourceId.parse(id), name, description, isCourse,
                parentId == null ? null : ResourceId.parse(parentId));
        heat.invalidate();
        return ApiResponse.success("修改分类成功", result);
    }

    @DeleteMapping("/category")
    public ApiResponse<Void> delete(@RequestParam @NotEmpty String name) {
        categories.delete(name);
        heat.invalidate();
        return ApiResponse.success("删除分类成功", null);
    }

    @GetMapping("/user/hotCategories")
    public ApiResponse<List<CategoryService.View>> hot(@RequestParam(required = false) String count) {
        return ApiResponse.success("获取热门分类成功", heat.hot(count));
    }
}
