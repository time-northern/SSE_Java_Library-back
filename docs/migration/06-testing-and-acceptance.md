# 测试与验收规格

## 当前 Go 基线验证

工作区检查未发现任何 `*_test.go`、测试数据、前端或端到端脚本。现有 /api/ai/chat/test 与 /api/ai/chat/test-title 属于运行演示，会调用真实 AI 服务，前者还可能写数据库，不能视为自动化测试。

2026-12-18 在当前 Windows 环境进行下列验证，Go 为 go1.24.5 windows/amd64。构建缓存及验证程序位于系统临时目录，项目业务代码未修改。

| 命令/行为 | 实际结果 |
|---|---|
| `go test ./...` | 退出1，utils/COSUtil.go:59 的 `log.Fatalf(err.Error())` 触发 vet “non-constant format string in call to log.Fatalf”；其余包 no test files |
| `go test -vet=off ./...` | 全部11个包通过编译，均 no test files；没有执行已有测试用例 |
| `go build -o <临时路径>/sse-migration-check.exe .` | 退出0，构建成功 |
| 临时 httptest 调用 SetupRouter | 正常实例化，注册路由数66（与源码盘点相同）；以下10个探测通过 |
| 临时纯函数及认证检查 | 10 项通过，详情见下段 |

临时 HTTP 探测输入与结果：POST /api/login {}→400；POST /api/register 缺字段→400；POST /api/VCode {}→400；PUT /api/Password {}→400；GET /api/ws 无token→401；GET /api/documents 无token→401；GET /api/admin/usersList Authorization格式错误→401；GET /api/documents Bearer invalid→401；OPTIONS /api/documents→200；GET /api/unknown→404。以上响应均观察到反射测试 Origin 的 CORS header。

另外实际验证了 JWT 签发、JWT 声明往返解析、普通角色调用管理员 API 返回403、6位数字验证码格式、PDF文本清洗、501个Unicode码点分块为500与51、空文本分块为空、带 query 的大写 .PDF 后缀判断、Unicode 摘要截断及 SHA-256 固定散列，共10项全部通过。相关函数为 JWTUtil.GenerateToken/ParseToken、RedisUtil.GenerateVerificationCode、RAGUtil.CleanText/ChunkText、summarySourceText.DocumentURLPathLooksLikePDF/TruncateRunesForSummary、aiSummaryCache.HashSourceText 与 AdminCheckMiddleware。验证程序不打印生成的JWT或验证码。

Go telemetry 创建用户目录 token 文件出现 Access is denied，未阻止关闭 Vet 的测试和构建。为避免改动原数据或消耗实际外部服务，未以本地真实配置启动 main（启动即连接 MySQL、Redis、SMTP、Milvus，并可能创建向量集合），当前缺少确认可写的隔离服务实例、测试数据库及替身接口。以下完整业务用例均为根据源码提出的迁移规格，尚未执行端到端验证。无真实配置值、令牌、邮件、云文件或生产 DB 操作记录留在规格中。

### 规格交付静态复核

- 从 router/router.go 提取分组前缀、HTTP 方法、路径、handler，与 04 的接口主表逐项匹配，66/66，无缺失或多余路由，66 个 API-ID 唯一。
- SQL CREATE TABLE 数量14，models 文件16（包含2个 AI 模型），与 03 对照一致。99 个 Go 文件按 07 的源文件清单归入模块或共享层。
- 共50项 FR（含跨模块要求）、39项 BR、49项 TC、18组 DEF、10项 Q；编号定义及引用逐项检查，未发现未定义的独立标识。00 的文档链接全部可解析。
- `git diff` 无原有跟踪文件改动，`git status --short` 仅新增 docs/，当前工作区的原始 Go、SQL、配置及既有文档保持原样。

## 统一测试夹具与判定

使用隔离 MySQL、Redis、测试对象存储、SMTP 捕获器、Milvus、可控 Chat/Embedding 替身。初始化普通用户 A/B/C、管理员 M、禁用用户 X；分类根 K、子 K1、孙 K2、独立课程 L；文档 D1=open book (A 上传，分类K1)，D2=pending file (B)，D3=closed book，D4=open video；帖子 P1（A，关联 D1）、P2（B）、评论与双人会话按每例独立创建。ID 均使用夹具生成值。使用占位 email、password、token、PDF，不使用真实凭据。所有请求检查 HTTP、业务 code、data 结构、数据库副作用、必要的外部调用，并使失败注入可控。

