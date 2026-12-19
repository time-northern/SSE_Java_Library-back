package com.sse.library.ai;

import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import com.sse.library.common.ApiException;
import com.sse.library.common.SqlRows;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static com.sse.library.common.SqlRows.*;

@Service
@Profile("!bootstrap")
public class AiSessionService {
    static final String DEMO_QUESTION="你好，我想了解一下图书馆的开放时间";
    private final SqlRows sql;
    private final AiClient ai;
    private final AiContentService content;
    private final AiStreams streams;
    private final TransactionTemplate transactions;
    private final Map<BigInteger,Task> running=new ConcurrentHashMap<>();

    public AiSessionService(SqlRows sql,AiClient ai,AiContentService content,AiStreams streams,TransactionTemplate transactions) {
        this.sql=sql; this.ai=ai; this.content=content; this.streams=streams; this.transactions=transactions;
    }

    public Map<String,Object> create(BigInteger user) {
        BigInteger sid=sql.insert("INSERT INTO ai_sessions (user_id,title) VALUES (?,'新对话')",user);
        return object("aiSessionId",sid,"createTime",session(user,sid,false).time("created_at"));
    }

    public List<Map<String,Object>> list(BigInteger user) {
        return sql.query("SELECT * FROM ai_sessions WHERE user_id=? AND deleted_at IS NULL ORDER BY updated_at DESC,id DESC",user)
                .stream().map(row -> object("aiSessionId",row.id("id"),"userId",user,"aiSessionName",row.text("title"),
                        "lasttime",sql.find("""
                                SELECT created_at FROM ai_messages WHERE ai_sessions_id=? AND deleted_at IS NULL
                                ORDER BY created_at DESC,id DESC LIMIT 1
                                """,row.id("id")).map(m -> m.time("created_at")).orElse(null))).toList();
    }

    public void rename(BigInteger user,BigInteger id,String title) {
        required(title);
        if (title.length()>255) throw new ApiException(400,"标题过长");
        session(user,id,false);
        sql.update("UPDATE ai_sessions SET title=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND user_id=? AND deleted_at IS NULL",title,id,user);
    }

    public void delete(BigInteger user,BigInteger id) {
        transactions.executeWithoutResult(status -> {
            session(user,id,true);
            sql.update("UPDATE ai_messages SET deleted_at=CURRENT_TIMESTAMP WHERE ai_sessions_id=? AND deleted_at IS NULL",id);
            sql.update("UPDATE ai_sessions SET deleted_at=CURRENT_TIMESTAMP WHERE id=? AND user_id=? AND deleted_at IS NULL",id,user);
        });
        Task task=running.get(id);
        if (task!=null) task.control.cancel();
    }

    public Map<String,Object> history(BigInteger user,BigInteger sid) {
        session(user,sid,false);
        return object("data",messages(sid).stream().map(r -> object("aiSessionId",sid,"aiMessageId",r.id("id").toString(),
                "isUserSend","user".equals(r.text("role")),"chainOfThought",r.text("thinking_content"),
                "content",r.text("content"),"state",r.text("status"))).toList());
    }

    public String title(String question) {
        String title=ai.chat(List.of(new AiClient.Message("system",
                "根据用户输入生成简洁、准确的会话标题（不超过20个汉字），直接输出标题文本。"),
                new AiClient.Message("user",question))).strip();
        if (title.isEmpty()) throw new ApiException(500,"智能生成标题失败");
        return title.codePointCount(0,title.length())<=20?title:title.substring(0,title.offsetByCodePoints(0,20));
    }

