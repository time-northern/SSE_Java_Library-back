package com.sse.library.community;

import java.math.BigInteger;
import java.util.*;

import com.sse.library.common.ApiException;
import com.sse.library.common.SqlRows;
import com.sse.library.history.ViewHistoryRepository;
import com.sse.library.messaging.NotificationService;
import com.sse.library.security.AuthenticatedUser;
import com.sse.library.storage.OssStorage;
import com.sse.library.user.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.sse.library.common.SqlRows.*;

@Service
@Profile("!bootstrap")
public class CommunityService {
    private final SqlRows sql;
    private final UserRepository users;
    private final ProfileRepository profiles;
    private final OssStorage storage;
    private final ViewHistoryRepository history;
    private final NotificationService notifications;
    private volatile Boolean likeDeletedAtNullable;

    public CommunityService(SqlRows sql, UserRepository users, ProfileRepository profiles, OssStorage storage,
                            ViewHistoryRepository history, NotificationService notifications) {
        this.sql=sql; this.users=users; this.profiles=profiles; this.storage=storage;
        this.history=history; this.notifications=notifications;
    }

    @Transactional
    public BigInteger createPost(AuthenticatedUser user, BigInteger sender, String title, String content, List<BigInteger> documents) {
        self(user.userId(),id(sender)); required(title); required(content);
        if (title.length()>200) throw new ApiException(400,"标题过长");
        BigInteger post = sql.insert("INSERT INTO posts (sender_id,title,content) VALUES (?,?,?)",sender,title,content);
        if (documents != null) {
            if (new HashSet<>(documents).size()!=documents.size()) throw new ApiException(500,"创建帖子文档关联失败");
            for (BigInteger document : documents) {
                resource("document",id(document),false,500);
                sql.update("INSERT INTO post_documents (post_id,document_id) VALUES (?,?)",post,document);
            }
        }
        return post;
    }

    public List<Map<String,Object>> posts(String key, String order) {
        String query="SELECT * FROM posts WHERE deleted_at IS NULL";
        String sort=" ORDER BY " + ("hot".equals(order) ? "collect_count DESC,id DESC" : "created_at DESC,id DESC");
        List<Row> rows = key==null || key.isEmpty() ? sql.query(query+sort)
                : sql.query(query+" AND (title LIKE ? OR content LIKE ?)"+sort,"%"+key+"%","%"+key+"%");
        return nullable(rows.stream().map(row -> {
            var view=postBrief(row);
            view.put("readCount",0);
            return view;
        }).toList());
    }

    @Transactional
    public Map<String,Object> postDetail(AuthenticatedUser user, BigInteger id) {
        Row row=resource("post",id,false,500);
        history.record(user.userId(),id,"post");
        var view=postBrief(row);
        var docs=sql.query("""
                SELECT d.* FROM documents d JOIN post_documents pd ON d.id=pd.document_id
                WHERE pd.post_id=? AND pd.deleted_at IS NULL AND d.deleted_at IS NULL AND d.status='open'
                """,id).stream().map(d -> new UserViews.DocumentBrief(d.text("name"),d.id("id"),d.text("type"),
                d.time("created_at"),d.text("status"),d.id("category_id").toString(),
                (int)d.number("collections"),(int)d.number("read_counts"),storage.readUrl(d.text("cover")))).toList();
        view.put("documentList",nullable(docs));
        return view;
    }