表中“原行为”用于兼容基线；“缺陷回归”用于明确缺陷及对应改进验收，必须由 07 决策选择目标，禁止自动把错误授权和不一致当作迁移要求。

## 功能用例

### 账号用户

| ID（需求/规则） | 输入与前置 | 期望及异常断言 |
|---|---|---|
| TC-U-01 FR-U-01/BR-U-01 | 新邮箱 register，已有 active 邮箱 reset-password；固定 Redis 时钟+邮件捕获 | 成功200，邮件6数字，Redis TTL 约300s，重复发送覆盖；已注册 register 422、未注册 reset 404、非法用途/邮箱400，Redis/SMTP 故障500；错误码不消费、5min后失效 |
| TC-U-02 FR-U-02/BR-U-02 | 有效注册码、用户名长度3/20、密码6/20、非空头像；再试重复用户名、空头像、错误码、长度2/21 | 成功 UserBrief、role=user/status=active，hash 验证通过、头像 key存在、验证码被消费；重复用户名/错误码/长度400，缺头像原500；失败对象残留和重复消费为缺陷回归 |
| TC-U-03 FR-U-03/BR-U-03 | A 正确/错误密码、X、未知邮箱、缺/坏/过期 token；普通 token 请求 admin | 登录正确返回 token/user，HS256 claims/24h 校验；错误401、admin403。实际角色与 token 不一致及密码修改后旧token待确认 |
| TC-U-04 FR-U-04/BR-U-02 | A reset-password码、新密码6～20；尝试 register 码、已用码、无效邮箱、DB失败 | 成功后旧密码401、新密码200，码删除；错误/过期400，Redis/DB 500；禁止缺失目标误创建账户（缺陷回归） |
| TC-U-05 FR-U-05/BR-U-04 | A 本人主页，收藏D1和最近浏览，访问B；修改单字段/无变更/重复用户名邮箱/替换头像 | 主页基本信息、收藏及历史更新顺序，空[]；非本人401；可选字段保持未改，重复422，无变更200 null，COS故障500；密码hash暴露/修改邮箱不验证及 path 错配为缺陷回归 |
| TC-U-06 FR-U-06/BR-U-05 | 模糊名、具体ID、两条件不交集、无条件 | 匹配 active，AND 结果；无条件包含 disabled 为原行为，空结果 null；检查普通用户可见字段策略 |
| TC-U-07 FR-U-07/BR-U-05 | M 禁用/启用 A，列表；A 调管理员、非法status、不存在ID | 200更新，重新启用后恢复登录，所有非删用户可查；403/400/404；验证旧token策略 |

### 文档与分类