    public SseEmitter send(BigInteger user,BigInteger sid,String question,boolean think) {
        required(question);
        Row old=session(user,sid,false);
        if (!ai.configured()) throw new ApiException(500,"AI 服务尚未配置");
        Task task=new Task();
        if (running.putIfAbsent(sid,task)!=null) throw new ApiException(409,"当前会话正在生成回复");
        try {
            String newTitle="新对话".equals(old.text("title")) && messages(sid).isEmpty()?title(question):null;
            List<AiClient.Message> context=transactions.execute(status -> {
                Row current=session(user,sid,true);
                List<Row> previous=messages(sid);
                if (newTitle!=null && previous.isEmpty() && "新对话".equals(current.text("title")))
                    sql.update("UPDATE ai_sessions SET title=? WHERE id=?",newTitle,sid);
                sql.insert("INSERT INTO ai_messages (ai_sessions_id,role,status,content,thinking_content) VALUES (?,'user','success',?,'')",sid,question);
                task.messageId=sql.insert("INSERT INTO ai_messages (ai_sessions_id,role,status,content,thinking_content) VALUES (?,'assistant','generating','','')",sid);
                sql.update("UPDATE ai_sessions SET updated_at=CURRENT_TIMESTAMP WHERE id=?",sid);
                List<AiClient.Message> result=new ArrayList<>();
                result.add(new AiClient.Message("system",AiContentService.CHAT_PROMPT));
                for (Row row:previous) {
                    String role=row.text("role");
                    if (result.size()==1 && !"user".equals(role)) continue;
                    if ("user".equals(role) || "assistant".equals(role)) append(result,role,row.text("content"));
                }
                return result;
            });
            return streams.launch(task.control,emitter -> generate(sid,task,context,question,think,emitter));
        } catch (RuntimeException exception) {
            running.remove(sid,task);
            if (task.messageId!=null) sql.update("UPDATE ai_messages SET status='failed' WHERE id=? AND deleted_at IS NULL",task.messageId);
            throw exception;
        }
    }

    private void generate(BigInteger sid,Task task,List<AiClient.Message> context,String question,boolean think,SseEmitter emitter) {
        StringBuilder answer=new StringBuilder(), reasoning=new StringBuilder();
        String state="success";
        task.control.attach();
        try {
            if (!task.control.cancelled()) {
                append(context,"user",content.enhance(question));
                ai.stream(context,think,task.control,(event,text) -> {
                    ("thinking".equals(event)?reasoning:answer).append(text);
                    AiStreams.send(emitter,event,text,task.control);
                });
            }
        } catch (RuntimeException exception) { state="failed"; }
        finally {
            task.control.detach();
            synchronized (task) {
                if (task.control.cancelled()) state="interrupted";
                try {
                    sql.update("UPDATE ai_messages SET status=?,content=?,thinking_content=? WHERE id=? AND deleted_at IS NULL",
                            state,answer.toString(),reasoning.toString(),task.messageId);
                    sql.update("UPDATE ai_sessions SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND deleted_at IS NULL",sid);
                } finally {
                    running.remove(sid,task);
                    AiStreams.finish(emitter);
                }
            }
        }
    }

    public Map<String,Object> stop(BigInteger user,BigInteger sid) {
        session(user,sid,false);
        Task task=running.get(sid);
        if (task==null) throw new ApiException(404,"AI会话任务不存在");
        synchronized (task) {
            if (running.get(sid)!=task || task.messageId==null) throw new ApiException(404,"AI会话任务不存在");
            task.control.cancel();
            sql.update("UPDATE ai_messages SET status='interrupted' WHERE id=? AND deleted_at IS NULL",task.messageId);
            return object("sessionId",sid,"messageId",task.messageId,"status","interrupted");
        }
    }

    public SseEmitter demo() {
        return streams.simple(List.of(new AiClient.Message("user",content.enhance(DEMO_QUESTION))),true);
    }

    private Row session(BigInteger user,BigInteger sid,boolean lock) {
        Row row=sql.require(404,"AI会话不存在","SELECT * FROM ai_sessions WHERE id=? AND deleted_at IS NULL"+(lock?" FOR UPDATE":""),sid);
        self(user,row.id("user_id"));
        return row;
    }

    private List<Row> messages(BigInteger sid) {
        return sql.query("SELECT * FROM ai_messages WHERE ai_sessions_id=? AND deleted_at IS NULL ORDER BY created_at,id",sid);
    }

    private static void append(List<AiClient.Message> messages,String role,String text) {
        int last=messages.size()-1;
        if (last>=0 && messages.get(last).role().equals(role)) messages.set(last,new AiClient.Message(role,messages.get(last).content()+"\n"+text));
        else messages.add(new AiClient.Message(role,text));
    }

    private static class Task {
        final AiClient.StreamControl control=new AiClient.StreamControl();
        volatile BigInteger messageId;
    }
}
