# SSE Library Java 后端迁移

## 项目目标

以原 Go 后端的行为规格为依据，参考其源码，使用 Java 原生技术栈分模块重建 SSE Library 后端。迁移采用规格驱动开发（SDD）。原项目为同级目录 [SSE_Library-back](../SSE_Library-back/)，现有前端为 [SSE_Library-front](../SSE_Library-front/)。

## 迁移进度

| 阶段 | 工作 | 状态 |
|---|---|---|
| 1 | 分析 Go 项目、提取规格文档 | 已完成 |
| 2 | 确定 Java 技术栈、准备开发环境 | 已完成 |
| 3 | 初始化 Java 项目、配置依赖与外部服务 | 工程已完成（外部服务正在切换为个人账号） |
| 4 | 按规格文档分模块实现业务功能 | 已完成（66/66 条接口已实现，真实服务集成待阶段 5） |
| 5 | 测试接口及前后端联调 | 进行中（真实隔离库、HTTP/WS 联调及双端构建通过；个人云服务与页面交互待验收） |
| 6 | 部署 Java 后端 | 待完成 |

## 当前状态与后续会话入口

- 第一阶段已完成，规格共 8 份，涵盖 66 条接口、14 张 SQL 表、16 个模型，以及业务规则、验收用例和待确认事项。
- 本仓库已包含迁移规格。从 [迁移规格索引](docs/migration/00-index.md) 开始阅读，按任务加载相应文档。重点参考 [接口契约](docs/migration/04-interface-contracts.md)、[业务逻辑](docs/migration/05-business-logic.md) 和 [迁移清单](docs/migration/07-migration-inventory.md)。
- 原 Go 项目已构建成功；默认 go test 存在 Vet 错误，关闭 Vet 后编译通过；HTTP 和纯函数探测共 20 项通过。涉及数据库和外部服务的端到端行为仍待隔离环境验证。
- 开发环境已检查通过。已安装 JDK 17.0.8（D:\Java\jdk-17）、JDK 23.0.2（D:\Java\jdk-23）、Maven 3.9.9，VS Code 已登记 JDK 17 和 JDK 23 两个项目运行环境。
- 已确认采用 Java 17、Spring Boot 3.5（当前固定为 3.5.16）及 Maven。使用 MySQL、Redis、Milvus、阿里云 OSS、QQ 邮箱 SMTP 和 DashScope 服务。
- 已建立 Spring Boot 基础工程，第四阶段全部 66 条原 Go 注册接口均已完成 Java 实现。前两批实现用户、分类、文档共 25 条接口；本批实现帖子、收藏、评论、通知、私信、WebSocket、AI 会话、摘要与推荐共 41 条接口。具体进度见文末。
- 2026-12-19 真实 MySQL 确认 16 张表存在，Redis、Milvus 和当时配置的 SMTP、DashScope 已完成连接验证。用户随后确认原云服务凭据属于其他项目成员，Java 私有配置已切换为个人 QQ 邮箱，云存储适配已切换为阿里云 OSS，个人 SMTP 授权码、OSS 凭据和 DashScope API Key 待填写后重新验收。最新阶段 5 进度见文末。

更新本文件时，应同步记录阶段状态、已完成事项、验证结果和具体待处理事项，便于新的 Codex 会话继续工作。

## 项目结构

```text
SSE_Java_Library-back/
├── pom.xml                         # Maven 依赖声明与构建配置
├── config/
│   ├── application-local.example.yml # 配置示例
│   └── application-local.yml         # 本机实际连接配置（已忽略）
├── docs/migration/                  # 原 Go 后端迁移规格
├── src/main/
│   ├── java/com/sse/library/
│   │   ├── SseLibraryApplication.java # 后端启动入口
│   │   ├── config/LibraryProperties.java
│   │   ├── common/                 # 公共响应、异常、ID 解析
│   │   ├── security/               # JWT、认证、授权、CORS
│   │   ├── storage/                # OSS 头像、资料文件及封面存储
│   │   ├── user/                   # 用户账号、资料、管理与验证码
│   │   ├── category/               # 分类、课程、树及热度
│   │   ├── document/               # 文档上传、修改、审核、检索及标签
│   │   ├── history/                # 浏览历史写入
│   │   ├── community/              # 帖子、点赞、收藏、评论
│   │   ├── messaging/              # 私信、通知、WebSocket 推送
│   │   └── ai/                     # AI 会话、SSE、摘要、RAG 和书籍推荐
│   └── resources/
│       ├── application.yml
│       ├── application-bootstrap.yml
│       └── application-local.yml
├── src/test/java/com/sse/library/ # 启动、用户接口与基础能力测试
├── .gitignore
└── README.md
```

## 已配置的依赖

| 组件 | 依赖或处理方式 |
|---|---|
| HTTP、SSE、表单校验、WebSocket | Spring Web、Validation、WebSocket（Spring Boot 管理版本） |
| MySQL、SQL 数据访问与事务 | Spring JDBC、MySQL Connector/J、HikariCP |
| Redis | Spring Data Redis（Lettuce） |
| 邮件 | Spring Mail（Jakarta Mail） |
| 密码与 JWT | Spring Security Crypto、OAuth2 JOSE |
| 云存储 | 阿里云 OSS Java SDK 3.18.4（V4 签名，JDK 17 使用 JAXB 2.3） |
| 向量数据库 | Milvus Java SDK 2.4.11（参考原 Go SDK 的 2.4 系列，待确认实际服务端版本） |
| PDF 导入 | Apache PDFBox 3.0.8 |
| DashScope | Java 17 HttpClient，兼容原聊天、SSE 与多模态嵌入 HTTP 协议 |
| 健康检查和测试 | Spring Boot Actuator、Spring Boot Test |

