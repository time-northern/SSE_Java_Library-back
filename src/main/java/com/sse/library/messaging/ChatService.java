package com.sse.library.messaging;

import java.math.BigInteger;
import java.util.*;

import com.sse.library.common.ApiException;
import com.sse.library.common.SqlRows;
import com.sse.library.storage.OssStorage;
import com.sse.library.user.User;
import com.sse.library.user.UserRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.sse.library.common.SqlRows.*;

@Service
@Profile("!bootstrap")
public class ChatService {
    private final SqlRows sql;
    private final UserRepository users;
    private final OssStorage storage;
    private final SocketHub sockets;

    public ChatService(SqlRows sql,UserRepository users,OssStorage storage,SocketHub sockets) {
        this.sql=sql; this.users=users; this.storage=storage; this.sockets=sockets;
    }

    @Transactional
    public Map<String,Object> create(BigInteger user,BigInteger opposite) {
        return sessionView(getOrCreate(user,opposite),user);
    }

    @Transactional
    public Map<String,Object> send(BigInteger sender,BigInteger sessionId,BigInteger receiver,String content) {
        required(content);
        Row session;
        if (sessionId!=null && sessionId.signum()!=0) {
            session=session(sessionId,true);
            BigInteger actual=other(session,sender,403);
            if (receiver!=null && receiver.signum()!=0 && !receiver.equals(actual)) throw new ApiException(400,"接收者与会话不一致");
            receiver=actual;
        } else {
            session=getOrCreate(sender,id(receiver));
        }
        requireUser(receiver);
        BigInteger sid=session.id("id");
        BigInteger message=sql.insert("INSERT INTO messages (session_id,sender_id,content,status) VALUES (?,?,?,'unread')",
                sid,sender,content);
        sql.update("UPDATE sessions SET updated_at=CURRENT_TIMESTAMP WHERE id=?",sid);
        Row row=sql.require(500,"数据库错误","SELECT * FROM messages WHERE id=?",message);
        User user=requireUser(sender);
        var payload=object("sessionId",sid,"messageId",message.toString(),"senderId",sender,
                "senderName",user.username(),"senderAvatar",storage.readUrl(user.avatar()),"content",content,
                "sendTime",row.time("created_at"));
        sockets.afterCommit(receiver,"chat_message",payload);
        sockets.afterCommit(sender,"chat_message",payload);
        return object("messageId",message.toString(),"sendTime",row.time("created_at"),"status","unread");
    }

    public List<Map<String,Object>> sessions(BigInteger user) {
        return nullable(sql.query("""
                SELECT * FROM sessions WHERE deleted_at IS NULL AND (user1_id=? OR user2_id=?)
                ORDER BY updated_at DESC,id DESC
                """,user,user).stream().map(row -> sessionView(row,user)).toList());
    }

    @Transactional
    public List<Map<String,Object>> messages(BigInteger user,BigInteger sessionId) {
        Row session=session(sessionId,true);
        other(session,user,401);
        var rows=sql.query("""
                SELECT * FROM messages WHERE session_id=? AND deleted_at IS NULL ORDER BY created_at,id
                """,sessionId);
        List<Map<String,Object>> result=rows.stream().map(r -> {
            User sender=requireUser(r.id("sender_id"));
            return object("content",r.text("content"),"senderAvatar",storage.readUrl(sender.avatar()),
                    "senderId",sender.id(),"senderName",sender.username(),"sendTime",r.time("created_at"),
                    "sessionId",sessionId,"status",r.text("status"));
        }).toList();
        markIncoming(user,sessionId);
        return nullable(result);
    }

