# 迁移清单、风险及待确认决策

## 源文件清单与实施依赖

下表路径按目录展开，每个 Go 文件均通过对应模块或共享层迁移。模块依赖关系及外部契约参见 02，业务测试见 06。编号与 01～06 中一致。

| 模块/需求 | 原始源文件与主要入口 | 直接依赖 / 迁移难点 |
|---|---|---|
| 基础设施 FR-X | main.go main；router/router.go SetupRouter；config/{config,database,redis,email}.go；middlewares/{AuthMiddleware,AdminCheckMiddleware,CORSMiddleware}.go；response/response.go | 路由全部保留/审批差异、绑定形式、code混用、角色、SQL软删、配置启动与服务可用性 |
| FR-U | controllers/{userController,VCodeController,userProfileController,adminUserController}.go；dao/{userDao,userProfileDao}.go；models/user.go；dto/{userDTO,ManagerDTO}.go；response/userResponse.go；utils/{JWTUtil,RedisUtil,EmailUtil}.go | SQL、Redis、SMTP、COS、身份；bcrypt存量、JWT兼容、验证码原子性、权限 |
| FR-D | controllers/{uploadController,documentController,userDocumentController,adminDocumentController}.go；dao/{documentDao,documentTagDao,tagDao,historyDao}.go；models/{document,documentTag,tag,viewHistory}.go；dto/documentDTO.go；response/documentResponse.go；utils/COSUtil.go | 用户、分类、标签、对象、帖子、知识库；文件与事务一致性、状态映射、URL生成。tagDao.go为空包文件，无独立逻辑 |
| FR-C | controllers/{categoryController,categoryHeatController}.go；dao/categoryDao.go；models/category.go；dto/categoryDTO.go | 文档、帖子关系、Redis；递归与层级完整性、热度计算及缓存失效 |
| FR-P | controllers/postController.go；dao/{postDao,postDocumentDao}.go；models/{post,post_document,post_like}.go；dto/postDTO.go；response/postResponse.go | 用户文档、收藏评论、历史通知；关联事务、计数、软删除 |
| FR-F | controllers/favoriteController.go；dao/favoriteDao.go；models/favorite.go；dto/favoriteDTO.go | 用户/文档/帖子/通知；多态资源关系及复收唯一性 |
| FR-M | controllers/commentController.go；dao/commentDao.go；models/comment.go；dto/commentDTO.go | 用户/文档/帖子/通知；父评论/同源规则、数据组装与权限 |
| FR-H | controllers/chatController.go；dao/{sessionDao,messageDao}.go；models/{session,message}.go；dto/messageDTO.go；response/chatResponse.go；utils/WSUtil.go | 用户、消息状态、无序用户对、WS单连接/并行推送与离线恢复 |
| FR-N | controllers/notificationController.go；dao/notificationDao.go；models/notification.go；dto/notificationDTO.go；response/notificationResponse.go | 私信、评论、收藏、点赞、WS；通知与主业务事务分离 |
| FR-A | controllers/{AISessionController,AIMessageController,RAGController}.go；dao/{aiSessionDao,aiMessageDao}.go；models/{aiSession,aiMessage}.go；dto/aiSessionDTO.go；response/aiSessionResponse.go；utils/{ChatAIUtil,AISessionStreamTaskManager,EmbeddingUtil,MilvusUtil,RAGUtil}.go | 文档、用户、模型服务、向量库；SSE协议/取消、上下文拼合、Unicode、AI 状态与索引 |
| FR-S | controllers/{aiSummaryController,documentSummaryController}.go；response/aiSummaryResponse.go；utils/{aiSummaryCache,summarySourceText}.go（共享 RAGUtil、ChatAIUtil、COSUtil） | 用户、资源、PDF、AI、Redis；正文读取/缓存一致性、两种输出 |
| FR-R | controllers/recommendController.go（共享 history/document/category DAO、EmbeddingUtil、MilvusUtil、ChatAIUtil、documentResponse） | 历史、书籍向量、重排；候选过滤、模型输出非确定性 |
| 公共常量 | constant/{AIChatConstant,commentConstant,documentConstant,JWTConstant,RAGConstant,responseConstant,typeConstant}.go | 类型、错误文案、状态、模型提示词、缓存及向量集合名 |

源文件详细入口以 04 每条路由的 handler、05 业务规则中函数和上表文件映射为准。go.mod/go.sum 固定 12 项直接依赖及间接依赖，文件用途见02。sql/database.sql、config/example.yml、《项目结构.md》、.gitignore、IDE 工程配置是非 Go 资源。