    @Transactional
    public void like(AuthenticatedUser user, BigInteger postId, BigInteger userId, boolean add) {
        self(user.userId(),userId);
        Row post=resource("post",postId,true,404);
        boolean exists=liked(user.userId(),postId);
        if (add==exists) throw new ApiException(400,add?"禁止重复点赞":"尚未点赞");
        if (add) {
            if (supportsSoftDeletedLikes()) {
                // A legacy soft-deleted row can still occupy the unique key.
                sql.update("DELETE FROM post_likes WHERE post_id=? AND user_id=? AND deleted_at IS NOT NULL",postId,userId);
                sql.update("INSERT INTO post_likes (post_id,user_id,deleted_at) VALUES (?,?,NULL)",postId,userId);
            } else {
                // The installed schema requires a timestamp here. Cancellation hard-deletes the relation.
                sql.update("INSERT INTO post_likes (post_id,user_id) VALUES (?,?)",postId,userId);
            }
            increment("posts","like_count",postId,true);
            notifications.create(post.id("sender_id"),userId,"like",
                    "你发表的帖子《"+post.text("title")+"》被用户\"  "+user.username()+" \" 点赞",postId,"post");
        } else {
            sql.update("DELETE FROM post_likes WHERE post_id=? AND user_id=?",postId,userId);
            increment("posts","like_count",postId,false);
        }
    }

    public boolean liked(BigInteger user, BigInteger post) {
        String active = supportsSoftDeletedLikes() ? " AND deleted_at IS NULL" : "";
        return sql.count("SELECT COUNT(*) FROM post_likes WHERE post_id=? AND user_id=?"+active,post,user)>0;
    }

    private boolean supportsSoftDeletedLikes() {
        Boolean nullable = likeDeletedAtNullable;
        if (nullable == null) {
            nullable = sql.columnNullable("post_likes", "deleted_at");
            likeDeletedAtNullable = nullable;
        }
        return nullable;
    }

    public Map<String,Object> userPosts(BigInteger user) {
        requireUser(user);
        return object("collectPostList",collectedPosts(user),"myPostList",sql.query("""
                SELECT * FROM posts WHERE sender_id=? AND deleted_at IS NULL ORDER BY created_at DESC,id DESC
                """,user).stream().map(this::postBrief).toList());
    }

    @Transactional
    public void deletePost(AuthenticatedUser user, BigInteger post) {
        Row row=resource("post",post,true,404);
        if (!user.userId().equals(row.id("sender_id"))) throw new ApiException(403,"无权删除该帖子");
        sql.update("UPDATE comments SET deleted_at=CURRENT_TIMESTAMP WHERE source_id=? AND source_type='post' AND deleted_at IS NULL",post);
        sql.update("UPDATE post_documents SET deleted_at=CURRENT_TIMESTAMP WHERE post_id=? AND deleted_at IS NULL",post);
        sql.update("UPDATE posts SET deleted_at=CURRENT_TIMESTAMP WHERE id=? AND deleted_at IS NULL",post);
    }

    @Transactional
    public Object collect(AuthenticatedUser user, BigInteger userId, BigInteger source, String type, boolean add) {
        self(user.userId(),userId); id(source); validateType(type,500);
        Row resource=resource(type,source,true,500);
        if (add && "document".equals(type) && !"open".equals(resource.text("status"))) {
            throw new ApiException(403,"文档状态不是公开的，无法收藏");
        }
        boolean exists=favorited(userId,source,type);
        if (exists==add) throw new ApiException(500,add?"文档已收藏":"未收藏");
        if (add) {
            sql.update("""
                    INSERT INTO favorites (user_id,source_id,source_type) VALUES (?,?,?)
                    ON DUPLICATE KEY UPDATE deleted_at=NULL,updated_at=CURRENT_TIMESTAMP
                    """,userId,source,type);
        } else {
            sql.update("""
                    UPDATE favorites SET deleted_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP
                    WHERE user_id=? AND source_id=? AND source_type=? AND deleted_at IS NULL
                    """,userId,source,type);
        }
        boolean doc="document".equals(type);
        increment(doc?"documents":"posts",doc?"collections":"collect_count",source,add);
        if (add) {
            notifications.create(resource.id(doc?"uploader_id":"sender_id"),userId,"favorite",
                    (doc?"你上传的文档《":"你发表的帖子《")+resource.text(doc?"name":"title")+"》被用户\"  "
                    +user.username()+" \" 收藏",source,type);
        }
        if (!doc) return nullable(collectedPosts(userId));
        return nullable(profiles.collections(userId).stream().map(d -> new UserViews.DocumentBrief(
                d.name(),d.documentId(),d.type(),d.uploadTime(),d.status(),d.category(),d.collections(),
                d.readCounts(),storage.readUrl(d.cover()))).toList());
    }

