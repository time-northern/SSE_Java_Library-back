# 数据模型与持久化规格

## 关系数据库基线

sql/database.sql 声明 14 张表；models 定义这 14 个实体及 2 个 AI 实体。数据库实际结构未连接核对，以下 SQL 为版本化 DDL，AI 表仅据 GORM 声明推断。所有表主键 `id BIGINT UNSIGNED AUTO_INCREMENT`（AI uint64 同义推断），普通外键 ID 为 BIGINT UNSIGNED；时间均为 TIMESTAMP（AI 实际类型待确认）。所有表含 `created_at`（默认当前时间）和 `deleted_at`（可空，默认 NULL，软删除标记）。下表 U 表示无符号 BIGINT，V(n) 为 VARCHAR(n)，NN 为 NOT NULL；没有 NN 则 DDL 允许 NULL。含 UAT 的表另有 `updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP`。说明中未列出的业务列默认无显式默认值。

| 表 / 模型 | 字段（除公共列） | 索引与约束（除主键） |
|---|---|---|
| users / User | username V(50) NN；password V(255) NN（bcrypt）；email V(100) NN；role V(20) 默认 user；avatar V(500)；status V(20) 默认 active；UAT | username、email 分别 UNIQUE；idx_users_username_unique、idx_users_email_unique 各以字段+活跃行表达式唯一 |
| documents / Document | type V(20) NN；name V(200) NN；book_isbn V(20)；author V(100) 默认佚名；uploader_id U NN；category_id U NN；cover V(500)；introduction TEXT；create_year V(10)；status V(20) 默认 audit；read_counts、collections INT 默认 0；url V(500) NN；UAT | idx_uploader_id(uploader_id)、idx_category_id(category_id) |
| categories / Category | name V(50) NN；is_course TINYINT NN；description TEXT；parent_id U NULL；UAT | idx_parent_id；idx_categories_name_unique(name,parent_id,活跃行表达式) |
| tags / Tag | tag_name V(50) NN；UAT | idx_tags_name_unique(tag_name,活跃行表达式) |
| document_tag / DocumentTag | document_id U NN；tag_id U NN；UAT | idx_document_tag_unique(document_id,tag_id,活跃行表达式)；模型显式 TableName |
| favorites / Favorite | user_id U NN；source_id U NN；source_type V(20) NN 默认 document；UAT | uk_user_favorite(user_id,source_id,source_type) UNIQUE；idx_source_id(source_id,source_type)；idx_favorites_user_doc_unique(前三列,活跃行表达式) |
| view_histories / ViewHistory | user_id U NN；source_id U NN；source_type V(20) NN 默认 document；UAT | idx_user_view(user_id)；uk_user_view_histories(user_id,source_id,source_type) UNIQUE；idx_source_id(source_id,source_type)；idx_view_histories_user_doc_unique(前三列,活跃行表达式) |
| comments / Comment | user_id U NN；content TEXT NN；parent_id U NULL；source_id U NN；source_type V(20) NN 默认 document；UAT | idx_user_id、idx_source(source_id,source_type)、idx_parent_id |
| posts / Post | sender_id U NN；title V(200) NN；content TEXT NN；read_count、like_count、collect_count、comment_count INT UNSIGNED 默认 0 | idx_user_id(sender_id)；模型缺 read_count |
| post_documents / PostDocument | post_id U NN；document_id U NN | uk_post_document(post_id,document_id) UNIQUE；idx_document_id |
| post_likes / PostLike | user_id U NN；post_id U NN | uk_user_post_like(user_id,post_id) UNIQUE；idx_post_id；idx_likes_user_post_unique(user_id,post_id,活跃行表达式) |
| sessions / Session | user1_id U NN；user2_id U NN；UAT | idx_sessions_users_unique(user1_id,user2_id,活跃行表达式) UNIQUE（有序组合） |
| messages / Message | session_id U NN；sender_id U NN；content TEXT NN；status V(20) NN 默认 unread | idx_session_id、idx_sender_id |
| notifications / Notification | receiver_id U NN；type V(50) NN；content TEXT；is_read TINYINT(1) NN 默认 0；source_id U NN；source_type V(50) NN | idx_receiver_status(receiver_id,is_read)、idx_receiver_type(receiver_id,type)、idx_created_at |
| ai_sessions / AISession（推断） | user_id U NN；title V(255) 默认 新对话；updated_at autoUpdateTime | idx_user_sessions(user_id,updated_at)、deleted_at 索引 |
| ai_messages / AIMessage（推断） | ai_sessions_id U NN；role V(20) NN；status V(20) NN 默认 generating；content LONGTEXT NN；thinking_content LONGTEXT | idx_session_messages(ai_sessions_id)、deleted_at 索引 |

