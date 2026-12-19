# 系统架构与运行规格

## 架构

单进程 HTTP 服务，按路由、中间件、控制器、DAO、数据模型、响应组装、工具适配组织。业务逻辑主要集中在控制器和 DAO，未设独立服务层。通过 MySQL 持久化核心业务，Redis 缓存，COS 存二进制资源，Milvus 存语义向量；AI 和邮件走外部接口。

```mermaid
flowchart TD
    Client[客户端] -->|HTTP JSON / multipart| Router[Gin Router]
    Client <-->|WebSocket| WS[WS Manager]
    Router --> CORS[CORS]
    CORS --> Auth[JWT / 管理员检查]
    CORS --> Public[公开控制器]
    Auth --> Ctrl[业务控制器]
    Public --> DAO[DAO / GORM]
    Ctrl --> DAO
    DAO --> DB[(MySQL)]
    Ctrl --> Resp[响应组装]
    Resp --> DAO
    Ctrl --> Redis[(Redis)]
    Public --> Redis
    Public --> Mail[SMTP]
    Ctrl --> COS[COS 对象存储]
    Ctrl --> WS
    Ctrl --> AI[DashScope Chat / Embedding]
    Ctrl --> PDF[PDF 下载与抽取]
    PDF --> COS
    AI --> VDB[(Milvus)]
    Ctrl --> VDB
    Ctrl -->|SSE| Client
```

## 代码职责及依赖