### 未注册或未调用的能力

下列函数用于内部参考或死代码，当前路由无独立入口。迁移时可按业务依赖决定是否保留内部实现，不新增外部功能。

- dao/documentDao.go DeleteDocumentWithTx（文档撤回仅状态）、IncrementDocumentViewCount（实际详情 Save）、SearchDocumentsByName（分类搜索内部使用）。
- dao/commentDao.go GetCommentsByDocumentID（旧字段 document_id，与通用 source_id 不符且未使用）、UpdateComment（无编辑评论接口）。
- dao/aiMessageDao.go UpdateAIMessage（当前通过 Create 和 UpdateAIMessageStatus）、dto/commentDTO.go AuthorDTO、dto/documentDTO.go DocumentBriefDTO（未作为注册接口输入/输出）。
- EmailPool/GetEmailPool：启动初始化连接池，实际验证码走标准 SMTP TLS。
- 项目不存在实体图书借还、续借、库存、用户注销、聊天撤回或资源硬删除接口。提示词、注释及闲置方法不构成新需求。

## 技术与资源复用

- 可直接参考/复用 sql/database.sql（补全 AI 表与修正约束需决策）、既有业务数据、COS 对象 key 与外部视频链接、Milvus 集合与向量（维度和模型一致时）、Redis key/JSON 结构、AI 提示词、非敏感配置键、接口契约。真实库结构与实际数据须核验，存量 hash 无需明文密码。
- Java 可采用合适的原生 HTTP、事务、ORM、异步执行、缓存、对象存储、PDF、AI SDK 或 HTTP 客户端，框架及依赖尚未指定。Go 的 Gin Context/ShouldBind/指针 nil 语义、GORM Save/软删除/事务、goroutine/channel/context.CancelFunc/sync.Map/RWMutex/sync.Once、defer、uint64/uint32、rune、nil slice JSON 等均是需对等处理的技术差异。
- JSON ID 大部分 number（uint64，可能超过 JavaScript 安全整数），部分消息 ID 为 string；Java 长整型有符号范围与 DB unsigned 不同。迁移需验证存量 ID 边界并保持契约，时间序列化与本地时区待确认。
- .idea 中只有 IDE/数据库连接元数据，不属于运行模块；go.mod/go.sum 用于溯源而无需转换。前端、部署脚本、测试资源在当前工作区不存在。

## 已知缺陷与冲突

以下为静态源码可定位的缺失检查、异常分支及一致性风险。除 DEF-17 的 Vet 问题已实际复现，未连接真实外部服务验证全部故障。安全授权或数据损坏问题应在对应模块设计前明确修复目标，兼容差异需记录。

