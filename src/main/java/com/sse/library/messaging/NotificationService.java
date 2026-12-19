package com.sse.library.messaging;

import java.math.BigInteger;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import com.sse.library.common.ApiException;
import com.sse.library.common.SqlRows;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import static com.sse.library.common.SqlRows.*;

@Service
@Profile("!bootstrap")
public class NotificationService {
    private final SqlRows sql;
    private final SocketHub sockets;

    public NotificationService(SqlRows sql, SocketHub sockets) { this.sql = sql; this.sockets = sockets; }

    public void create(BigInteger receiver, BigInteger actor, String type, String content,
                       BigInteger source, String sourceType) {
        if (receiver.equals(actor)) return;
        BigInteger id = sql.insert("""
                INSERT INTO notifications (receiver_id,type,content,is_read,source_id,source_type)
                VALUES (?,?,?,0,?,?)
                """, receiver,type,content,source,sourceType);
        Row row = sql.require(500, "数据库错误", "SELECT * FROM notifications WHERE id=?",id);
        sockets.afterCommit(receiver,"reminder",object("reminderId",id,"remindertype",type,"content",content,
                "sendTime",row.date("created_at").atZone(ZoneId.systemDefault()).toOffsetDateTime().toString(),
                "sourceId",source,"sourceType",sourceType));
    }

    public List<Map<String,Object>> list(BigInteger user) {
        return nullable(sql.query("""
                SELECT * FROM notifications WHERE receiver_id=? AND deleted_at IS NULL
                ORDER BY created_at DESC,id DESC
                """,user).stream().map(r -> object("content",r.text("content"),"isRead",r.number("is_read") != 0,
                "receiverId",r.id("receiver_id"),"reminderId",r.id("id"),"sendTime",r.time("created_at"),
                "type",r.text("type"),"sourceId",r.id("source_id"),"sourceType",r.text("source_type"))).toList());
    }

    public void read(BigInteger user, BigInteger id) {
        sql.require(404,"通知不存在","SELECT id FROM notifications WHERE id=? AND receiver_id=? AND deleted_at IS NULL",id,user);
        sql.update("UPDATE notifications SET is_read=1 WHERE id=? AND receiver_id=? AND deleted_at IS NULL",id,user);
    }

    public long unread(BigInteger user, String type) {
        return switch (type) {
            case "message" -> sql.count("""
                    SELECT COUNT(*) FROM messages m JOIN sessions s ON m.session_id=s.id AND s.deleted_at IS NULL
                    WHERE (s.user1_id=? OR s.user2_id=?) AND m.sender_id<>? AND m.status='unread' AND m.deleted_at IS NULL
                    """,user,user,user);
            case "reminder" -> sql.count("SELECT COUNT(*) FROM notifications WHERE receiver_id=? AND is_read=0 AND deleted_at IS NULL",user);
            default -> throw new ApiException(500,"类型错误");
        };
    }
}