| 层 | 文件/关键符号 | 职责 |
|---|---|---|
| 入口 | main.go `main`、router/router.go `SetupRouter` | 初始化、66 路由、公开/JWT/admin 分组 |
| 认证 | middlewares/{AuthMiddleware,AdminCheckMiddleware,CORSMiddleware}.go；utils/JWTUtil.go | Bearer JWT、角色检查、跨域、用户声明上下文 |
| 业务 | controllers/*.go | HTTP 绑定、校验、授权、领域流程、响应、异步触发；模块划分参见 07 |
| 数据访问 | dao/*.go | MySQL CRUD、筛选、聚合、事务、软删除；个别控制器直接用 DB |
| 领域数据 | models/*.go、sql/database.sql | 关系数据结构及持久字段 |
| 契约 | dto/*.go、response/*.go、constant/*.go | 请求字段与响应形状、消息与状态常量；响应组装还依赖 DAO 和 COS |
| 外部适配 | utils/*.go、config/*.go | Redis、JWT、COS、邮件、PDF 下载解析、嵌入、Milvus、AI 请求/SSE、WS 连接管理 |

主要模块依赖关系为用户→JWT/验证码/邮件/头像；文档→用户/分类/标签/COS→异步 RAG；帖子→用户/文档；收藏评论点赞→用户/资源→通知/WS；会话→用户/消息→WS；AI→AI 会话/消息、RAG、DashScope；推荐→历史/文档/分类、Milvus、DashScope；热度→分类/资料/帖子关联、Redis。具体数据库关系见 03。

## 关键调用链

| 场景 | 源码调用链（控制器→数据层/适配） |
|---|---|
| 验证/登录 | VCodeController.SendVerificationCode→userDao.GetUserByEmail→RedisUtil.StoreVerificationCode→EmailUtil.SendVerificationEmail；userController.RegisterUser→UploadAvatar→CheckVerificationCode→bcrypt→CreateUser；Login→GetUserByEmail→CompareHashAndPassword→GenerateToken |
| 资料入库 | uploadController.UploadDocument→分类/上传者查询→COS 上传→documentDao.CreateDocumentWithTx→RAGController.LearnDocument、书籍嵌入后台任务 |
| 资料检索 | documentController.SearchDocument/GetDocumentList→documentDao.SearchDocumentsByParams/GetDocumentList→BuildDocumentDetailResponse→关联用户、分类、标签、帖子 |
| 分类热度 | categoryHeatController.GetHotCategories→Redis 检查→RefreshCategoryHeat→categoryDao 递归统计及帖子聚合→ZSet→重新查详情 |
| 互动 | postController.DoLikePost/favoriteController.CollectDocumentOrPost/commentController.PostComment→关系或评论写入→计数→notificationDao.CreateNotification→WSManager.SendToUser |
| 聊天 | chatController.SendMessage→GetSessionByID/GetSessionByUsers/CreateSession→CreateMessage→UpdateSessionTime→WSManager.SendToUser 双方 |
| AI | AIMessageController.SendAISessionMessages→会话标题、AIMessage 写入/历史→GetEmbeddings→SearchKnowledge→StreamChatWithSessionID→CreateAIMessage |
| 摘要 | aiSummaryController.PostAISummary→资源访问检查→正文提取→HashSourceText→Redis→Chat→缓存；documentSummaryController.StreamDocumentSummary→StreamChat |
| 推荐 | recommendController.GetBookRecommendations→historyDao→文档/分类→GetEmbeddings/均值→SearchBooks→GetDocumentsByIDs→Chat 重排→详情响应 |

```mermaid
sequenceDiagram
    participant U as 用户
    participant B as 后端
    participant O as COS
    participant D as MySQL
    participant V as 向量服务
    U->>B: POST /api/user/document
    B->>O: 上传主文件 / 封面
    B->>D: 文档、标签事务
    D-->>B: 提交并返回 ID
    par 后台学习
        B->>O: 下载 PDF
        B->>V: 嵌入并插入片段
    and 客户端响应
        B-->>U: documentId
    end
```

## 状态管理、异步和事务

- 请求用户身份来自 JWT claims，普通中间件不查询当前数据库角色/状态。管理员路由按 token 中 role 判断。CORS 对带 Origin 请求反射 Origin，空 Origin 用 `*`，允许 credentials、OPTIONS 直接 200。
- MySQL 连接为全局 DB，事务覆盖文档+标签创建/修改、帖子+文档创建/软删除、收藏+计数、点赞+计数、AI 会话+消息删除。评论计数、聊天会话更新时间、通知、COS、向量写入独立提交。详情阅读计数使用读改写；与其他修改并行存在覆盖风险。
- goroutine 用于历史记录、RAG 学习、书籍向量化、WS 管理和读写泵、AI 流解析及取消监听。后台任务不具备持久重试队列；进程退出可能丢失。WS 连接及 AI 取消注册表在进程内，服务多实例行为待确认。
- AI SSE 通过无缓冲 channel 传递增量和结果，取消函数由 sync.Map 按会话标识管理。WS 使用通道缓冲 256 条、RWMutex 连接映射；新连接替换旧连接。COS 使用 sync.Once 懒初始化客户端。
- Gin 默认中间件包含日志和 recovery；除上述规则，未见速率限制或独立调度任务。《项目结构.md》对中间件速率限制的描述未得到实现支持。

## 技术依赖及外部契约

| 直接依赖（go.mod） | 版本与作用 |
|---|---|
| github.com/gin-gonic/gin | 1.10.1 HTTP 路由、绑定、SSE、日志恢复 |
| gorm.io/gorm / gorm.io/driver/mysql | 1.31.0 / 1.6.0 ORM/MySQL |
| github.com/go-redis/redis/v8 | 8.11.5 验证码、摘要、热门分类 |
| github.com/golang-jwt/jwt/v5 | 5.3.0 JWT |
| golang.org/x/crypto | 0.43.0 bcrypt |
| github.com/gorilla/websocket | 1.5.3 长连接 |
| github.com/tencentyun/cos-go-sdk-v5 | 0.7.69 对象存储 Put/Delete/GetObjectURL |
| github.com/jordan-wright/email | 4.0.1-0.20210109023952-943e75fe5223+incompatible 初始化 SMTP pool；实际邮件走标准库 |
| github.com/spf13/viper | 1.21.0 YAML 配置 |
| github.com/ledongthuc/pdf | 0.0.0-20250511090121-5959a4027728 PDF 纯文本 |
| github.com/milvus-io/milvus-sdk-go/v2 | 2.4.2 创建/装载集合、向量检索 |

其余依赖为校验、序列化、网络/gRPC、配置解析、数据库驱动等传递依赖，完整版本由 go.mod 与 go.sum 固定。Java 迁移可采用功能等价技术，保留协议、数据及算法约束。

## 构建、启动与配置

在项目根目录使用 Go 1.24.5，准备 MySQL 并执行 sql/database.sql（该脚本缺 AI 两表，见 03），准备 Redis、Milvus、SMTP 与 COS、DashScope 服务，将 config/example.yml 的配置结构实例化为 config/config.yml，保密注入真实配置。运行 `go run .` 或 `go build .` 后启动二进制。

main.go 初始化顺序为 InitConfig → InitDatabase → InitRedis → InitEmail → WSManager.Start（异步）→ InitMilvus → SetupRouter → Run。配置读取失败、MySQL 连接失败、Redis Ping 失败、邮件池初始化失败、Milvus 连接或集合创建失败均可导致进程退出；Milvus 建索引和 LoadCollection 的错误未检查。没有 AutoMigrate、自动建库、健康探针、显式优雅停机。Gin Run 未传地址，默认框架地址（通常 :8080 或 PORT 环境变量），源码未读取 app.port。实际部署监听端口待确认。

| 配置键 | 使用方及含义 |
|---|---|
| datasource.host/port/database/username/password/charset | InitDatabase；MySQL DSN 另含 parseTime=True、loc=Local；迁移时禁用 ORM 外键生成 |
| redis.addr/password/db | InitRedis |
| email.smtp_host/smtp_port/username/password/from_address | InitEmail 连接池 3；SendVerificationEmail 使用固定 smtp.qq.com:465 TLS 和配置账号/发件地址 |
| bucket.bucketName/appID/region/domain/secretID/secretKey | COS 地址及签名凭据；启用 HTTP 地址拼接 |
| milvus.address | InitMilvus（SDK 地址） |
| dashscope.api_key/model/endpoint | Chat/StreamChat；缺 model 默认 qwen-plus，缺 endpoint 默认 DashScope compatible-mode/v1/chat/completions |
| dashscope.embedding_endpoint/embedding_model | GetEmbeddings；默认 DashScope multimodal-embedding 路径与 qwen3-vl-embedding；维度 1152 |
| app.name/app.port、jwt.secret（本地配置中存在） | 未被当前 Go 代码读取；JWT 实际使用代码中的固定签名密钥，缺陷见 07 |

真实配置文件存在且被 gitignore 排除，本规格仅记录键名和代码中的非敏感默认行为。没有版本化部署脚本、前端、测试环境配置及数据库快照。

外部 HTTP 适配声明位于 utils/ChatAIUtil.go 和 utils/EmbeddingUtil.go。聊天请求为兼容 OpenAI 的 POST JSON，Bearer 认证，messages 中每条含 role/content，stream 与 enable_thinking 控制流；普通响应取 choices[0].message.content，流从 choices[0].delta 取 content/reasoning_content。嵌入 POST JSON 形如 `{"model":"qwen3-vl-embedding","input":{"contents":[{"text":"示例"}]},"parameters":{"dimension":1152}}`，输出取 output.embeddings[*].embedding；批最多20文本。PDF下载走 HTTP GET、只接收200，COS则使用授权 SDK 写/删对象。所有这些适配可用本地模拟服务进行契约测试，生产真实地址及密钥由外部配置提供。