| ID（需求/规则） | 输入与前置 | 期望及异常断言 |
|---|---|---|
| TC-D-01 FR-D-01/BR-D-01 | A 向 K1 上传文件 1 byte、160MiB、超限1 byte、零字节，视频链接、可选标签/作者；不存在分类或用户 | 成功 pending、计数0、默认佚名、存在标签关系、对象路径；400大小非法，404用户/分类、重复标签导致事务失败500；异步学习独立；验证无文件/非法type/冒用上传者现有缺陷和修复 |
| TC-D-02 FR-D-02/BR-D-02 | M 将 D2 open，再 closed，列出全部状态；普通用户调用 admin | 正常变更后公开列表相应进入/退出，管理员列表包含非open，普通403；不存在404；任意字符串及旧 audit/close/withdraw 数据映射待确认 |
| TC-D-03 FR-D-03/BR-D-03 | A 分别改名称、tags=["x","y"]、tags=[]、坏JSON、替换文件/链接；请求未带categoryId；B修改A资源 | 元数据改不重审，文件变更pending，标签原子替换；400坏JSON，失败回滚；旧对象及向量更新失败场景，越权和空分类目录缺陷回归 |
| TC-D-04 FR-D-04/BR-D-02 | A撤回自己的 open/pending/closed/withdrawn；B撤回A且 userId=B，A请求userId=B；A浏览上传清单 | 原行为全部状态能撤回、文件保留，403非拥有/401非本人；清单含撤回项，不对他人公开 |
| TC-D-05 FR-D-05/FR-F-04/BR-D-04 | A首次、重复访问D1、P1，访问不存在/非open文档 | 文档详情readCounts每次+1、历史一条且时间更新（等待异步），帖子只记历史；404 D不存在；非open 详情原200，后续权限策略；并发计数不得丢失 |
| TC-D-06 FR-D-06/BR-D-05 | 各字段key、未知 typeOfKey、组合category/type/year、type=null，分类K含K1/K2、is_suggest=true | 仅open未删，搜索分类精确且标签去重；列表K含K1但不含K2，分类优先于推荐；无分类推荐最多10，普通按时间；不存在搜索分类404；空列表差异；组装失败搜索500/列表跳过 |
| TC-C-01 FR-C-01/BR-C-01 | K→K1→K2，各有 open/closed 文档，孤儿分类 | 树层级正确，计数与浏览量包含所有后代open，仅单条递归详情；父缺失作为根，空字段省略；统计失败500 |
| TC-C-02 FR-C-02/BR-C-02 | 无name、仅课程L命中、普通分类K命中、仅文档名命中、无匹配 | 无name全树，纯课程平铺，普通/文档匹配补祖先及直接子，空[]；深层结果依据BR-C-02 |
| TC-C-03 FR-C-03/BR-C-03 | name重复、长度51、未给isCourse、false、父级不存在、改 parentId=0、非法isCourse、删名 | 创建有效、400参数/父不存在、422重复，修改根为nil，布尔兼容、按名软删、Redis失效；普通权限、子类残留、自环与循环为缺陷回归 |
| TC-C-04 FR-C-04/BR-C-04 | 固定当前时间、R100 F0 P0 days10，多个分类与近期/旧更新；count=1/非法/0 | score1.5，排序降序，近期集合优先，无近期全量；count默认10，Redis缺失触发重算，查询失败200[]；分类写后重建 |

### 帖子、收藏、评论

| ID（需求/规则） | 输入与前置 | 期望及异常断言 |
|---|---|---|
| TC-P-01 FR-P-01/BR-P-01 | A发帖关联D1/D2；不存在文档/重复ID；senderId=B、空标题内容 | 200 postId及两关联（D2可关联但不展示）；关系失败整事务回滚500，冒用401，空400 |
| TC-P-02 FR-P-02/BR-P-02 | 关键词命中标题/正文，order=time/hot/未知；读含D1/D2详情 | 默认created_at DESC，hot按收藏量；详情只公开文档D1、类别数字字符串；readCount 0 原行为、历史异步；不存在原500 |
| TC-P-03 FR-P-03/BR-P-03 | B点赞P1，重复，查询状态、取消两次、A自点赞；不存在postId | 计数+1、关系唯一，非本人通知；重复400，取消硬删减一、未点赞400，重新点赞成功；不存在先插关系缺陷回归 |
| TC-P-04 FR-P-04/BR-P-02 | A收藏P2且发布P1，访问 A/B 路径 | 两列表正确，空[]，查他人401，缺用户404 |
| TC-P-05 FR-P-05/BR-P-04 | A删P1（已有评论/关联/点赞/收藏）；B删除；注入关系删除失败 | 403非作者、成功软删帖子/评论/关联，同事务回滚；剩余点赞/收藏/历史/通知为原行为及清理决策 |
| TC-F-01 FR-F-01/BR-F-01 | B收藏D1/P1、再次收藏、收藏D2、非法资源type、伪造userId | 成功关系/计数/同类列表，非本人通知；重复/不存在/非法type原500，非open403，冒用401；验证事务回滚 |
| TC-F-02 FR-F-02/BR-F-02 | B已收藏D1，D1变closed后取消；帖子取消；未收藏取消、取消后重收 | 两类计数回落且关系软删、同类清单更新；未收藏原500；复收唯一索引和计数下溢缺陷回归 |
| TC-F-03 FR-F-03/BR-F-02 | 已收藏和未收藏、不同资源同ID、type省略/非法 | judgement true/false，document默认，类型隔离、非法400、非本人401 |
| TC-M-01 FR-M-01/04/BR-M-01 | B评论D1/P1，C回复B，A自评论；跨资源父ID、不存在父、非open、用户名不匹配 | 平铺倒序、父关系、帖子计数+1、非自身资源/父作者各通知，不同源400、资源404/403、用户名400；冒用commenter缺陷回归 |
| TC-M-02 FR-M-02/BR-M-02 | 按post/document读取、单条、用户、管理员；删除源/用户或软删评论 | 正确类型、空[]、状态和缺失关联字段，404资源或评论不存在，普通admin403；他人用户评论原可查 |
| TC-M-03 FR-M-03/BR-M-03 | A删自己的评论，M删他人，comment_id别名，B冒用/省略userId删A；父有子 | 成功code0 data={}、软删单条，计数≥0、子保留；不存在404；原授权缺陷应通过修复回归，注入删除失败验证计数一致性 |