| ID | 证据与现状 | 迁移处置建议 |
|---|---|---|
| DEF-01 | response/userResponse.go BuildHomepageResponse 暴露 bcrypt password；utils/JWTUtil.go 源码密钥且不读 jwt.secret，解析未显式限制算法/issuer；AuthMiddleware 不核查实时角色/状态；ModifyInfo 无邮箱验证码、无长度格式校验、忽略路径ID；SearchUsers 无条件时含disabled | 优先确认并收紧敏感字段、身份与凭证更新/撤销；保留合法登录及本人主页数据 |
| DEF-02 | RedisUtil.GenerateVerificationCode 使用时间种子 math/rand，校验 GET+DEL 非原子且忽略DEL失败、日志含码，未限流；SendVerificationCode 忽略 register DB异常；ChangePassword 忽略用户查询错误；RegisterUser 先上传头像和消费码后创建。EmailUtil 固定QQ SMTP、关闭 TLS 证书验证 | 安全随机、原子消费、密码修改目标检查、正确配置 SMTP 与错误处理，避免泄露/残留；明确限制策略 |
| DEF-03 | COSUtil.UploadFile 失败 log.Fatalf 导致进程退出；注册及文档上传/修改/头像替换 COS 与DB无补偿，先删旧资源；上传文件/封面/头像 MIME及限制不完整；ModifyDocument 未提供分类时目录名空 | 隔离存储异常与安全替换、文件校验与跨存储一致性 |
| DEF-04 | UploadDocument 信任 uploaderId，ModifyDocument 缺所有权校验；GetDocumentByID 无可见状态检查，计数 Save 非原子且失败未return；AdminModifyDocumentStatus 可写任意状态；上传缺主文件与类型约束、分类不存在时重复写响应；文档 SQL audit/close/withdraw 与当前 pending/closed/withdrawn 不一致 | 统一身份与可见性，明确状态迁移映射、文件类型及正文约束、原子计数 |
| DEF-05 | router 分类增删改位于 authed 非 admin；AddCategory parentCatId=0 保存0、全局名称查重与 SQL 同父级唯一不同；ModifyCategory 不防环、不检查重名，递归 DAO 可无限递归；DeleteCategory 不校验子节点/文档 | 确认分类管理角色、层级与删除/重名策略；防环及孤儿处理 |
| DEF-06 | categoryHeatController 无 TTL 或定时刷新，只有分类写失效；RefreshCategoryHeat 非原子 DEL+ZADD 且忽略 Redis 错，GetPostHeatByCategory 多资料联表重复计帖子；文档列表分类只包含直接子级，统计递归全部后代 | 明确热度时效、聚合口径、分类查询深度，缓存原子刷新 |
| DEF-07 | favoriteController 读改写资源计数可并发覆盖，post.CollectCount uint32 减1后 <0 判断无效；favorites 常规 UNIQUE 阻止软删后复收；无取消通知同步，部分后置查询失败导致成功写后返回500 | 唯一性及计数事务、幂等与后置失败边界 |
| DEF-08 | commentController.PostComment 不比对 JWT 评论者，DeleteUserComment 不验证JWT且userId可省略；用户评论可查他人；父作者/资源同一用户时重复通知；再次查询父评论无err保护；评论和计数非事务 | 校验作者、访问策略、计数一致性及通知去重策略 |
| DEF-09 | postDao.LikePost 未预查帖子且未检查更新行数；GetUserPostList 覆盖收藏查询错误；模型Post无read_count、详情未增阅读；DeletePostWithTx 无收藏/赞/历史/通知清理；GetPostsByDocumentID 未过滤关联软删 | 明确阅读指标、关联清理、事务前置校验、错误处理 |
| DEF-10 | chatController.CreateChatSession 缺参数可解引用nil、双方存在与自聊未验证，CreateSession 重复返回未回填 ID，SQL 唯一约束是有序对；SendMessage 同传sessionId/receiverId时推送目标可与会话不一致；MarkSessionRead 不校验参与者且忽略更新结果；GetAllMessagesBySession 标记包括自己发的，返回旧状态；GetSessionList 构建失败仍继续响应 | 正确归属/边界检查、无序对唯一、发送目标一致、统一已读语义 |
| DEF-11 | WSUtil.SendToUser 释放读锁后使用可能已关闭通道、队满直接无锁delete与close、单用户单连接与多端同步注释冲突；无显式心跳/deadline；WS token query、Origin无限制 | 保证连接生命周期、队满处理/断线恢复及认证，确认多设备策略 |
| DEF-12 | AIMessageController.SendAISessionMessages、CancelAISessionStream 不查会话归属；stop先改最后消息，无任务仍改变状态，user/assistant 默认generating且正常无success写入；流错误nil result可panic；任务map同会话覆盖、注销竞态，删除会话不取消、updated_at未每次刷新；无超时、上下文全历史、HTTP状态处理不足、断连可能channel阻塞 | 会话权限、单任务/取消生命周期、明确最终态及断开持久化、资源限制 |
| DEF-13 | documentSummaryController.StreamDocumentSummary 直接传COS key下载，aiSummaryController.PostAISummary 转URL；后缀校验而非 PDF 内容、正文截断hash范围、cache stampede、请求绑定错误忽略、summaryId 纳秒可能超JS精度 | 统一可访问 URL、PDF 验证、缓存策略、ID契约兼容 |
| DEF-14 | uploadController 创建 pending 文档即异步LearnDocument，类型不限；Milvus.SearchKnowledge 全库无访问过滤、文档变更撤回不删旧向量、书籍向量类似；GetBookRecommendations 模型 IDs 不限制候选且GetDocumentsByIDs无book过滤，最终查询错误忽略 | 检索访问控制、索引更新/幂等、推荐候选和类型约束、确定性降级 |
| DEF-15 | sql/database.sql 无 AI 表、无外键；常规唯一与部分唯一共存（users、favorites、histories、likes）；GORM标签与DDL差别，启动无迁移；部分联表未过滤关联软删（history、sessions、post_documents等） | 获取实际schema，修复唯一性/软删、孤儿数据、AI DDL与迁移版本 |
| DEF-16 | 常规 code=200、评论删除/摘要 code=0，SSE/演示另有响应；多个列表空返回null或[]、HTTP与WS字段名不同；项目结构说明速率限制、路由注释部分路径与注册不一致；admin usersList 实际忽略搜索 | 以04和运行捕获为兼容基线，统一协议需客户端同意 |
| DEF-17 | utils/COSUtil.go:59 `log.Fatalf(err.Error())` Go vet 实际失败，go test -vet=off 和 go build 已成功 | 构建问题可独立纠正；第二阶段测试规范应包含静态分析 |
| DEF-18 | notifications 写失败仍尝试推送、历史写失败忽略、未读和搜索 JOIN sessions 未明确过滤软删会话；聊天、评论、文件和向量多步骤非原子、失败后可能部分持久化 | 明确主操作成功边界、可恢复副作用与持久任务策略 |

