package com.sse.library.category;

import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.*;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.sse.library.category.CategoryRepository.Category;
import com.sse.library.category.CategoryRepository.Counts;
import com.sse.library.common.ApiException;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
public class CategoryService {
    private final CategoryRepository repository;

    public CategoryService(CategoryRepository repository) {
        this.repository = repository;
    }

    public record View(BigInteger id, String name, boolean isCourse, long fileCounts, long readCounts,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) String description,
                       @JsonInclude(JsonInclude.Include.NON_NULL) BigInteger parentId,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<View> children) {}

    public record Modified(BigInteger id, String name, String description, String isCourse, BigInteger parentId) {}

    public List<View> search(String name) {
        Snapshot snapshot = snapshot(false);
        Set<BigInteger> selected = new LinkedHashSet<>(snapshot.categories.keySet());
        if (name != null && !name.isEmpty()) {
            List<Category> matches = repository.named(name, true);
            if (!matches.isEmpty() && matches.stream().allMatch(Category::isCourse)) {
                return matches.stream().filter(c -> snapshot.categories.containsKey(c.id()))
                        .map(c -> snapshot.flat(c.id())).toList();
            }
            selected.clear();
            matches.forEach(c -> selected.add(c.id()));
            selected.addAll(repository.documentMatches(name));
            for (BigInteger id : List.copyOf(selected)) {
                Category current = snapshot.categories.get(id);
                Set<BigInteger> visited = new HashSet<>();
                while (current != null && visited.add(current.id())) {
                    selected.add(current.id());
                    current = snapshot.categories.get(current.parentId());
                }
            }
            for (BigInteger id : List.copyOf(selected)) {
                selected.addAll(snapshot.children.getOrDefault(id, List.of()));
            }
        }
        selected.retainAll(snapshot.categories.keySet());
        return snapshot.tree(selected);
    }

    public View detail(BigInteger id) {
        Snapshot snapshot = snapshot(false);
        if (!snapshot.categories.containsKey(id)) {
            throw new ApiException(404, "分类不存在");
        }
        return snapshot.branch(id, snapshot.descendants(id), new HashSet<>());
    }

    @Transactional
    public void create(String name, boolean isCourse, String description, BigInteger parent) {
        List<Category> categories = repository.lockAll();
        parent = rootIfZero(parent);
        if (parent != null && !contains(categories, parent)) {
            throw new ApiException(400, "父分类不存在");
        }
        ensureUnique(name, null);
        repository.insert(name, isCourse, description == null ? "" : description, parent);
    }

    @Transactional
    public Modified modify(BigInteger id, String name, String description, String isCourse, BigInteger parentId) {
        List<Category> categories = repository.lockAll();
        if (id == null && (name == null || name.isEmpty())) {
            throw new ApiException(400, "分类ID或名称至少需要提供一个");
        }
        Category old = id == null
                ? repository.named(name, false).stream().findFirst()
                    .orElseThrow(() -> new ApiException(404, "分类不存在"))
                : repository.require(id);
        String newName = name == null || name.isEmpty() ? old.name() : name;
        if (!old.name().equals(newName)) {
            ensureUnique(newName, old.id());
        }
        BigInteger parent = parentId == null ? old.parentId() : rootIfZero(parentId);
        if (parentId != null && parent != null) {
            if (!contains(categories, parent)) {
                throw new ApiException(404, "父分类不存在");
            }
            Snapshot snapshot = new Snapshot(categories, List.of(), List.of());
            if (snapshot.descendants(old.id()).contains(parent)) {
                throw new ApiException(400, "分类不能以自身或其子分类为父级");
            }
        }
        Category updated = new Category(old.id(), newName,
                isCourse == null ? old.isCourse() : Set.of("1", "t", "T", "TRUE", "true", "True").contains(isCourse),
                description == null ? old.description() : description, parent, old.updatedAt());
        repository.update(updated);
        return new Modified(updated.id(), updated.name(), updated.description(), Boolean.toString(updated.isCourse()),
                parent == null ? BigInteger.ZERO : parent);
    }

    @Transactional
    public void delete(String name) {
        repository.lockAll();
        repository.delete(name);
    }

    private void ensureUnique(String name, BigInteger id) {
        if (repository.named(name, false).stream().anyMatch(c -> !c.id().equals(id))) {
            throw new ApiException(422, "分类名称已存在");
        }
    }

    private static boolean contains(List<Category> categories, BigInteger id) {
        return categories.stream().anyMatch(c -> c.id().equals(id));
    }

    private static BigInteger rootIfZero(BigInteger id) {
        return BigInteger.ZERO.equals(id) ? null : id;
    }

    Snapshot snapshot(boolean withPostHeat) {
        List<Counts> posts = List.of();
        if (withPostHeat) {
            try {
                posts = repository.postCounts();
            } catch (DataAccessException ignored) {
                // Post heat is optional in the original ranking.
            }
        }
        return new Snapshot(repository.all(), repository.documentCounts(), posts);
    }

    static class Snapshot {
        final Map<BigInteger, Category> categories = new LinkedHashMap<>();
        final Map<BigInteger, List<BigInteger>> children = new HashMap<>();
        final Map<BigInteger, Counts> documents = new HashMap<>();
        final Map<BigInteger, Counts> posts = new HashMap<>();

        Snapshot(List<Category> categories, List<Counts> documents, List<Counts> posts) {
            for (Category c : categories) {
                this.categories.put(c.id(), c);
                children.computeIfAbsent(c.parentId(), ignored -> new ArrayList<>()).add(c.id());
            }
            documents.forEach(c -> this.documents.put(c.id(), c));
            posts.forEach(c -> this.posts.put(c.id(), c));
        }

        Set<BigInteger> descendants(BigInteger id) {
            Set<BigInteger> visited = new LinkedHashSet<>();
            Deque<BigInteger> pending = new ArrayDeque<>();
            pending.add(id);
            while (!pending.isEmpty()) {
                BigInteger next = pending.removeFirst();
                if (visited.add(next)) {
                    pending.addAll(children.getOrDefault(next, List.of()));
                }
            }
            return visited;
        }

        Counts totals(BigInteger id) {
            long files = 0, reads = 0, heat = 0;
            for (BigInteger child : descendants(id)) {
                Counts counts = documents.get(child);
                if (counts != null) {
                    files += counts.files();
                    reads += counts.reads();
                }
                Counts post = posts.get(child);
                if (post != null) {
                    heat += post.postHeat();
                }
            }
            return new Counts(id, files, reads, heat);
        }

        View flat(BigInteger id) {
            return view(id, List.of());
        }

        private View view(BigInteger id, List<View> branches) {
            Category c = categories.get(id);
            Counts totals = totals(id);
            return new View(id, c.name(), c.isCourse(), totals.files(), totals.reads(),
                    c.description(), c.parentId(), branches);
        }

        View branch(BigInteger id, Set<BigInteger> selected, Set<BigInteger> visited) {
            visited.add(id);
            List<View> branches = new ArrayList<>();
            for (BigInteger child : children.getOrDefault(id, List.of())) {
                if (selected.contains(child) && !visited.contains(child)) {
                    branches.add(branch(child, selected, visited));
                }
            }
            return view(id, branches);
        }

        List<View> tree(Set<BigInteger> selected) {
            List<View> roots = new ArrayList<>();
            Set<BigInteger> visited = new HashSet<>();
            for (BigInteger id : selected) {
                if (!selected.contains(categories.get(id).parentId())) {
                    roots.add(branch(id, selected, visited));
                }
            }
            // Existing cyclic data must remain readable without infinite recursion.
            for (BigInteger id : selected) {
                if (!visited.contains(id)) {
                    roots.add(branch(id, selected, visited));
                }
            }
            return roots;
        }
    }
}