活跃行表达式为 `IF(deleted_at IS NULL, 1, NULL)`。SQL 中 users、favorites、view_histories、post_likes 同时有常规唯一约束与表达式唯一约束，前者仍限制软删后的相同组合。categories 的 parent_id 为 NULL 时组合唯一性在 MySQL 下可能不约束顶级同名；添加控制器自身全局判重。模型标签与 SQL 的某些索引、默认值、可空性不同（如 Document.Author 模型 NN，Favorite.SourceType 和 ViewHistory 的唯一索引声明），以实际建库 DDL 和数据核实为迁移前置。SQL 脚本没有 FOREIGN KEY、CHECK、种子、AI 表和迁移版本记录；关系靠业务代码。禁止推断已部署库具有额外约束。

公共时间字段细节：favorites、view_histories、sessions、messages、posts、post_documents、post_likes、notifications 的 created_at 明确 NOT NULL；其余 DDL 仅声明默认 CURRENT_TIMESTAMP；所有 deleted_at 显式或隐式可空，默认 NULL。Go 的时间模型为 time.Time 与 gorm.DeletedAt，可空关系用指针，普通字符串/整数字段读取为零值或驱动处理错误，具体 SQL NULL 兼容性需运行数据库验证。

## 关系图（逻辑外键）

```mermaid
erDiagram
    USERS ||--o{ DOCUMENTS : uploads
    CATEGORIES ||--o{ DOCUMENTS : groups
    CATEGORIES o|--o{ CATEGORIES : parent
    DOCUMENTS ||--o{ DOCUMENT_TAG : links
    TAGS ||--o{ DOCUMENT_TAG : links
    USERS ||--o{ POSTS : publishes
    POSTS ||--o{ POST_DOCUMENTS : links
    DOCUMENTS ||--o{ POST_DOCUMENTS : links
    USERS ||--o{ POST_LIKES : likes
    POSTS ||--o{ POST_LIKES : liked
    USERS ||--o{ FAVORITES : collects
    USERS ||--o{ VIEW_HISTORIES : views
    USERS ||--o{ COMMENTS : writes
    COMMENTS o|--o{ COMMENTS : parent
    USERS ||--o{ SESSIONS : participant
    SESSIONS ||--o{ MESSAGES : contains
    USERS ||--o{ MESSAGES : sends
    USERS ||--o{ NOTIFICATIONS : receives
    USERS ||--o{ AI_SESSIONS : owns
    AI_SESSIONS ||--o{ AI_MESSAGES : contains
```

favorites、view_histories、comments、notifications 的 source_id 与 source_type 组合引用 documents 或 posts；相同数字 ID 的不同类型是不同资源。messages.sender_id 属于 session 两位参与者（正常流程约束）；session 双方按无序对查找。comments.parent_id 为同资源父评论，可空；0 也会绕过父评论校验并按值写入。AI 消息角色为 user/assistant，关系 ID 指 ai_sessions。post_documents 不应承担文档本身生命周期。

## 生命周期与状态