数据访问选择 Spring JDBC，便于精确承接原有 SQL、关联及事务行为。已通过 JDBC、Redis、SMTP、OSS、JWT、Milvus Java SDK 和 DashScope HTTP 客户端实现相应业务适配。H2 仅用于隔离测试。

## 运行基础工程

在 VS Code 中打开本目录，在终端运行下列 PowerShell 命令。这里临时指定 Maven 使用本机的 JDK 17，项目编译目标在 pom.xml 中固定为 Java 17。

```powershell
$env:JAVA_HOME = 'D:\Java\jdk-17'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
mvn -version
mvn clean verify
mvn spring-boot:run
```

默认启用 bootstrap 环境，独立启动 HTTP 服务，适合初次验证工程。默认地址为 `http://127.0.0.1:8081`（Go 后端此前使用的默认端口通常为 8080）。浏览器访问 `http://127.0.0.1:8081/actuator/health`，健康状态应为 `UP`。终端按 Ctrl+C 即可关闭服务。

打包后可使用 JDK 17 直接运行：

```powershell
& 'D:\Java\jdk-17\bin\java.exe' -jar target/sse-library-back-java-0.1.0-SNAPSHOT.jar
```

## 接入已有 MySQL、Redis 和其他服务

### 1. 打开本地配置文件

首次克隆仓库时，将 [config/application-local.example.yml](config/application-local.example.yml) 复制为 `config/application-local.yml` 并填写本机的实际参数。实际配置文件已加入 `.gitignore`。

使用本机的 MySQL、Redis 和 Milvus 连接配置，并按文末步骤填写本人 QQ 邮箱、OSS 和 DashScope 的连接信息。文件中的 YOUR_DATABASE、YOUR_DB_USERNAME、YOUR_DB_PASSWORD 均为占位符。

### 2. 配置数据库

在本地配置文件找到以下部分（将示例内容替换为实际值）。

```yaml
spring:
  datasource:
    url: "jdbc:mysql://127.0.0.1:3306/YOUR_DATABASE?characterEncoding=UTF-8&connectionTimeZone=LOCAL"
    username: "YOUR_DB_USERNAME"
    password: "YOUR_DB_PASSWORD"
```

| Go 配置项 | Java 配置项 |
|---|---|
| datasource.host | JDBC URL 中的主机 |
| datasource.port | JDBC URL 中的端口 |
| datasource.database | JDBC URL 中的数据库名称 |
| datasource.username | spring.datasource.username |
| datasource.password | spring.datasource.password |
| datasource.charset | JDBC URL 的字符编码参数及 MySQL 实际字符集 |

例如，原 Go 配置的 host 为 127.0.0.1、port 为 3306、database 为 library_db，则 URL 为 `jdbc:mysql://127.0.0.1:3306/library_db?characterEncoding=UTF-8&connectionTimeZone=LOCAL`。用户名和密码从自己的 Go 配置填写。数据库连接池通过 Spring 自动管理，配置中的 SQL 初始化模式为 never，可直接接入已有数据库。

### 3. 其他配置项映射

| 原 Go 配置项 | Java 本地配置 |
|---|---|
| redis.addr（host:port） | spring.data.redis.host、port |
| redis.password / db | spring.data.redis.password / database |
| email.smtp_host / smtp_port / username / password | spring.mail.host / port / username / password |
| email.from_address | library.email.from-address |
| bucket（原腾讯云 COS） | 已切换至个人阿里云 OSS，填写 `library.oss.bucket-name`、`region`、`endpoint`、`access-key-id`、`access-key-secret`，参见文末 |
| milvus.address | library.milvus.address |
| dashscope.api_key / model / endpoint | library.dashscope.api-key / model / endpoint |
| dashscope.embedding_model / embedding_endpoint | library.dashscope.embedding-model / embedding-endpoint |
| jwt.secret | library.jwt.secret（Java 使用新密钥，旧会话重新登录） |

Milvus 集合名和向量维度已在通用配置中根据 Go 规格设定。SMTP 默认使用 465 端口和 SSL，可按实际邮件服务修改。真实密钥保存在本地私有配置或环境变量中。

### 4. 启动 local 环境

填好配置后，从 Java 项目根目录执行：

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

也可使用打包的 JAR：