    public List<Map<String,Object>> search(BigInteger user,String key) {
        required(key);
        var rows=sql.query("""
                SELECT m.*,s.user1_id,s.user2_id FROM messages m JOIN sessions s ON s.id=m.session_id AND s.deleted_at IS NULL
                WHERE m.deleted_at IS NULL AND (s.user1_id=? OR s.user2_id=?) AND m.content LIKE ?
                ORDER BY m.created_at DESC,m.id DESC
                """,user,user,"%"+key+"%");
        Map<BigInteger,Map<String,Object>> grouped=new LinkedHashMap<>();
        for (Row row: rows) {
            BigInteger sid=row.id("session_id");
            Map<String,Object> match=grouped.get(sid);
            if (match!=null) {
                match.put("matchedCount",((Number)match.get("matchedCount")).longValue()+1);
            } else {
                User opposite=requireUser(other(row,user,403)), me=requireUser(user);
                grouped.put(sid,object("sessionId",sid,"userId1",opposite.id(),"userAvatar1",storage.readUrl(opposite.avatar()),
                        "username1",opposite.username(),"userId2",me.id(),"userAvatar2",storage.readUrl(me.avatar()),
                        "username2",me.username(),"matchedCount",1L,"example",row.text("content")));
            }
        }
        return new ArrayList<>(grouped.values());
    }

    @Transactional
    public void markRead(BigInteger user,BigInteger sid) {
        other(session(sid,true),user,403);
        markIncoming(user,sid);
    }

    private void markIncoming(BigInteger user,BigInteger sid) {
        sql.update("""
                UPDATE messages SET status='read' WHERE session_id=? AND sender_id<>? AND deleted_at IS NULL AND status='unread'
                """,sid,user);
    }

    private Row getOrCreate(BigInteger user,BigInteger opposite) {
        id(opposite);
        if (user.equals(opposite)) throw new ApiException(400,"不能与自己聊天");
        // Serialize concurrent creation for the unordered pair using existing user rows.
        BigInteger first=user.min(opposite), second=user.max(opposite);
        for (BigInteger participant : List.of(first,second)) {
            sql.require(404,"用户不存在","SELECT id FROM users WHERE id=? AND status='active' AND deleted_at IS NULL FOR UPDATE",participant);
        }
        Optional<Row> old=sql.find("""
                SELECT * FROM sessions WHERE deleted_at IS NULL AND
                ((user1_id=? AND user2_id=?) OR (user1_id=? AND user2_id=?)) ORDER BY id FOR UPDATE
                """,user,opposite,opposite,user);
        if (old.isPresent()) return old.get();
        BigInteger sid=sql.insert("INSERT INTO sessions (user1_id,user2_id) VALUES (?,?)",user,opposite);
        return session(sid,false);
    }

    private Row session(BigInteger id,boolean lock) {
        return sql.require(500,"会话不存在","SELECT * FROM sessions WHERE id=? AND deleted_at IS NULL"+(lock?" FOR UPDATE":""),id);
    }

    private BigInteger other(Row session,BigInteger user,int status) {
        BigInteger a=session.id("user1_id"), b=session.id("user2_id");
        if (user.equals(a)) return b;
        if (user.equals(b)) return a;
        throw new ApiException(status,"无权访问该会话");
    }

    private Map<String,Object> sessionView(Row row,BigInteger current) {
        User a=requireUser(row.id("user1_id")), b=requireUser(row.id("user2_id"));
        BigInteger sid=row.id("id");
        var last=sql.find("SELECT * FROM messages WHERE session_id=? AND deleted_at IS NULL ORDER BY created_at DESC,id DESC LIMIT 1",sid);
        long unread=sql.count("SELECT COUNT(*) FROM messages WHERE session_id=? AND sender_id<>? AND status<>'read' AND deleted_at IS NULL",sid,current);
        return object("sessionId",sid,"userId1",a.id(),"avatar1",storage.readUrl(a.avatar()),"username1",a.username(),
                "userId2",b.id(),"avatar2",storage.readUrl(b.avatar()),"username2",b.username(),
                "lastMessage",last.map(r -> r.text("content")).orElse(""),"lastTime",last.map(r -> r.time("created_at")).orElse(""),
                "unreadCount",unread);
    }

    private User requireUser(BigInteger user) {
        return users.findById(user).filter(User::active).orElseThrow(() -> new ApiException(404,"用户不存在"));
    }
}