| 对象 | 当前规则 | 依据 |
|---|---|---|
| 用户 | 注册 active/user，管理员 active↔disabled，普通查询通常要求 active；JWT 24h，状态变更不直接撤销 token | userController、userDao、adminUserController、JWTUtil |
| 文档 | 新上传 pending，管理员可更新任意字符串，正常状态 open/closed，上传者可置 withdrawn；换主文件/链接回 pending；元数据修改维持原状态 | constant/documentConstant.go、uploadController、documentController、userDocumentController、adminDocumentController |
| 收藏 | 创建活跃记录，取消软删，资源计数同事务；文档收藏要求 open，已收藏后变 closed 可取消 | favoriteController、favoriteDao |
| 浏览 | user_id+source_id+source_type 单条，首次创建、重复访问更新 updated_at；异步写 | historyDao.AddViewHistory |
| 帖子/评论 | 帖子软删联动软删相关评论及关联；单条评论软删保留子评论；点赞取消硬删 | postDao、commentDao |
| 聊天 | 消息 unread→read；无编辑、撤回或会话删除接口；会话 updated_at 用于排序 | chatController、messageDao、sessionDao |
| 通知 | is_read false→true，可重复标记，无删除接口 | notificationDao |
| AI | 新会话新对话，首问改标题；删除会话与消息软删；状态定义 generating/success/interrupted/failed，创建消息缺省 generating，当前仅 stop 显式写 interrupted；未实现完整终态流转 | AISessionController、AIMessageController、aiSessionDao、aiMessageDao |

DDL 与模型的文档默认 audit 与常量 pending 冲突；DDL 注释 close、withdraw 对应源码 closed、withdrawn。存量状态值迁移映射待确认 Q-02。原 GORM 查询默认排除 deleted_at 非空；部分原生联表未过滤关联表的 deleted_at（见 05/07），数据清理与一致性测试必需。

## 非关系数据

| 存储 | 结构/约束 | 生命周期及来源 |
|---|---|---|
| Redis 验证码 | `verify_code:{usage}:{email}` → 6 位数字字符串 | 5 min、再次发送覆盖、校验成功 DEL；RedisUtil |
| Redis 分类热度 | `hot_categories_zset`，member JSON {categoryId,name,isCourse,readCounts}，score 见 BR-C-04 | 无 TTL；请求缺失时刷新；分类写入删除 key，失败重试三次 |
| Redis 摘要 | `ai_summary:{document或post}:{id}` → JSON {summary,summaryId,srcHash}，summaryId 纳秒时间戳、hash SHA-256 hex | 7 天；正文 hash 一致且非强制才命中；失败降级；无业务 SQL 表 |
| COS | files/{分类名}/{UnixNano+小写扩展名}；covers/{分类名}/{同格式}；avatars/{同格式} | 数据库保留对象 key，响应转完整访问 URL；video 保留链接；替换先删旧对象，撤回仅状态变化 |
| Milvus knowledge_base_with_dim_1152 | id INT64 自动主键；file_id INT64；content VARCHAR(65535)；vector FLOAT_VECTOR DIM 1152 | 上传异步按 PDF 文本片段插入并 Flush；未见修改/删除/撤回同步更新 |
| Milvus book_recommendation_dim_1152 | id INT64 自动主键；book_id INT64；content VARCHAR(65535)；vector FLOAT_VECTOR DIM 1152 | 上传 book 异步写名称、分类、简介嵌入；未见重建/删除 |
| 进程内 | WS user ID→client（一个连接）；AI session ID 字符串→cancel 函数 | 连接/任务结束移除，重启丢失 |
| 临时文件 | kb-*.pdf（系统临时目录） | HTTP 下载文本解析，成功创建后由调用者 defer 删除；拷贝失败可能残留 |

向量索引 HNSW，L2，M=8，efConstruction=96；搜索 ef=74，知识 top3、书籍 top10；全库检索、无过滤表达式。源 utils/MilvusUtil.go、constant/RAGConstant.go。跨存储以文档 ID 关联，向量表与 MySQL 无物理外键。对象存储、向量与缓存内容须通过隔离实例或脱敏快照验证。