```powershell
& 'D:\Java\jdk-17\bin\java.exe' -jar target/sse-library-back-java-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

使用下面的地址检查运行状况。

| 地址 | 含义 |
|---|---|
| http://127.0.0.1:8081/actuator/health/liveness | Java 进程是否正常 |
| http://127.0.0.1:8081/actuator/health/db | MySQL 实际连通性 |
| http://127.0.0.1:8081/actuator/health/redis | Redis 实际连通性 |
| http://127.0.0.1:8081/actuator/health | 整体健康状态 |

真实服务的健康检查需要相应服务已启动及连接配置正确。SMTP 与 OSS、Milvus、DashScope 的业务联通将随相应适配模块验收。Java 工程启动测试使用独立的 bootstrap 配置和虚构连接信息，避免运行原数据库初始化脚本。

## 第三阶段验证

- JDK 17.0.8、Maven 3.9.9 执行 mvn -B -ntp clean verify，依赖下载、编译、测试、打包全部成功。两项 Spring Boot 测试均通过，0 失败、0 错误。
- 用生成的 target/sse-library-back-java-0.1.0-SNAPSHOT.jar 在临时端口实际启动，bootstrap 环境的 /actuator/health 返回 HTTP 200、UP，本地配置示例的 local 环境 /actuator/health/liveness 同样返回 HTTP 200、UP。验证结束后关闭了测试进程。
- local 自动配置测试已验证 MySQL JDBC 与 HikariCP、Redis Lettuce、Spring Mail 客户端和自定义服务配置的绑定。测试采用虚构连接信息；示例文件验证只请求进程健康接口。
- Maven 解析 Milvus SDK 的传递依赖 audience-annotations 0.5.0 时产生模型警告，构建成功。实际 Milvus 服务版本及 SDK 兼容性在 AI 模块集成时继续核验。
- 本地真实服务的连接信息由用户填写。MySQL、Redis 可用 Actuator 健康接口检查，SMTP、COS、Milvus、DashScope 的实际业务调用随相应模块集成验证。原 Go 项目与现有数据库数据保持完整。


## 第四阶段分批迁移

### 第一批（已完成）

基线为 Go 规格的 FR-U、BR-U、API-U-01～09。已实现 9/66 条业务接口，公共响应及认证授权可供后续模块复用。

| 模块 | 接口 | Java 源码位置 | 状态 |
|---|---|---|---|
| 验证码、注册、登录、密码重置 | POST /api/VCode、POST /api/register、POST /api/login、PUT /api/Password | src/main/java/com/sse/library/user/UserController.java、UserService.java、VerificationCodeService.java | 已实现 |
| 用户个人资料、主页、搜索 | GET /api/user/{user_id}、PUT /api/user/{user_id}、GET /api/user | user/UserController.java、UserService.java、UserRepository.java、ProfileRepository.java | 已实现 |
| 管理员用户管理 | PUT /api/admin/user、GET /api/admin/usersList | user/UserController.java、UserService.java、UserRepository.java | 已实现 |
| 公共响应与参数错误 | JSON code/message/data、HTTP 状态、绑定异常 | common/ApiResponse.java、ApiException.java、ApiErrorAdvice.java | 已实现 |
| 认证与权限 | HS256 JWT、Bearer 请求头、本人及管理员校验、CORS | security/JwtService.java、AuthInterceptor.java、WebConfiguration.java、AuthenticatedUser.java | 已实现 |
| 基础外部服务适配 | Redis 验证码、SMTP、COS 头像上传和访问地址 | user/VerificationCodeService.java、storage/CosStorage.java | 已实现，真实服务联通待验证 |

用户主页通过 SQL 读取已有的收藏及浏览历史。第二批接入文档浏览记录写入，第三批接入收藏和帖子浏览历史。业务接口在非 bootstrap 环境启用，本地开发请使用 local 配置。

后续模块沿用 `common.ApiResponse`、`common.ApiException` 和 `security.AuthenticatedUser`（请求属性）。公开接口标注 `@PublicEndpoint`，管理员方法标注 `@AdminEndpoint`。默认认证拦截所有已实现的 /api/** 控制器方法。

### 第一批兼容性决策

- 保留已有 users 表、bcrypt 密码、JWT 数值型 user_id 与 username/role/iss/iat/nbf/exp 声明，以及原有 HTTP 方法、路径、字段和成功消息。用户 ID 使用 BigInteger，支持 MySQL BIGINT UNSIGNED 的范围。配置中的新 JWT 签名密钥与旧 Go 硬编码密钥独立，旧会话需重新登录。本地私有配置的空密钥已生成随机值，未在日志或文档输出。HS256 密钥需至少 32 字节。
- 每次认证读取当前账户及角色，禁用账户即时拒绝访问。管理员权限额外绑定到方法级注解。个人资料修改必须匹配路径用户 ID 与登录用户 ID。
- 修复个人主页泄漏密码散列的问题，保留 password 字段并返回 null。普通用户搜索始终过滤 disabled 用户。收藏、历史查询过滤软删关系。
- 现有 Redis 验证码键、6 位数字格式、5 分钟有效期保留，采用安全随机及 Lua 原子匹配删除。邮件失败时尝试移除本次验证码。注册或改密的有效验证码消费后发生其他操作失败时，用户需要重新申请验证码。
- 账户注册预检用户名及邮箱占用，重置密码要求存在的有效账户，更新 SQL 只修改相关字段。个人资料用户名采用注册时的 3～20 字符长度规则，邮箱执行格式及唯一性校验。修改邮箱的额外验证流程、发送验证码频率及尝试限制、旧会话主动撤销策略等尚需后续确认。
- COS 新头像 key 使用 avatars/UUID.扩展名，URL 使用 HTTPS。替换头像先上传、成功更新数据库后尝试清理旧头像，失败时尝试清理新头像。全局 multipart 单文件上限设为 160MB、总请求上限 200MB，后续文档模块仍须实现其专用的 160 MiB 校验及其他业务规则。
- Spring MVC 标准预检请求返回 CORS 头；跨域来源保留原项目的宽松模式，具体生产允许域名后续配置。DB 或外部服务错误返回通用业务消息，避免回显内部异常和敏感信息。

### 第一批测试与验收

- 使用 JDK 17、`mvn -B -ntp verify`，13 项测试全部通过（0 失败、0 错误），重新生成可执行 JAR。
- `UserModuleTest` 使用测试范围 H2 内存数据库及独立表结构，真实执行 JDBC 注册、登录、修改密码、读取收藏与历史、修改资料、用户搜索、管理员修改状态等操作，并核对 JSON/HTTP 契约。验证码服务与 COS 客户端的业务调用采用替身。
- `VerificationCodeServiceTest` 验证 Redis 键、TTL、数字验证码、SMTP 邮件内容、消费结果和发送失败清理；`JwtServiceTest` 验证签名、有效期及最大无符号 ID；`CosStorageTest` 验证公有文件 URL 编码。上一阶段 2 项启动配置测试均保留并通过。
- 原库的实际表结构、新旧 token 交接、Redis 脚本执行、SMTP 投递与 COS 上传的真实网络行为仍待本地配置后集成验收。测试未写入用户现有数据库。

### 第二批（已完成）

依据 FR-C、FR-D、BR-C、BR-D、FR-F-04 和 TC-C/D，完成本批 16 条路由，累计 25/66 条业务接口（约 37.9%），尚余 41 条。标签及文档浏览历史属于文档业务，原项目没有独立的标签维护或历史写入路由。

| 模块 | 接口 | Java 源码位置 |
|---|---|---|
| 分类树、详情及搜索（API-C-01～03） | GET /api/category、GET /api/category/{categoryId}、GET /api/searchcat | category/CategoryController.java、CategoryService.java、CategoryRepository.java |
| 分类及课程维护（API-C-04～06） | POST /api/category、PUT /api/category、DELETE /api/category | category/CategoryController.java、CategoryService.java、CategoryRepository.java |
| 分类热度（API-C-07） | GET /api/user/hotCategories | category/CategoryHeatService.java |
| 文档上传、修改、撤回及个人上传列表（API-D-01～04） | POST /api/user/document、PUT /api/document、DELETE /api/user/withdrawUpload、GET /api/user/document | document/DocumentController.java、DocumentService.java、DocumentRepository.java、storage/CosStorage.java |
| 文档详情、搜索及列表（API-D-05/06/09） | GET /api/document/{id}、GET /api/searchdoc、GET /api/documents | document/DocumentController.java、DocumentService.java、DocumentRepository.java、DocumentViews.java |
| 文档审核与管理员列表（API-D-07/08） | PUT /api/admin/document/status、GET /api/admin/docList | document/DocumentController.java、DocumentService.java |
| 浏览历史（BR-D-04、FR-F-04） | GET /api/document/{id} 内部副作用，GET /api/user/{user_id} 读取 | history/ViewHistoryRepository.java、document/DocumentService.java、user/ProfileRepository.java |

### 第二批兼容性决策

- 继续使用现有 categories、documents、tags、document_tag、view_histories、users、posts、post_documents 表和原有无符号 ID、时间格式、响应结构。保留分类树空字段省略、纯课程命中平铺、分类搜索补祖先和直接子节点、递归统计所有后代的公开文档。文档列表按分类仅包含本级及直接子级，推荐模式按阅读量最多返回 10 条；搜索使用本级精确分类筛选和标签去重，保留空列表与 null 的路由差异。
- DEF-05：新增分类的 parentCatId=0 统一保存为 NULL；修改父级防止自引用和循环，并检查全局重复名称。历史孤儿分类仍按根节点展示，已有循环数据的遍历也使用访问记录防止死循环。分类增删改继续沿用登录权限，删除按名称软删且保留子分类和文档关系，管理角色与关联删除策略仍属 Q-03/Q-02 待确认项。
- DEF-06：沿用 Redis hot_categories_zset 的成员格式、近期优先、对数及时间衰减公式，保留原帖热度的按关联累计口径。Redis Lua 原子刷新 ZSet 并设置 5 分钟 TTL，分类及文档写入成功后尽力清除缓存，阅读量变化通过 TTL 更新排名。Redis 不可用时热门分类接口返回成功空数组，分类与文档正常写入仍可成功。
- DEF-04：上传者必须与当前登录用户一致，修改文档仅上传者或管理员可执行（现有前端管理员页面支持修改）；非 open 文档详情只允许上传者或管理员查看。管理员状态变更限 pending/open/closed/withdrawn 四种值，所有状态仍可由上传者撤回。历史 audit/close/withdraw 状态暂按非公开存量值保留，实际数据映射待核验。非法详情 ID 统一返回 400。
- DEF-03/04：新上传使用 book/file/video 类型，前两类必须有主文件，video 必须有 HTTP(S) 视频链接；更换文件或链接仍回到 pending，纯元数据及标签修改保持原状态。上传及替换都执行主文件 1 字节至 160 MiB 校验；空封面文件拒绝。COS key 延续 files/分类名/和 covers/分类名/目录及小写扩展名，使用 UUID 文件名。替换使用实际分类目录，先上传新对象，SQL 事务成功后尽力删除旧对象，失败时尽力清理新对象。COS 公有对象的访问控制、文件内容/MIME 安全策略和失败清理的持久化补偿待集成阶段确认。
- 标签新建、文档及关联同事务写入；复用活跃标签、重复标签去重、修改时软删旧关系并重建，tags=[] 或 null 清空，非法 JSON 返回 400。上传兼容重复 tags、前端 Axios 的 tags[]，修改兼容前端当前拼写 vedioURL（原契约 videoURL 优先）。帖子关联简要查询过滤软删除记录，关联查询失败返回空数组。
- 文档阅读量采用 SQL 原子自增并与浏览历史 upsert 放在同一事务中，每次成功详情访问计数增加一次。同一用户、资源 ID 和资源类型只保留一条历史，重访刷新 updated_at，已有软删除记录恢复为活跃。用户主页已有的历史列表可直接读取，无需额外历史 API。帖子详情写入将在社区模块接入。
- 第二批完成时文档向量学习及书籍推荐索引维护留待 API-A/S/R 阶段接入，第三批已补充审核开放、修改、撤回时的异步索引刷新，以及检索可见性过滤。存量索引与实际数据库仍需集成验证。

### 第二批测试与验收

- 使用 JDK 17、Maven 3.9.9 执行 `mvn -B -ntp -o clean verify`，编译、24 项测试（新批次 11 项、首批及基础工程 13 项）、打包全部成功，0 失败、0 错误、0 跳过，重新生成可执行 JAR。测试采用单独的 H2 MySQL 模式数据库、测试建表语句及模拟 Redis/COS 客户端，真实 MySQL、Redis、COS 的连接和数据行为将在联调阶段验证。
- `DocumentModuleTest` 覆盖分类层级与递归统计、课程与文档关键词搜索、增删改及循环限制、热度缓存查询与故障降级、上传与鉴权、审核及撤回、标签替换与空列表、分类过滤深度、并发浏览与历史恢复、COS 上传失败补偿、SQL 事务回滚和文件大小边界。`CategoryHeatServiceTest` 验证热度计算公式。第一批 13 项测试保留。

### 待处理及下一批计划

- 按原有 local 配置步骤填写 MySQL、Redis、COS 连接信息，使用真实库之前核对版本化 DDL 与实际表结构及软删唯一索引；测试已在独立内存数据库完成。目前无需新增 Maven 依赖、创建真实库表或执行数据迁移 SQL。
- 首次联调时先用 `mvn spring-boot:run "-Dspring-boot.run.profiles=local"` 启动 Java 后端，确认 /actuator/health/db、/actuator/health/redis 正常，随后重新登录并验证分类、文档列表、上传、审核及用户历史页面。优先在独立测试库验证写接口，再接入正式数据。
- 第三批按以下记录完成全部剩余功能的开发，下一阶段进入真实服务检查、接口测试和前后端联调。

### 第三批（已完成）

本次连续实现剩余 41 条接口，累计 66/66 条，覆盖迁移规格全部注册路由。沿用已有 Maven 依赖和 MySQL 表结构，复用 JWT、响应封装、COS、用户数据与浏览历史组件。

| 模块 | 接口数 | 接口 | Java 实现位置 |
|---|---:|---|---|
| 帖子 API-P-01～08 | 8 | POST /api/post、GET /api/getPosts、GET /api/post/{postId}、POST/DELETE /api/user/like、GET /api/user/checkLike、GET /api/user/postList/{userId}、DELETE /api/post | community/CommunityController.java、CommunityService.java |
| 收藏 API-F-01～03 | 3 | POST/DELETE /api/user/collect、GET /api/user/checkFavorite | community/CommunityController.java、CommunityService.java |
| 评论 API-M-01～08 | 8 | POST /api/user/comments、GET /api/comments/post/{sourceId}、GET /api/comments/document/{sourceId}、GET /api/comment/{commentId}、GET /api/user/{user_id}/comments、GET /api/admin/comments、DELETE /api/user/comment、DELETE /api/admin/comment | community/CommunityController.java、CommunityService.java |
| 通知 API-N-01～03 | 3 | GET /api/getReminder、POST /api/markRead、GET /api/unreadMessage | messaging/NotificationController.java、NotificationService.java |
| 私信 API-H-01～07 | 7 | POST /api/createChat、POST /api/chat/message、GET /api/chat/sessions、GET /api/chat/messages、GET /api/chat/globalSearch、POST /api/markSessionRead、GET /api/ws（WebSocket） | messaging/ChatController.java、ChatService.java、SocketHub.java |
| AI 会话 API-A-01～09 | 9 | POST/GET/PUT /api/ai/chat/sessions、DELETE /api/ai/chat/sessions/{sessionId}、POST/GET /api/ai/chat/sessions/{sessionId}/messages、POST /api/ai/chat/sessions/{sessionId}/stop、GET /api/ai/chat/test、GET /api/ai/chat/test-title | ai/AiController.java、AiSessionService.java、AiClient.java、AiStreams.java |
| 摘要 API-S-01～02 | 2 | POST /api/ai/{contentType}/{contentId}/summary、POST /api/document/{id}/summary/stream | ai/AiController.java、AiContentService.java、PdfText.java、AiStreams.java |
| 推荐 API-R-01 | 1 | GET /api/ai/{userId}/book-recommendations | ai/AiContentService.java、VectorStore.java、VectorIndexService.java |

### 第三批兼容性决策

- 帖子创建及文档关联、删除及评论/文档关联软删、点赞/收藏与计数、发表评论与帖子评论数更新均在事务内完成。点赞与收藏通过锁定资源行和原子计数避免并发漂移，取消保护计数下限。恢复软删收藏可复用旧唯一键记录，重新点赞可重新创建。帖子详情使用已有历史表记录 post 类型历史，附带文档仅显示公开资源；帖子列表 readCount 继续保留原值 0。删除帖子后保留已有收藏、点赞、历史及通知记录，相关列表过滤已删除帖子。
- DEF-07/08：点赞、收藏、评论、用户删评论统一核对 JWT 用户与请求身份。父评论必须同源，parentId=0 按无父评论处理。文档评论的按源查询与单条查看遵循文档可见性规则。管理员删除与普通用户删除评论继续返回 code=0 和 data={}。通知与主要业务写入同一事务，提交后发送 WebSocket 帧，离线或推送失败可从通知列表恢复。
- DEF-09/10：聊天会话按无序用户对查找，通过锁定双方用户行处理并发创建，已有会话返回原 ID；拒绝空 ID、自聊、无效用户、非参与者和 sessionId/receiverId 冲突。读取聊天历史返回读取前快照，并仅将本人收到的消息标记已读。主动标记必须为会话参与者。消息持久化与会话时间更新同事务，提交后向双方推送。WS 握手复用 JWT 验证及当前账户状态检查，保留每用户一个连接、原帧字段；保留跨域模式及 query token，生产 Origin 和会话撤销策略待确认。点赞、发消息、标记已读同时支持规格的表单和现有前端使用的 JSON。
- DEF-11/12：发送、读取、停止及删除 AI 会话严格校验归属，限制同一会话同时只有一个生成任务。用户消息入库标记 success，助手消息生成时创建占位记录，正常/失败/中止分别标记 success/failed/interrupted，并持久化部分回复及思考。SSE 仍输出 message、thinking、end/DONE；客户端断开、超时或 stop 会尝试终止上游读取。演示接口保持原公开路由，但取消固定 ID 80000 的测试消息写入；生产启用策略待确认。AI 服务连接失败使用通用业务错误或结束已启动的流。
- DEF-13：使用 COS SDK 读取当前配置桶内的 PDF（含该桶的完整 URL），避免将任意用户提供的视频/外部网址作为服务端下载地址。通过 PDFBox 清洗正文、按 80000 Unicode 码点截断；摘要 Redis key、JSON、SHA256 和 7 天 TTL 与 Go 一致，读取和写入缓存故障降级。保留摘要代码 0、二层 AI 历史 data 和各响应 ID 类型。
- DEF-14：按原 1152 维、HNSW/L2 和 ef=74 调用 Milvus SDK。缺少集合时惰性创建原规格集合及索引。有公开文档审批、修改、撤回后，异步按文档 ID 替换知识/书籍向量，PDF 使用 500 Unicode 码点、重叠 50、嵌入每批最多 20 的规则；只学习公开文档，RAG 检索结果回查文档 open 状态，书籍候选与模型重排严格限制为公开且 type=book 的初筛候选。兴趣向量使用最近 20 条历史中最多 10 本书的均值，保留阅读量冷启动及 Milvus/模型重排失败降级。向量库只支持有符号 INT64 文档 ID，超出范围的索引任务会失败并记录通用日志。
- 索引刷新使用有界进程内队列，异常时日志记录，暂无持久任务/自动重试与存量批量重建机制。已有 Go 数据、向量索引的关联一致性、跨存储故障重试、MySQL 实际软删唯一索引和 Milvus 服务器版本仍需阶段 5 验证。AI 文档正文获取限制为配置桶，存量外部 PDF 需要单独核验；旧状态及分类角色等前两批待确认项仍有效。

### 第三批测试与阶段 5 入口

- 最终确认（2026-12-18）：JDK 17、Maven 3.9.9 下执行 `mvn -B -ntp -o clean verify`，46 个主源文件编译成功，33 项测试全部通过（本批新增 9 项，之前 24 项），0 失败、0 错误、0 跳过，BUILD SUCCESS，已重新生成 `target/sse-library-back-java-0.1.0-SNAPSHOT.jar`。按规格逐条比对 HTTP 方法与路径，65 条 HTTP 路由及 1 条 WebSocket 路由均已覆盖。
- `RemainingModuleTest` 使用独立 H2 测试库、模拟 COS/Redis/模型/向量服务，覆盖帖子、收藏、评论、通知、私信、AI 会话与摘要推荐的路由和业务行为。WebSocket 使用随机本机端口上的真实 Spring WebSocket 握手、JWT 验证与文本帧收发，SSE 使用 MockMvc 异步输出验证事件与终止状态。
- `AiClientTest` 使用独立本机 HTTP 测试服务，验证 DashScope 聊天 JSON、SSE 增量输出、结束帧、嵌入批次与维度；`PdfTextTest` 使用测试 PDF 验证正文抽取、临时文件清理、Unicode 分片及截断。
- 实际联调前应确认 MySQL 中存在 `ai_sessions` 和 `ai_messages` 两张表（原 SQL 脚本未声明）。可在自己的 MySQL 客户端选择现有数据库，再执行 `SHOW TABLES LIKE 'ai_sessions';` 和 `SHOW TABLES LIKE 'ai_messages';` 检查是否存在。若缺表或字段不一致，先核对原 GORM 模型与实际库，再单独确定兼容的数据迁移方案。Java 启动采用 SQL 初始化 never。
- 按本文前面的步骤检查 local 配置中的 MySQL、Redis、SMTP、COS、Milvus 和 DashScope 连接信息。启动 Java local 服务后检查 /actuator/health/db 与 /actuator/health/redis，再从独立数据验证文档上传、审核、收藏、私信、AI 对话、停止和摘要。具体第三方网络行为、AI 调用额度、存量索引和真实数据库表结构尚未验收。
- 第三批结束时前端开发代理仍指向 Go 的 8080 端口，阶段 5 已修改为 Java 的 8081 端口并兼容 WebSocket。完成阶段 5 契约、真实服务及前端交互验收之后再进入阶段 6 部署。

### 2026-12-18 暂停检查点

第四阶段代码开发和隔离测试完成。测试进程与本机临时 HTTP/WS 服务已结束，未启动真实 local 业务服务。下次会话从阶段 5 开始，优先核验实际 MySQL 表及索引、真实 Redis/COS/Milvus/DashScope；进一步补测同一 COS 桶中视频链接引用其他文档 PDF 时的归属校验，避免通过视频摘要或向量学习跨文档访问文件。存量向量与数据库状态一致性、失败任务持久补偿及前端代理联调仍待办理。暂未部署。

## 第五阶段进度（2026-12-19）

### 真实环境核验

- 将原 Go 私有 `config/config.yml` 的 MySQL、Redis、SMTP、COS、Milvus 和 DashScope 配置映射到 Java 私有 `config/application-local.yml`。此文件已在 .gitignore 中忽略，真实密码与密钥未写入源码或 README，保留原 Java 独立 JWT 密钥。
- 本机 MySQL 8.0.40 已连接，14 张版本化业务表和 2 张 AI 表全部存在，所需字段齐全。实际 `view_histories` 缺少规格中的唯一索引；实际 `post_likes.deleted_at` 为 NOT NULL、默认 CURRENT_TIMESTAMP。已调整 Java 业务适配此差异，无需改表。当前活跃历史组合和无序聊天会话组合均无重复，帖子点赞关系与计数无不一致。
- Docker Desktop 原已停止，恢复现有 sse-redis、milvus-etcd、milvus-minio、milvus-standalone 容器。Redis PING 及真实应用健康检查通过。
- Milvus Server 版本 2.6.13，两张现有集合字段和 1152 维配置正确。使用独立临时集合分别验证知识库及书籍索引真实写入、搜索、删除，测试集合已清理。Java SDK 2.4.11 的本次操作兼容性得到验证。
- SMTP 真实连接和认证成功；未发送邮件，验证码实际投递还需单独验收。
- DashScope 以虚构短文本分别成功调用聊天、1152 维嵌入和 SSE 流式输出（收到增量文本并正常结束）。这些结果仅证明测试时的配置、模型及额度可用，后续仍可能变化。
- COS SDK 原自定义 endpoint suffix 拼接缺少 cos 和 region，已修正并增加单元断言。修正后实际服务返回 HTTP 451、UnavailableForLegalReasons，上传验证受阻；独立探针的测试对象清理请求成功。下一次先在腾讯云 COS 控制台检查对应存储桶和账户的服务状态、访问提示及权限，用虚构小文件手动核实上传能力，必要时凭错误码咨询服务商。具体原因尚未确定。

### 兼容性和联调修复

- `ViewHistoryRepository` 事务内锁定用户行，以锁定查询查找已有历史，首次插入、重复刷新、软删恢复及历史重复记录整理均不依赖唯一索引。新增无唯一索引的并发首次浏览回归测试。
- `CommunityService` 通过 JDBC 元数据识别点赞表的 deleted_at 可空性。可空表沿用活跃软删除语义；非空实际表按关联是否存在判断，取消点赞仍硬删除。实际表结构及原有数据未修改。
- AI 摘要和 PDF 学习仅允许系统文件类型 book/file；video 即使链接指向本桶的其他 PDF，也不能提供给 PDF 提取、学习或从旧向量中取出。RAG 命中回查公开文件类型与 PDF URL，推荐兴趣历史只采用仍公开的书籍。新增摘要、RAG 和异步索引安全回归测试。
- 前端 `vite.config.ts` 默认代理 Java 8081，支持 `SSE_BACKEND_TARGET` 环境变量切换后端；`VITE_API_BASE_URL=/api`，HTTP、SSE、WebSocket 统一使用同源代理，WebSocket 不再硬编码 Go 8080。完善账号/管理员资料的 FormData 请求、找回密码调用和原接口响应类型；修复已有 TypeScript 类型及模拟数据错误、清除注册表单明文日志。类型缓存移动到已忽略的 .cache 目录。

### 已验证结果

- 后端 `mvn -B -ntp -o verify` 编译及可执行 JAR 打包成功，**36 项自动化测试全部通过**，0 失败、0 错误、0 跳过。较昨天新增 3 项测试。
- 前端 `npm.cmd run build` 完成 vue-tsc 类型检查及 Vite 生产构建，生成 dist；构建仅报告既有 CSS 注释及较大 chunk 警告。
- 使用真实 MySQL 临时独立测试 schema，只复制 16 张表结构并写入虚构测试账号及资源；另选空闲 Redis 逻辑库。实际打包 Java 服务与 Vite 开发代理通过 **60 次 HTTP 请求**（52 个不同方法/请求路径组合），涉及登录、个人资料、分类课程、文档与标签、真实历史去重、收藏与复收、帖子点赞评论、通知、私信、AI 会话 CRUD 等。真实 WebSocket 通过代理握手并收到私信帧。真实模型调用单独使用虚构文本验证，隔离业务测试不调用真实模型、真实业务向量或邮箱。
- 每轮结束均清理独立 MySQL 测试 schema 及临时 Redis 测试缓存，检查剩余临时 MySQL schema 数量为 0；真实业务库只读检查。真实 COS 上传受服务限制、实际验证码邮件投递以及浏览器页面交互尚未验收（浏览器访问宿主不可用，原生窗口状态获取连续超时）。

### 本次暂停检查点

第五阶段首次联调完成时，后端与前端代码、36 项测试及构建产物已保存。真实服务探针和临时 Java/Vite 测试进程已经结束；启动的 Docker Desktop 及 Redis/Milvus 现有容器仍运行。此后用户决定切换至个人 QQ 邮箱及阿里云 OSS，最新检查点见下文。暂不进入第六阶段部署。

需要手动浏览器联调时，可先确保 MySQL 与 Redis/Milvus 已启动。在 Java 根目录执行上述 local 启动命令，在前端根目录执行 `npm.cmd run dev`，访问 http://127.0.0.1:5173，重新登录。实际文件上传需完成下文 OSS 配置。

### 个人服务账号切换

用户确认原 Go 后端的邮件、COS 和模型服务使用了其他项目成员的账号。Java 私有 `config/application-local.yml` 已配置个人 QQ 邮箱的 SMTP 用户名及发件地址，并清除原成员的 SMTP 密码、COS 存储桶及密钥、DashScope API Key。历史联通测试仅代表当时的服务配置，个人服务需重新验证。

#### QQ 邮箱配置

1. 登录 [QQ 邮箱](https://mail.qq.com/)，进入设置的账户或 POP3/IMAP/SMTP 服务页面。
2. 开启 SMTP 服务，根据页面提示完成安全验证并生成授权码。
3. 在本机私有 `config/application-local.yml` 中填写 `spring.mail.password`。现有用户名、发件地址、`smtp.qq.com`、465 端口及 SSL 已配置。

#### 阿里云 OSS 配置

1. 登录 [OSS 控制台](https://oss.console.aliyun.com/)，开通 OSS 并创建标准存储类型、读写权限为私有的 Bucket（存储桶）。开启阻止公共访问。选择地域，记录 Bucket 名称、地域 ID，例如 `cn-hangzhou`。[创建存储桶指南](https://help.aliyun.com/zh/oss/user-guide/create-a-bucket-4/)
2. 在 [RAM 控制台](https://ram.console.aliyun.com/) 新建供 Java 后端使用的 RAM 用户，创建 AccessKey。为该用户添加自定义权限策略，限定 `oss:GetObject`、`oss:PutObject`、`oss:DeleteObject` 三个权限及指定 Bucket 内对象。示例策略中的 `YOUR_BUCKET` 替换为实际桶名。[RAM 权限策略说明](https://help.aliyun.com/zh/oss/user-guide/ram-policy/)

   ```json
   {
     "Version": "1",
     "Statement": [
       {
         "Effect": "Allow",
         "Action": ["oss:GetObject", "oss:PutObject", "oss:DeleteObject"],
         "Resource": "acs:oss:*:*:YOUR_BUCKET/*"
       }
     ]
   }
   ```

3. 编辑私有 `config/application-local.yml` 中现有 `library.oss` 段，填入 Bucket 名称、地域 ID、AccessKey ID、AccessKey Secret。`endpoint` 可留空，自动使用该地域的 HTTPS 公网域名。`read-url-expiration` 默认为 `1h`。

   ```yaml
   library:
     oss:
       bucket-name: "YOUR_BUCKET"
       region: "cn-hangzhou"
       endpoint: ""
       access-key-id: ""
       access-key-secret: ""
       read-url-expiration: 1h
   ```

4. 在 Bucket 的数据安全、跨域设置中创建规则，来源填入 `http://localhost:5173` 和 `http://127.0.0.1:5173`，允许 Methods 选择 GET、HEAD，允许 Headers 填 `*`，开启返回 Vary: Origin。前端 PDF 预览使用 fetch，需要该规则。部署时再添加正式站点的来源。[配置 CORS 规则指南](https://help.aliyun.com/zh/oss/user-guide/configure-cross-origin-resource-sharing/)