    public boolean favorited(BigInteger user, BigInteger source, String type) {
        validateType(type,400);
        return sql.count("""
                SELECT COUNT(*) FROM favorites WHERE user_id=? AND source_id=? AND source_type=? AND deleted_at IS NULL
                """,user,source,type)>0;
    }

    private List<Map<String,Object>> collectedPosts(BigInteger user) {
        return sql.query("""
                SELECT p.* FROM posts p JOIN favorites f ON f.source_id=p.id
                WHERE f.user_id=? AND f.source_type='post' AND f.deleted_at IS NULL AND p.deleted_at IS NULL
                ORDER BY f.updated_at DESC,f.id DESC
                """,user).stream().map(this::postBrief).toList();
    }

    @Transactional
    public List<Map<String,Object>> comment(AuthenticatedUser user, BigInteger parent, BigInteger commenter,
                                            String username, BigInteger source, String type, String content) {
        self(user.userId(),id(commenter)); id(source); required(content); validateType(type,400);
        if (!user.username().equals(username)) throw new ApiException(400,"用户名不匹配");
        Row target=resource(type,source,true,404);
        boolean doc="document".equals(type);
        if (doc && !"open".equals(target.text("status"))) throw new ApiException(403,"文档状态不是公开的，无法收藏");
        Row parentRow=null;
        if (parent!=null && parent.signum()!=0) {
            parentRow=sql.require(400,"父评论不存在","SELECT * FROM comments WHERE id=? AND deleted_at IS NULL",id(parent));
            if (!source.equals(parentRow.id("source_id")) || !type.equals(parentRow.text("source_type")))
                throw new ApiException(400,"父评论不属于该资源");
        }
        sql.update("INSERT INTO comments (user_id,parent_id,source_id,source_type,content) VALUES (?,?,?,?,?)",
                commenter,parentRow==null?null:parent,source,type,content);
        if (!doc) increment("posts","comment_count",source,true);
        notifications.create(target.id(doc?"uploader_id":"sender_id"),commenter,"comment",
                (doc?"您上传的文档《":"您发布的帖子《")+target.text(doc?"name":"title")+"》收到了一条新的评论",source,type);
        if (parentRow!=null) notifications.create(parentRow.id("user_id"),commenter,"comment",
                "您发表的评论 “"+parentRow.text("content")+"” 收到了一条新的回复，回复内容：“"+content+"”",source,type);
        return commentsForSource(type,source,user);
    }

    public List<Map<String,Object>> commentsForSource(String type, BigInteger source, AuthenticatedUser user) {
        validateType(type,400);
        Row resource=resource(type,source,false,404);
        ensureVisible(type,resource,user);
        return comments(" AND source_type=? AND source_id=?",type,source);
    }

    public Map<String,Object> singleComment(BigInteger id, AuthenticatedUser user) {
        Row row=sql.require(404,"评论不存在","SELECT * FROM comments WHERE id=? AND deleted_at IS NULL",id);
        Optional<Row> resource=findResource(row.text("source_type"),row.id("source_id"),false);
        resource.ifPresent(r -> ensureVisible(row.text("source_type"),r,user));
        return commentView(row);
    }

    public List<Map<String,Object>> userComments(BigInteger id, AuthenticatedUser viewer) {
        requireUser(id);
        return sql.query("""
                SELECT c.* FROM comments c LEFT JOIN documents d ON c.source_type='document'
                    AND c.source_id=d.id AND d.deleted_at IS NULL
                WHERE c.deleted_at IS NULL AND c.user_id=?
                    AND (d.id IS NULL OR d.status='open' OR d.uploader_id=? OR ?='admin')
                ORDER BY c.created_at DESC,c.id DESC
                """,id,viewer.userId(),viewer.role()).stream().map(this::commentView).toList();
    }

    public List<Map<String,Object>> allComments() { return comments(""); }