### 消息、提醒

| ID（需求/规则） | 输入与前置 | 期望及异常断言 |
|---|---|---|
| TC-H-01 FR-H-01/BR-H-01 | A/B 创建，A/B 反向再建，同人、缺ID、B不存在 | 新建会话含双方、空末消息/时间、未读0；原重复调用可能ID0、缺参数panic；修复后相同无序用户对唯一有效会话 |
| TC-H-02 FR-H-02/BR-H-02 | A以receiverId首次发B，后按sessionId连续发，C向该session发；两ID冲突；空内容/自发 | DB unread、会话时间更新，响应字符串ID，两边在线收到WS；C403，空/自发400，离线仍成功；同时两个ID时目标冲突缺陷回归 |
| TC-H-03 FR-H-03/BR-H-03 | AB/AC 会话不同时间，B给A两条未读；A取列表、历史、搜索重复关键字，C读AB | 列表最近活动排序、未读2，历史时间正序、原返回更新前状态但DB全read；C401；搜索按会话匹配数和最新示例排序，空[] |
| TC-H-04 FR-H-04/BR-H-04 | A标记AB，C请求AB，模拟DB失败 | 原仅改非当前发送人、成功无数据；越权/失败被忽略为缺陷回归，修复后权限与真实失败状态一致 |
| TC-H-05 FR-H-05/BR-H-05 | 合法/无效握手；A两设备连接、B发送、A断线/队满 | 101/401；新连接替换、旧注销不删新，文本帧键类型正确；断线消息通过HTTP恢复；并发连接变更不得panic |
| TC-N-01 FR-N-01/BR-N-01 | B点赞/收藏/评论 A 资源，回复C，A自操作，离线、通知写入错误 | 仅非自己相应通知，多接收者规则；持久未读且在线推送，主操作对通知失败保持提交；失败不应推零ID伪通知（缺陷回归） |
| TC-N-02 FR-N-02/BR-N-02 | A查询通知后读、重复标记、B标记A通知；不存在/0 | 全部时间倒序，isRead=true 幂等，非本人404，ID0 400 |
| TC-N-03 FR-N-03/BR-N-02 | A两条来自他人未读消息、本人未读发送、三条提醒两未读；Type=message/reminder/unknown | 分别2和2，自己消息不计，非法500，id不匹配400；已读后计数减少 |

### AI、摘要、推荐

| ID（需求/规则） | 输入与前置 | 期望及异常断言 |
|---|---|---|
| TC-A-01 FR-A-01/BR-A-01 | A 建/列/改/删会话，B尝试；已有消息会话删除 | 新对话标题、lasttime null，新标题更新、列表updated_at DESC；删除消息+会话原子软删，B401，不存在404（列表返回[]） |
| TC-A-02 FR-A-02/BR-A-02/03 | 模型返回标题、历史有连续user/assistant，mock向量与3段参考，SSE内容及思考，isThink true/false | 首问标题只在默认&空历史时更新；原问题入库，送给模型上下文交替、增强最新问题；按序 SSE message/thinking/end，保存聚合结果；关闭思考不保存思考；标题故障500、嵌入失败降级；终态 generating缺陷回归 |
| TC-A-03 FR-A-03/BR-A-04 | 持续流中 stop，已结束再 stop，B尝试A会话，断开客户端，同时两请求 | 有任务取消并保留部分内容，返回messageId/status；无任务404且原可能改旧消息；历史双data及串ID；归属校验、正确终态、并发取消释放为缺陷回归 |
| TC-A-04 FR-A-04/BR-A-05 | 可读 PDF 501个Unicode字符、空PDF、扫描PDF、HTTP404、21个片段、Embedding返回错误 | 2片500/51，批≤20且向量1152，成功写 file_id/内容/向量；空/下载/嵌入失败不插向量不影响上传；修改/撤回/非公开索引泄露缺陷回归 |
| TC-A-05 FR-A-05/BR-A-06 | 对演示端点使用固定模型、数据库夹具 | title裸JSON，SSE固定问题且思考开启，尝试写固定会话80000；生产开放性决策，禁用真实模型调用 |
| TC-S-01 FR-S-01/BR-S-01 | open PDF、非open拥有者/admin/他人、post；同内容重复/改正文/强制regenerate/Redis故障 | 首次fromcache=false、相同hash命中同ID true、新正文/强制生成false、TTL7d、code0；非授权403，非pdf/空400，下载502，模型500；Redis故障仍成功模型生成；80000码点边界 |
| TC-S-02 FR-S-02/BR-S-02 | 与上相同文档、两种链接（COS key/完整 URL）、isThink true | 访问规则一致，合法PDF SSE message/end及可选thinking，无会话/缓存；原 COS key 可能502；修复后用统一 URL 和提取，非PDF400、无正文400 |
| TC-R-01 FR-R-01/BR-R-01 | 无历史、有20条文档历史含11本书，mock 1152维向量及 top10 IDs；path=B token=A | 冷启动公开book top10；有历史最多10本、向量均值、top10；path值不影响本人查询，模型逗号ID顺序与去重，详情只open；无候选[] |
| TC-R-02 FR-R-01/BR-R-01 | 向量检索失败、嵌入错误、LLM错误/空/非候选数字/重复/关闭资源 ID | 搜索失败回热门、嵌入错误500、LLM失败或解析空回初筛；过滤非open，结果全空回退初筛；非候选及非book可混入为缺陷回归 |