#### 存储适配与兼容性调整

- Java 已改用 `storage/OssStorage.java` 和 OSS SDK V4 签名，头像、封面、主文件继续使用原对象 key 目录格式。数据库保存对象 key，响应中的头像、封面和主文件地址为默认一小时有效的 HTTPS 预签名 URL。外部视频地址继续直接返回，PDF 文本读取限于当前 Bucket 的 `files/` 对象。
- 文档详情保留 `URL`，新增可选 `downloadURL` 用于包含附件响应头的签名地址。前端资料下载优先使用此地址，兼容原 Go 接口的下载逻辑。链接过期后刷新详情页可获得新地址。
- 新 Bucket 中的历史文件需要在取得原资源使用授权后迁移相应对象，或重新上传测试资源。旧 COS 的完整外部地址继续按原值返回。原数据库表结构无需调整。
- 在个人阿里云百炼账号创建与接入地域匹配的 API Key，填入 `library.dashscope.api-key`；按控制台确认模型名称、额度、接入域名与 1152 维嵌入支持情况。[百炼 API Key 获取指南](https://help.aliyun.com/zh/model-studio/get-api-key)。真实密钥只填写到本机已忽略的配置文件中。

#### 本次验证与后续安排

- JDK 17 执行 `mvn -B -ntp -o clean verify` 成功，全部 37 项自动化测试通过，0 失败、0 错误、0 跳过，66 条已迁移接口继续保留。新增 OSS V4 签名、URL 编码、附件下载签名和未配置时的行为测试，更新用户及文档详情响应断言。已重新打包可执行 JAR，确认包含 OSS SDK 且不再包含腾讯云 COS SDK。
- 前端执行 `npm.cmd run build` 成功，资料详情下载逻辑已适配 OSS。保留已有 CSS 注释及打包体积警告。
- 本机私有配置已核对，个人 QQ 邮箱的 SMTP 授权码已填写，待验证认证及实际投递；OSS Bucket 及其个人 AccessKey、DashScope API Key 尚待填写。本次自动化测试仅使用隔离数据库与虚构云存储凭据。真实 OSS 上传/读取/删除、PDF 浏览器预览及个人模型调用待完成配置后验收。
- 下一批先验收个人邮件、OSS 文件上传、下载及浏览器实际操作，再核对存量向量索引一致性、失败任务补偿和部署准备工作。

- 最新状态复查：使用 Java 私有配置中的连接信息通过 MySQL 客户端完成真实认证及只读查询，服务端版本为 8.0.40，目标库仍存在 16 张表。此轮用户决定暂缓对象存储选型，先确认整体迁移进度。阶段 5 可继续 QQ 邮箱验收和不依赖 OSS 的前后端页面联调。

#### 阿里云服务接入交接

当前开发者的百炼免费额度已用完，由团队其他成员准备有可用额度或经授权付费的阿里云服务。OSS 需要一个标准、本地冗余、私有 Bucket 及限定该桶对象读写删除权限的 RAM AccessKey，按上文配置跨域规则。使用中国香港地域时，地域 ID 为 `cn-hongkong`。百炼需要对应华北2（北京）区域的 API Key，以及可用的对话模型和支持 1152 维、独立多模态向量的嵌入模型。优先核对 `qwen3.8-flash`（对话）及 `tongyi-embedding-vision-plus`（嵌入）的调用资格和剩余额度。其他满足接口要求的模型也可使用，切换嵌入模型后需验证和重建相应向量索引。所有实际凭据通过私有 `config/application-local.yml` 或环境变量配置。