## 待确认事项

| ID | 问题 | 证据、需确认信息及阻塞模块 |
|---|---|---|
| Q-01 | 实际数据库结构与存量数据 | 获取脱敏 schema（SHOW CREATE TABLE/INDEX）、AI 表与实际 DDL差异、软删/孤儿/重复数据、数据库版本、字符集/时区；阻塞数据迁移 |
| Q-02 | 文档状态及内容访问规则 | DDL 默认 audit/close/withdraw 差异；是否允许非公开直读、收藏/历史显示下架资源、撤回范围、管理员转换与附件验证；阻塞文档、分类、收藏、RAG |
| Q-03 | 用户及权限策略 | token 迁移是否需兼容旧 token、启停即时生效、角色/分类写权限、本人评论/资料修改/邮箱验证、头像是否必需；阻塞认证及授权 |
| Q-04 | 私信与提醒语义 | 是否支持多端、历史读取只读对方还是全read、会话重复行为、禁用/已删除对方、消息/通知删除/读状态及重复通知；阻塞聊天、通知 |
| Q-05 | AI 功能与隐私 | 公开演示是否继续开放、生成状态、同会话并发、知识库哪些资料可检索、修改撤回后的索引、模型参数与版本、向量重建策略；阻塞 AI/RAG |
| Q-06 | 前端契约 | 当前无客户端源码、OpenAPI/真实请求样本；核对字段/大小写、空值、错误码、SSE header/帧、WS、多端、ID精度、实际页面交互；阻塞外部兼容验收 |
| Q-07 | 部署和隔离测试条件 | MySQL/Redis/Milvus版本及可用测试实例、TCP端口/反向代理/SSE超时、COS访问权限、SMTP/AI测试凭据、部署拓扑；阻塞完整运行与集成验证 |
| Q-08 | 业务数据一致性 | 分类删除级联策略、关联资源下架与软删、重复收藏/点赞、通知重复、计数及热度时效、是否需历史清理；阻塞资源/互动/迁移数据清洗 |
| Q-09 | Java 实施配置及非功能指标 | Java版本、框架、构建工具、运行环境、并发/文件规模、可用性、日志隐私、数据库及外部服务保留决策；由后续阶段确定 |
| Q-10 | AI 推荐/摘要具体产品要求 | 推荐是否排除已读、数量/过滤、重排容错；摘要共享缓存、强制刷新权限、最长正文、扫描PDF支持；阻塞相关精确验收 |

## 建议实施顺序

1. 先确认 Q-01、Q-02、Q-03、Q-06、Q-07 并建立隔离原项目基线、存量迁移约束及协议测试。确定 Java 版本和原生技术选型（Q-09）。
2. 建基础设施、数据层与认证/授权、通用错误响应、配置、Redis/COS/SMTP 适配，验证 TC-U、TC-X-02。
3. 用户、分类与文档、标签、上传/审核、浏览/历史；分离向量任务的接口并延迟具体 AI 实现。验证 TC-D/C。
4. 帖子、收藏、点赞、评论及通知持久化，落实计数和软删事务、热度。验证 TC-P/F/M/N。
5. 私信会话、消息、搜索、未读以及 WS；将通知推送与持久化联通，验证 TC-H/N、TC-X-03。
6. AI 会话、消息、可取消 SSE、PDF/嵌入/Milvus 入库与知识检索，再实现摘要、书籍推荐。使用模拟及隔离模型测试 TC-A/S/R。
7. 完整 API 对比、异常/并发、迁移演练、客户端联调，按06验收；记录批准的缺陷修复和兼容差异。

本阶段只新增规格文档；以上实施顺序为后续规划。所有未验证的外部行为、已识别缺陷和待确认事项应在对应模块开发开始前复核。