## 集成、并发和跨实现一致性

| ID | 场景与验收 |
|---|---|
| TC-X-01 FR-X-02 | 并发同一用户收藏/点赞、两用户读同文档、重复验证码、双向建会话、评论新增/删除。验证唯一性、计数与关系相等、无负数、事务在写入/标签/计数步骤故障回滚、无重复会话；对 COS/向量/通知故障记录原提交副作用并验证批准的补偿策略。 |
| TC-X-02 FR-X-01 | 未登录全部保护路由401、普通admin路由403、JWT伪造/过期拒绝；跨用户上传/修改、评论、聊天读取与已读、AI提问/取消、非公开摘要等逐项权限矩阵。基线与安全修复制定明确差异。 |
| TC-X-03 FR-X-03 | HTTP发送→DB→WS双方/离线恢复；收藏评论点赞→通知→已读→未读数变化；AI send→SSE→stop/断开→历史，检查无任务或连接泄漏及数据一致。 |
| TC-X-04 FR-X-04 | 不含真实凭据的配置启动、MySQL/Redis/Milvus缺失错误、SMTP/COS/AI故障注入，检查错误响应/日志不披露密码、验证码、密钥与敏感正文；验证存量 ID、bcrypt/JWT兼容策略及软删数据。 |

## 新旧行为对比方案与最终验收

1. 在隔离环境重建实际确认的旧 schema（包括 AI 表），导入相同夹具及固定时钟。对旧 Go 和后续 Java 按 API-ID、TC-ID 执行独立请求序列。将自动生成 ID、真实时间与随机验证码按映射归一化，校验 HTTP code、字段名、布尔/数字/字符串类型、null/[]、排序和响应数据；真实业务数据保留检查。
2. SSE 与 WS 按事件类型、顺序、终止、累计文本、消息 ID 及持久化对照，模拟上游分块、错误、EOF、中止和断线。模拟 AI/嵌入确定性输出检验协议、提示词相关内容和推荐算法，不比较随机生成模型逐字一致性。摘要 hash/TTL、热度公式、向量维度与检索过滤单独验证。
3. 每次用例对比前后 SQL 行数、状态、关联、软删除、计数及 Redis/COS/Milvus 内容；对异步结果使用有限时间轮询而非固定等待。失败注入验证事务和一致性。
4. 全部66条路由必须具有契约对照与用例覆盖；FR 编号、BR 编号均可回溯到 TC，管理员/本人权限和主要异常通过。已知缺陷不计作必须兼容的行为，已批准修复需有回归测试和差异记录。Q 项在受影响模块开发前达成决策。
5. Java 后续项目通过构建及全部自动化测试，必要第三方连接在隔离环境集成通过；完成数据迁移演练及实际客户端兼容验证后才能判定整体迁移验收完成。无量化性能基线，需在部署目标确认后另行制定。