    @Transactional
    public void deleteComment(AuthenticatedUser user, BigInteger commentId, BigInteger requested, boolean admin) {
        Row row=sql.require(404,"评论不存在","SELECT * FROM comments WHERE id=? AND deleted_at IS NULL",commentId);
        if (!admin) {
            if (requested!=null) self(user.userId(),requested);
            if (!user.userId().equals(row.id("user_id"))) throw new ApiException(403,"无权删除该评论");
        }
        // Lock the same resource as comment creation and post deletion.
        findResource(row.text("source_type"),row.id("source_id"),true);
        int deleted=sql.update("UPDATE comments SET deleted_at=CURRENT_TIMESTAMP WHERE id=? AND deleted_at IS NULL",commentId);
        if (deleted==0) throw new ApiException(404,"评论不存在");
        if ("post".equals(row.text("source_type"))) increment("posts","comment_count",row.id("source_id"),false);
    }

    private List<Map<String,Object>> comments(String filter,Object... args) {
        return sql.query("SELECT * FROM comments WHERE deleted_at IS NULL"+filter+" ORDER BY created_at DESC,id DESC",args)
                .stream().map(this::commentView).toList();
    }

    private Map<String,Object> commentView(Row row) {
        var userId=row.id("user_id");
        UserViews.UserBrief author=users.findById(userId)
                .map(u -> UserViews.brief(u,storage.readUrl(u.avatar())))
                .orElse(new UserViews.UserBrief(userId,"","","","","",""));
        String type=row.text("source_type");
        BigInteger source=row.id("source_id");
        Object sourceData=findResource(type,source,false).map(r -> object("sourceId",source,
                "name",r.text("document".equals(type)?"name":"title"),"sourceType",type)).orElse(null);
        return object("commentId",row.id("id"),"parentId",row.id("parent_id"),"sourceData",sourceData,
                "commenter",author,"createdAt",row.time("created_at"),"content",row.text("content"));
    }

    private Map<String,Object> postBrief(Row row) {
        BigInteger senderId=row.id("sender_id");
        Optional<User> sender=users.findById(senderId).filter(User::active);
        return object("postId",row.id("id"),"senderId",senderId,"senderName",sender.map(User::username).orElse("未知用户"),
                "senderAvatar",sender.map(u -> storage.readUrl(u.avatar())).orElse(""),"title",row.text("title"),
                "content",row.text("content"),"commentCount",row.number("comment_count"),
                "collectCount",row.number("collect_count"),"likeCount",row.number("like_count"),"sendTime",row.time("created_at"));
    }

    private User requireUser(BigInteger userId) {
        return users.findById(userId).filter(User::active).orElseThrow(() -> new ApiException(404,"用户不存在"));
    }

    private static void validateType(String type,int status) {
        if (!"post".equals(type) && !"document".equals(type)) throw new ApiException(status,"资源类型错误");
    }

    private Optional<Row> findResource(String type, BigInteger id, boolean lock) {
        if (!"document".equals(type) && !"post".equals(type)) return Optional.empty();
        String table="document".equals(type)?"documents":"posts";
        return sql.find("SELECT * FROM "+table+" WHERE id=? AND deleted_at IS NULL"+(lock?" FOR UPDATE":""),id);
    }

    private Row resource(String type,BigInteger id,boolean lock,int error) {
        return findResource(type,id,lock).orElseThrow(() -> new ApiException(error,"document".equals(type)?"文档不存在":"帖子不存在"));
    }

    private void ensureVisible(String type,Row row,AuthenticatedUser user) {
        if ("document".equals(type) && !"open".equals(row.text("status"))
                && !user.userId().equals(row.id("uploader_id")) && !"admin".equals(user.role()))
            throw new ApiException(403,"文档不允许查看");
    }

    private void increment(String table,String column,BigInteger id,boolean add) {
        // Only constant table/column names are passed by the service.
        sql.update("UPDATE "+table+" SET "+column+"="+(add?"COALESCE("+column+",0)+1":
                "CASE WHEN "+column+">0 THEN "+column+"-1 ELSE 0 END")+" WHERE id=? AND deleted_at IS NULL",id);
    }
}
