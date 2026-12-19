package com.sse.library.community;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import com.sse.library.common.ApiResponse;
import com.sse.library.common.ResourceId;
import com.sse.library.common.ApiException;
import com.sse.library.security.AdminEndpoint;
import com.sse.library.security.AuthenticatedUser;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import static com.sse.library.common.SqlRows.*;

@RestController
@RequestMapping("/api")
@Profile("!bootstrap")
public class CommunityController {
    private final CommunityService community;
    public CommunityController(CommunityService community) { this.community=community; }

    public record PostRequest(BigInteger senderId,String title,String content,List<BigInteger> documents) {}
    public record CollectRequest(BigInteger sourceId,BigInteger userId,String type) {}
    public record Commenter(BigInteger userId,String username) {}
    public record SourceData(BigInteger sourceId,String sourceType) {}
    public record CommentRequest(BigInteger parentId,Commenter commenter,SourceData sourceData,String content) {}
    public record LikeRequest(BigInteger postId,BigInteger userId) {}

    @PostMapping("/post")
    public ApiResponse<?> create(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody PostRequest body) {
        return ApiResponse.success("发帖成功",Map.of("postId",community.createPost(user,body.senderId(),body.title(),body.content(),body.documents())));
    }

    @GetMapping("/getPosts")
    public ApiResponse<?> posts(@RequestParam(required=false) String key,@RequestParam(required=false) String order) {
        return ApiResponse.success("帖子列表获取成功",community.posts(key,order));
    }

    @GetMapping("/post/{postId}")
    public ApiResponse<?> post(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String postId) {
        return ApiResponse.success("获取帖子详情成功",community.postDetail(user,ResourceId.parse(postId)));
    }

    @PostMapping("/user/like")
    public ApiResponse<?> like(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String postId,@RequestParam String userId) {
        community.like(user,ResourceId.parse(postId),ResourceId.parse(userId),true);
        return ApiResponse.success("点赞成功",null);
    }

    @DeleteMapping("/user/like")
    public ApiResponse<?> unlike(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String postId,@RequestParam String userId) {
        community.like(user,ResourceId.parse(postId),ResourceId.parse(userId),false);
        return ApiResponse.success("取消点赞成功",null);
    }

    @PostMapping(value="/user/like",consumes="application/json")
    public ApiResponse<?> likeJson(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody LikeRequest body) {
        community.like(user,id(body.postId()),id(body.userId()),true);
        return ApiResponse.success("点赞成功",null);
    }

    @DeleteMapping(value="/user/like",consumes="application/json")
    public ApiResponse<?> unlikeJson(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody LikeRequest body) {
        community.like(user,id(body.postId()),id(body.userId()),false);
        return ApiResponse.success("取消点赞成功",null);
    }

    @GetMapping("/user/checkLike")
    public ApiResponse<?> checkLike(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String postId,@RequestParam String userId) {
        self(user.userId(),ResourceId.parse(userId));
        BigInteger post=ResourceId.parse(postId);
        return ApiResponse.success("获取点赞状态成功",Map.of("postId",post,"isLiked",community.liked(user.userId(),post)));
    }

    @GetMapping("/user/postList/{userId}")
    public ApiResponse<?> userPosts(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String userId) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("帖子列表获取成功",community.userPosts(user.userId()));
    }

    @DeleteMapping("/post")
    public ApiResponse<?> delete(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestParam String postId) {
        community.deletePost(user,id(ResourceId.parse(postId)));
        return ApiResponse.success("删除帖子成功",null);
    }

    @PostMapping("/user/collect")
    public ApiResponse<?> collect(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody CollectRequest body) {
        return ApiResponse.success("收藏成功",community.collect(user,body.userId(),body.sourceId(),body.type(),true));
    }

    @DeleteMapping("/user/collect")
    public ApiResponse<?> uncollect(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody CollectRequest body) {
        return ApiResponse.success("取消收藏成功",community.collect(user,body.userId(),body.sourceId(),body.type(),false));
    }

    @GetMapping("/user/checkFavorite")
    public ApiResponse<?> checkFavorite(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
                                          @RequestParam String userId,@RequestParam String sourceId,
                                          @RequestParam(defaultValue="document") String type) {
        self(user.userId(),ResourceId.parse(userId));
        return ApiResponse.success("获取收藏记录成功",Map.of("judgement",community.favorited(user.userId(),ResourceId.parse(sourceId),type)));
    }

    @PostMapping("/user/comments")
    public ApiResponse<?> comment(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@RequestBody CommentRequest body) {
        if (body.commenter()==null || body.sourceData()==null) throw new ApiException(400,"参数解析失败");
        return ApiResponse.success("评论发表成功",community.comment(user,body.parentId(),body.commenter().userId(),
                body.commenter().username(),body.sourceData().sourceId(),body.sourceData().sourceType(),body.content()));
    }

    @GetMapping("/comments/post/{sourceId}")
    public ApiResponse<?> postComments(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String sourceId) {
        return ApiResponse.success("获取评论列表成功",community.commentsForSource("post",ResourceId.parse(sourceId),user));
    }

    @GetMapping("/comments/document/{sourceId}")
    public ApiResponse<?> documentComments(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String sourceId) {
        return ApiResponse.success("获取评论列表成功",community.commentsForSource("document",ResourceId.parse(sourceId),user));
    }

    @GetMapping("/comment/{commentId}")
    public ApiResponse<?> single(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,@PathVariable String commentId) {
        return ApiResponse.success("获取单条评论成功",community.singleComment(ResourceId.parse(commentId),user));
    }

    @GetMapping("/user/{user_id}/comments")
    public ApiResponse<?> userComments(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
                                         @PathVariable("user_id") String userId) {
        return ApiResponse.success("获取用户评论成功",community.userComments(ResourceId.parse(userId),user));
    }

    @AdminEndpoint
    @GetMapping("/admin/comments")
    public ApiResponse<?> allComments() {
        return ApiResponse.success("获取所有评论成功",community.allComments());
    }

    @DeleteMapping("/user/comment")
    public ApiResponse<?> deleteComment(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
                                         @RequestParam String commentId,@RequestParam(required=false) String userId) {
        community.deleteComment(user,ResourceId.parse(commentId),userId==null?null:ResourceId.parse(userId),false);
        return new ApiResponse<>(0,"删除评论成功",Map.of());
    }

    @AdminEndpoint
    @DeleteMapping("/admin/comment")
    public ApiResponse<?> adminDelete(@RequestAttribute(AuthenticatedUser.ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required=false) String commentId,@RequestParam(required=false) String comment_id,
            @RequestParam(required=false) String comment_Id) {
        String value=commentId!=null?commentId:comment_id!=null?comment_id:comment_Id;
        community.deleteComment(user,ResourceId.parse(value),null,true);
        return new ApiResponse<>(0,"删除评论成功",Map.of());
    }
}
