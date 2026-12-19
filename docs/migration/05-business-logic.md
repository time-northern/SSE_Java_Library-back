# 核心业务规则与处理流程

本章以当前可执行源码为基线，关联 FR/API/TC 编号与具体函数。缺陷标记 DEF 和待确认 Q 见 07。业务行为应在后续实现验收，存在安全性、并发及数据缺陷的分支作为修复决策依据。

## BR-U 账号与身份

### BR-U-01 验证码（FR-U-01）

依据 controllers/VCodeController.go SendVerificationCode、dao/userDao.go GetUserByEmail、utils/RedisUtil.go、utils/EmailUtil.go SendVerificationEmail。

1. 校验邮箱和用途。reset-password 查 active 用户，任何查询错误按邮箱未授权/404；register 查活跃用户成功则 422，其他查询错误也允许继续；用途不符 400。
2. 产生六位数字字符串（可能前导零），按用途和邮箱组成 Redis key，有效 5 分钟。重复请求覆盖旧码。Redis 写失败返回 500，不发邮件。
3. 同步发邮件，主体含验证码及 5 分钟有效说明，使用固定 SMTP 地址及配置认证。邮件发送失败返回 500；已写验证码仍在缓存。SMTP DATA 接收成功后 Quit 错误忽略。
4. 校验时 GET：不存在/过期或不相等返回 false，Redis 错误返回错误；相等时 DEL 然后 true（DEL 错误未处理、GET/DEL 非原子）。验证码不匹配时可重新输入，没有尝试次数/发送频率限制。注册/重置码相互独立。

### BR-U-02 注册、重置（FR-U-02/04）

- RegisterUser 先绑定注册 DTO，查 active 同名用户名，已有则 400；非未找到的错误 500。接着上传非空头像，再检查 register 验证码，随后 bcrypt 默认 cost 散列密码并创建用户，角色 user、状态 active。验证码消耗发生在数据库写之前；头像上传也早于验证码验证，无事务补偿。邮箱唯一性依赖验证码申请及 DB 唯一索引。用户名/邮箱唯一性与禁用用户过滤冲突（DEF-01/02）。
- ChangePassword 按邮箱查 active 用户但忽略 err，尝试判断 disabled，校验 reset-password 验证码，散列新密码并 Save 用户。缺少有效目标用户时可能 Save 零值用户，准确运行效果取决于 DB。成功码只可用一次（前述并发问题）。
- 依据 controllers/userController.go RegisterUser、ChangePassword，dto/userDTO.go RegisterDTO、ChangePasswordDTO，dao/userDao.go CreateUser/UpdateUser，utils/COSUtil.go UploadAvatar。

### BR-U-03 登录与授权（FR-U-03）

仅 active、未软删除的邮箱账户允许登录，bcrypt 校验失败 401；成功签 HS256 JWT，claims 有 user_id、username、role、iss=sse-library、iat、nbf、exp（签发后24h）。AuthMiddleware 要求 Bearer 大小写及空格，解析后塞入请求上下文；AdminCheckMiddleware 检查 role==admin。登录状态基于 token，现有 token 不会因密码、用户名、角色、账号状态更新而失效；无刷新/登出接口。代码硬编码 secret，ParseToken 未显式限制签名算法或要求 issuer。WebSocket 单独 query token 验证。依据 utils/JWTUtil.go GenerateToken/ParseToken、middlewares/*.go、controllers/userController.go Login。

### BR-U-04 个人主页与资料（FR-U-05）

GetProfile 比对 path ID 与 JWT，本人存在才查收藏文档及文档历史（updated_at DESC），历史 JOIN 未过滤 history 软删、收藏/历史均未过滤文档非 open 状态；组装 InfoBrief 分类名和 COS 链接，空集合固定 []。HomepageResponse 返回 password hash（DEF-01）。ModifyInfo 使用 JWT ID（忽略 path），可选字段仅有变化时更新；用户名/邮箱查 active 重复用户，重复 422，缺少注册时长度/格式/邮箱验证。非空新头像先删除旧对象再上传；没有变更成功 data=null；Save 失败时文件变化已发生。依据 controllers/userProfileController.go、dao/userProfileDao.go、dao/favoriteDao.go、response/userResponse.go。

### BR-U-05 搜索与管理（FR-U-06/07）

SearchUsers 非空用户名 LIKE 或非零 userId 精确查询，二者 AND；每个条件同时加 active；都未提供时不加 active 过滤。GetUsersList 查询所有未删除用户，无搜索分页。管理员记录查找不限制 active，status 仅允许 active/disabled，可修改任何用户包括本人；不撤销 token。依据 dao/userDao.go SearchUsers/AdminGetUserByID/GetUsersList、controllers/adminUserController.go。

## BR-D 文档与浏览

### BR-D-01 上传与标签（FR-D-01）

依据 controllers/uploadController.go UploadDocument/bindAndValidateRequest/validateFileSize、dao/documentDao.go CreateDocumentWithTx、utils/COSUtil.go。

1. 解析 multipart/form，required 字段见 API-D-01；如果有 file 要求 0<size≤10<<24=167772160 字节（160 MiB），未提供 file 时不校验，封面也无大小限制。type 不做枚举、file/videoURL/ISBN 不做条件必填或 MIME 校验。
2. 获取分类（非零不存在 404 后还尝试500）；主文件优先于视频 URL，双方为空则 URL 空串。上传文件/封面对象 key 见03；文件失败后可能进程退出（UploadFile log.Fatalf，DEF-03）。
3. 用请求 uploaderId 查 active 用户，不核对 JWT 归属；初始 pending、readCounts=collections=0，作者缺省佚名（显式空串保留）；其它可选元数据按提供值。
4. 一个事务中按标签名字查找已有未删除标签或创建、创建文档、插入每个标签关联。重复标签可能违反关联唯一索引而回滚。事务失败不清理 COS。
5. 事务成功后无条件异步调用 LearnDocument（包括非 PDF/视频；URL 由 GetFileURL 转换），book 另起异步任务以 name+空格+category.Name+空格+introduction 嵌入插入推荐索引。返回 documentId；后台失败仅日志，不改变响应。

### BR-D-02 审核及撤回（FR-D-02/04）

依据 controllers/adminDocumentController.go、userDocumentController.go，constant/documentConstant.go，dao/documentDao.go GetAllDocuments/GetDocumentsByUploaderID。

```mermaid
stateDiagram-v2
    [*] --> pending: 上传
    pending --> open: 审核开放
    open --> closed: 关闭
    closed --> open: 重新开放
    pending --> withdrawn: 上传者撤回
    open --> withdrawn: 上传者撤回
    closed --> withdrawn: 上传者撤回
    withdrawn --> pending: 替换文件或链接
    open --> pending: 替换文件或链接
    closed --> pending: 替换文件或链接
```

图为主要用法，实际 AdminModifyDocumentStatus 可从任意状态写任意字符串或省略 status 保持，未限制转换；撤回原“仅审核中”判断已注释，所有状态均可撤回，包括重复撤回。撤回要求 request.userId=JWT 且 uploaderId=JWT，文档及分类存在，写 withdrawn，文件及关联数据保留。上传列表限本人且需 active，所有状态、无排序要求，分类缺失条目跳过。管理员列表所有未删状态按 created_at DESC，组装失败跳过。

### BR-D-03 修改（FR-D-03）

依据 controllers/documentController.go ModifyDocument、dao/documentTagDao.go、dao/documentDao.go UpdateDocumentWithTx。

先绑定可选字段；tags 非空字符串解析为 JSON []string（`[]` 清空、`null` 也清空、空或未传不改）。加载文档并记录旧 type，没有上传者校验。分类提供时查存在，否则局部 category 为空导致新对象目录名空。仅更新客户端提供字段（可写空），封面先删旧再上传。若提供 file 或 videoURL，旧类型非 video 先删旧对象，新 videoURL 优先于 file（与上传相反），新文件/链接将 status 置 pending；只改 type 或元数据维持状态。未重新检查文件大小。

事务 Save 文档及可选标签替换（软删原 document_tag，查找/创建标签并插入新关系，重复 tags 可能失败）。任何标签/DB 错误回滚 SQL，COS 操作已发生。事务后再查 active 上传者，缺失时仍返回失败但写入已提交。未触发重新学习、书籍向量更新或分类热度失效。

### BR-D-04 详情及历史（FR-D-05、FR-F-04）

依据 controllers/documentController.go GetDocumentByID、dao/historyDao.go AddViewHistory、response/documentResponse.go BuildDocumentDetailResponse，controllers/postController.go GetPostDetail。

详情按 ID 查询未删除文档，无 open/owner 检查。每次访问 ReadCounts++ 再 Save 整条文档（非原子，错误后未 return）；JWT 用户异步写历史，按 user/source/type 查存在则刷新 updated_at，否则创建，失败忽略。组装需 active uploader、有效分类、标签正常（失败 500）；关联帖子查失败用空数组。视频 URL 原样返回，非视频由 COS key 转全 URL，封面同理。帖子详情同样记历史，未加阅读量。无独立历史页接口，推荐读取用户文档历史，主页仅返回文档历史。

### BR-D-05 检索与列表（FR-D-06）

依据 dao/documentDao.go SearchDocumentsByParams/GetDocumentList/GetDocumentsByPostID、controllers/documentController.go。

- 搜索 open、未删文档。key 非空时，typeOfKey 为 name/author/bookISBN/introduction 对应列 LIKE %key%，tag 左连接有效标签/关联并按 ID 分组；缺省或未知值时五字段 OR，按 ID 去重。categoryId 精确匹配本级（控制器先验证存在），year 精确；type 为空或字面 null 不过滤，其他精确匹配。未指定排序或分页。任一条详情构建失败则整个搜索失败。
- /documents 只 open、未删除；非零 categoryId 优先，查询本级 + 直接子级（无需分类存在、不递归），此时忽略 is_suggest；未给分类且 is_suggest=true 按 read_counts DESC limit10；其余 created_at DESC。单条组装失败跳过，空[]。
- 帖子详情所列关联文档只 open/未删且关系未删。已关闭文档的详情直读差异见 DEF-04。

## BR-C 分类

### BR-C-01 树与统计（FR-C-01）

依据 controllers/categoryController.go buildCategoryTree/GetCategoriesAndCourses/GetCategoryDetail/buildCategoryResponseWithChildren、dao/categoryDao.go。

分类树按 parentId 指向父节点；nil 为根，父级未在结果集时作为根，空 children/description/parentId 省略。文件数量与阅读量包含本级及全部递归后代的 open、未删除文档（阅读量 SUM，空0），每节点独立统计，不重复加子树结果。详情递归子级，根统计错误500，子级查询/统计失败部分忽略。未防环或深度限制。

### BR-C-02 搜索（FR-C-02）

SearchCategoriesAndCourses 无 name 等同全树。否则查询分类名 LIKE 和 open 文档名称 LIKE。若仅匹配课程（IsCourse=true，且至少一项）直接返回课程平铺、各自递归统计，忽略文档匹配补充。其它情况把匹配分类、其直接父级、匹配文档的分类放入 ID 集，再逐层补齐缺少的祖先、为已遍历的分类补直接子级（range 长度固定，新追加子级不继续扩展），最终构树。父级/子级补查错误部分忽略，统计错误500；无命中空[]。源 categoryController.go SearchCategoriesAndCourses。

### BR-C-03 增删改（FR-C-03）

AddCategory 要求 isCourse 显式 bool、name 非空≤50，非零父级需存在，可选 parentCatId=0 实际保存0。按名称全局查重（忽略查询错误，已有422），允许课程做父级。ModifyCategory 按 id（优先）或 name 取首条，非空 name 更新，description 可空，isCourse 用字符串 ParseBool，非法值默认为 false，parentId=0 设置 nil，否则验证存在。未校验自引用/循环或重命名冲突。DeleteCategory 按非空名称软删除所有匹配项，无级联子类或文档检查。三种写入成功后删除热度缓存（最多3次2s context、间隔100ms，失败日志）。仅登录权限。源 categoryController.go AddCategory/ModifyCategory/DeleteCategory/clearHotCategoriesCache，dao/categoryDao.go。

### BR-C-04 热度（FR-C-04）

依据 categoryHeatController.go RefreshCategoryHeat、calculateCategoryHeat、GetHotCategories；dao/categoryDao.go GetRecentCategories、GetPostHeatByCategory。

- 首选最近10自然日内 updated_at 变化的分类，若无则全量；成功查询后 DEL 原 ZSet 并逐项 ZADD。每分类统计本级及后代 open 文档的阅读数 R、文档数 F、关联帖子热度 P（未删除帖子/关联，SUM(like_count+collect_count+comment_count)，同帖关联多个资料会重复计入）。单分类文档/阅读统计失败跳过，帖子热度失败按0。
- days=floor((now-updated_at)/24h)，衰减天数上限30，下限未限定。score=max(0, log10(max(1,R+F/10+P/5)) - min(days,30)*0.05)。例 R=100、F=P=0、days=10 得1.5。
- 请求 count 默认10，非法或≤0依旧10；key 不存在或 EXISTS 错误才刷新。ZREVRANGE 按分数降序；每条再查分类和当前统计（失败分别跳过/置0），不返回 score；缓存查询失败200空[]。无 TTL/定时刷新，资料和互动更新无清除热度，显示当前计数但排名可能旧。

## BR-P 帖子

### BR-P-01 发布（FR-P-01）

CreatePost 校验 senderId、title、content required 且 senderId=JWT；事务先建帖子，后逐个校验 document ID 存在（状态不限）并批量创建关联，不合法或重复导致事务失败，响应500；无发帖者 active 检查。依据 postController.go CreatePost、dao/postDao.go CreatePostWithTx。

### BR-P-02 浏览与个人列表（FR-P-02/04）

GetPostList 搜索 title 或 content LIKE，order=hot 按 collect_count DESC，否则 created_at DESC；无分页。详情取 post（忽略ID解析错误，DB失败500）、异步历史、open关联文档，附文档 category 是数字ID字符串。PostDetail/列表用户查询错误被忽略（空字段），PostBrief 缺用户则“未知用户”。模型无读取量字段，列表 readCount 0。GetUserPostList 仅本人 active，已收藏帖查询错误可被后续覆盖，自发帖时间倒序，两组简要结构。依据 postController、postDao、favoriteDao、response/postResponse.go。

### BR-P-03 点赞（FR-P-03）

API 要求 postId/userId，但身份取JWT，userId值不参与写。事务查同用户同帖已点赞数量→重复400→插记录→原子 like_count+1。未预检资源存在或更新行数，提交后才查帖子，失败500且点赞记录可能已存在。自己可点赞无通知，他人产生 type=like、sourceType=post 通知。取消时 Unscoped 硬删匹配关系，0行表示未点赞400，同事务 like_count>0 才减1；查询状态仅关系存在。依据 postController.go DoLikePost/DoUnlikePost/GetPostLikeStatus、dao/postDao.go LikePost/UnlikePost/IsPostLikedByUser。

### BR-P-04 删除（FR-P-05）

非零 ID，帖子存在且 senderId=JWT（否则403）；同事务软删源为 post 的所有评论、post_documents 关联和帖子。点赞、收藏、历史、通知及摘要缓存不清除；收藏列表会跳过缺失帖子。依据 postController.DeletePost、postDao.DeletePostWithTx。

## BR-F 收藏

### BR-F-01 收藏（FR-F-01）

依据 favoriteController.go CollectDocumentOrPost/handleDocumentCollection/handlePostCollection，favoriteDao.go。JWT 与 userId 一致、用户 active；type 为 document 或 post，资源未删存在；文档 open 否则403。已收藏、非法类型、资源不存在均500。事务创建 Favorite 并更新资源计数（对象读改写），提交后若非自身资源则查用户、生成 type=favorite 通知并 WS 推送，通知插入/推送失败仅日志但查用户错误仍可500。返回该用户全部同类收藏简要，查列表失败可能已提交。列表跳过缺失资源，文档无需仍 open；InfoBrief 组装失败被忽略（可能返回零值）。

### BR-F-02 取消与状态（FR-F-02/03）

取消同本人校验，资源需存在但不限 open，必须存在收藏，否则500；事务软删关系并资源计数-1，文档有负数保护，帖子 uint32 减法可下溢（DEF-07）；返回剩余同类列表，无通知撤销。CheckFavorite 比对本人、active、解析 sourceId，缺 type 默认为document，非法400；直接查关系，无需验证资源存在，返回 judgement。常规唯一索引可使软删后重新收藏失败。源 favoriteController.go WithdrawCollection/handle*UnCollection/CheckFavorite、dao/favoriteDao.go。

## BR-M 评论

### BR-M-01 发表及回复（FR-M-01/04）

依据 commentController.go PostComment、dto/commentDTO.go、dao/commentDao.go、postDao.IncrementPostCommentCount。

1. JSON 必须含 commenter/sourceData/content；commenter.userId 非零且为 active 用户，username 与 DB 精确相等。未判断 JWT 与 commenter.userId 一致。
2. sourceType=document 或 post；资源未删存在，文档 open；若 parentId 非空非0，父评论存在且 sourceId 与 sourceType 同源，否则400。0 可绕过验证并写入。
3. 创建评论，源名称及请求其余用户字段不入库。重新查询资源，非自身资源通知所有者；回复且父评论作者非本人则给该作者另一条通知，两者不去重；父评论再次读取的错误未保护。每条通知持久化后推送 reminder，失败日志。
4. 帖子评论计数原子+1（失败仍继续）；查询全部资源评论（created_at DESC）并返回。评论、计数、通知非一个事务，后续查询失败可能评论已写。

### BR-M-02 评论查看（FR-M-02）

按源获取评论先查资源（document状态不限），用户评论先查 active 用户且任何登录用户可访问，管理员全查，单条按ID。Preload User/Document/Post，按 sourceType 选择资源信息；关联缺失时 sourceData=null，用户缺失时仍有 userId，其他字段空。平铺带 parentId（不组回复树），列表时间倒序。源 commentController.go getCommentsBySource/GetUserComments/GetAllComments/GetSingleComment/buildCommentResponse，dao/commentDao.go preloadCommentRelations。

### BR-M-03 删除（FR-M-03）

管理员有角色检查；用户删除仅 commentId 必需，userId 提供时校验 active 及等于评论 owner，省略时任何登录用户可删，未核对 JWT（DEF-08）。先按帖子源计数做 CASE WHEN count>0 THEN count-1 ELSE 0，失败日志，后软删单条评论，未级联子评论，非事务。成功 code=0、data={}。依据 commentController.go DeleteComment/DeleteUserComment、dao/commentDao.go、dao/postDao.go DecrementPostCommentCount。

## BR-H 聊天

### BR-H-01 会话创建（FR-H-01）

依据 chatController.go CreateChatSession、dao/sessionDao.go GetSessionByUsers/CreateSession、response/chatResponse.go BuildSessionResponse。myId 非nil时比对JWT；随后直接解引用 myId 与 oppositeId，缺失可 panic。DAO 双向查询任一排列，已有只返回 nil 而不将已有 ID 赋回调用对象，重复创建可能返回 sessionId=0；没有校验双方存在/自聊，返回时查询双方 active，失败可能已落库。新会话空最后消息/时间、未读0。预期无序用户对唯一性，现有索引只覆盖有序对。

### BR-H-02 发送（FR-H-02）

1. 非空 content，JWT 作为 sender。非零 sessionId 优先，查会话存在并校验参与者（非成员403）。否则非零 receiverId 不能等于本人，双向找会话，有则复用无则创建；未查接收人有效。均没有400。
2. 写一条 unread 消息，刷新 sessions.updated_at（失败忽略）。两个步骤、会话创建均独立提交，无事务。获取发送者信息，错误忽略。
3. 推送目标优先使用显式 receiverId，哪怕同时传入 sessionId 指向其他会话（DEF-10）；否则反查会话对方。分别向接收者和发送者推 chat_message，离线/推送失败不影响 HTTP 成功。
4. 响应 messageId 字符串、sendTime、status，不返回 sessionId。依据 chatController.SendMessage、dao/messageDao.CreateMessage、sessionDao.UpdateSessionTime。

### BR-H-03 列表、读取、搜索（FR-H-03）

GetSessionList 要本人 userId，按 updated_at DESC 查询任何参与会话，组装双方 active 资料（失败整个构造失败且控制器可能又写成功），查询最后消息，没有则空字符串，未读为非本人发送且 status!=read。GetChatMessages 本人且参与，会话不存在500，按 created_at ASC 查全部，DAO 后执行全会话 status=read（含自己的消息），返回值是更新前快照；更新错误忽略；发送者非 active 时构造失败500。全局查询 searchKey 非空，JOIN sessions 限本人参与、content LIKE、时间倒序，按会话分组匹配数与首条最新示例（user1=对方、user2=本人），空[]。源 chatController.GetSessionList/GetChatMessages/SearchChatMessages、dao/messageDao.go、response/chatResponse.go。

### BR-H-04 标记已读（FR-H-04）

MarkSessionRead 按 sessionId 和 sender_id!=JWT 批量改 read，没有参与者验证，DB 更新错误/空 ID 均无显式错误。与读取历史的“全会话置 read”行为不同。源 chatController.go MarkSessionRead。

### BR-H-05 WebSocket（FR-H-05）

ConnectWS 解析 query token 后 Upgrade，任何 Origin 允许，每用户一个 Client 和 256 缓冲发送队列；新连接关闭旧连接发送通道，旧连接注销仅在 map 指针仍为本连接时删。WritePump 逐条 TextMessage，通道关闭发 Close，ReadPump 仅检测断线、无应用消息处理/显式心跳。SendToUser 查无连接返回 nil；在线非阻塞入队，队满关闭通道并删连接（无锁，存在并发问题）。身份只在握手校验，不检查后续 token 到期。持久历史用于恢复离线消息。依据 chatController.ConnectWS、utils/WSUtil.go Manager.Start/SendToUser/WritePump/ReadPump。

## BR-N 提醒

### BR-N-01 生成和推送（FR-N-01）

评论、回复、收藏、点赞触发，除本人资源/自己父评论外生成 unread 通知。内容为带资源名称/用户或父评论内容的中文模板，sourceType post/document 和 sourceId 指资源，receiverId 指拥有者/父评论作者；提醒建立在主操作之后，不纳入主事务。写通知失败仅日志，代码仍可能尝试用零ID推送。取消收藏/取消赞/删帖/删评论不撤回通知，私信直接保存在 messages 不生成 chat 通知。源 commentController.PostComment、favoriteController.handle*Collection、postController.DoLikePost、notificationDao.CreateNotification。

### BR-N-02 查看与未读（FR-N-02/03）

GetNotification 登录本人 active，按 created_at DESC 查询全部通知不只未读。MarkNotification reminderId 非零、本人 active，按 ID+receiverId 查询，已读幂等成功，其它更新 is_read=true（0行404）。GetUnreadMessage id 与 JWT 相等（不一致400），Type 严格 message/reminder：message JOIN sessions 限用户参与、messages.status=unread 且 sender_id 非本人，reminder 按 receiver_id 且 is_read=false；无合计返回，非法类型500。源 notificationController.go 及 notificationDao.go。

## BR-A AI 会话、消息与 RAG

### BR-A-01 会话管理（FR-A-01）

依据 AISessionController.go、dao/aiSessionDao.go、response/aiSessionResponse.go。创建仅本人 ID，标题新对话；列表本人按 updated_at DESC，lasttime 来自最后消息（无则 null），并非排序字段。改名检查请求 userId 与 JWT 及会话 user_id 一致，newTitle required，直接保存不限制长度；删除同样校验归属，事务软删会话所有消息再删会话，无取消任务。无 active 用户查询。发送消息并不每次更新会话 updated_at，首条改标题会更新。

### BR-A-02 提问、历史上下文与增强（FR-A-02）

依据 AIMessageController.go SendAISessionMessages、dao/aiMessageDao.go、constant/AIChatConstant.go。

1. sessionId 解析、绑定 userId/question/isThink、校验请求 userId=JWT（欠缺会话归属）。按会话统计消息，忽略错误；若计数0，获取会话，标题仍是“新对话”时调用 GenerateSessionTitle，将首问作为输入，用标题提示词要求≤20汉字直接返回；失败500且未保存问题，生成结果未做长度/清洗校验。
2. 保存原用户问题，Role=user，状态默认 generating。获取全部未删除历史（倒序查询反转为正序，limit=-1），忽略历史读取错误。跳过本次 userMsg，首条需 user，连续同角色用换行合并；发送内容仅历史 Content，无 thinking/status 过滤。
3. 对原问题嵌入，向量知识库取3段，成功且非空则把片段以 `\n\n---\n\n` 拼接进参考资料提示，要求无相关信息如实说明；失败用原问题。与历史末尾同为 user 时用双换行合并，否则追加，以 user 结尾。
4. 前置馆员 system prompt（友好专业、准确、Markdown 输出），调用 SSE。流结束保存 assistant 的完整 content、thinking_content；流错误只日志且可能对 nil result 解引用。正常完成未显式写 success，用户/助手状态可能仍 generating。回复存库失败仅日志。

### BR-A-03 SSE 协议与并发（FR-A-02/03，FR-S-02）

utils/ChatAIUtil.go StreamChatWithSessionID/StreamChat/processStreamResponse/Chat。通过配置 model、endpoint、api_key 发送 POST JSON {model,messages:[{role,content}],stream:true,enable_thinking:bool}，Bearer key。使用独立 background 可取消 context（非请求上下文），sessionId 原字符串映射取消函数。读取 upstream 换行，trim、去掉 data: 空格前缀、跳过空行/坏 JSON；choices[0].delta.content 发 message 并累积，enableThinking 时 delta.reasoning_content 发 thinking 并累积；[DONE]、finish_reason=stop 或读取错误发 end/DONE、返回收集结果。无显式 HTTP 状态检查、超时、错误事件；客户端断开时生产者无缓冲 channel 可能阻塞。非流式 Chat stream=false，取 choices[0].message.content，无 choices 报错，模型/endpoint 默认见02。

### BR-A-04 停止与历史（FR-A-03）

CancelAISessionStream 只验证认证存在和 ID 格式，先找该会话最后一条消息（未必 assistant 或 generating）、将其状态更新 interrupted，再调用 CancelAISessionStreamTask(rawSessionId)。有任务则取消 context、删除 map、返回 {sessionId,messageId,status}；无任务404，前一步状态可能已变。最后消息不存在则 ID0/status空。取消会关闭 upstream body 并返回部分内容，仍可能创建 assistant。sync.Map 单值覆盖同会话并发任务，旧任务结束注销可能移除新任务。历史接口先查会话并核实 owner，按时间正序返回 aiMessageId 字符串、state 和思考等，data.data 层。依据 AIMessageController.CancelAISessionStream/GetAISessionMessages、utils/AISessionStreamTaskManager.go、dao/aiMessageDao.go。

### BR-A-05 知识库学习（FR-A-04）

依据 RAGController.go LearnDocument、utils/RAGUtil.go、EmbeddingUtil.go、MilvusUtil.go。上传事务后异步任意类型尝试学习，经 COS URL HTTP GET (只收200) 下载临时 PDF，解析纯文本，去首尾空白、多换行压缩1、连续空格/Tab压缩为空格，无 OCR 或控制字符过滤。空内容跳过；按 Unicode 码点滑窗500、overlap50、步长450，最后窗口到末尾（例如长度501为500和51）。每批≤20 调嵌入接口，参数dimension1152、input.contents=[{text:...}]；失败整体停止，成功按片段写 Milvus(file_id,content,vector)、Flush。知识检索全库 L2 top3、无 file_id/状态/拥有者过滤；上传 pending 也入库，无修改/撤回同步及去重。书籍向量同样在任何审核状态下异步创建。DEF-14 记录安全和索引一致性。

### BR-A-06 演示（FR-A-05）

TestStreamChat 固定问题“你好，我想了解一下图书馆的开放时间”，向量检索3段拼参考→SSE（isThink=true）→尝试以固定ID80000写 assistant 回复；TestGenerateTitle 用固定问题返回 input/title。公开入口可能消耗第三方服务费用及写数据库，生产保留策略待确认 Q-05。

## BR-S 摘要

### BR-S-01 JSON 摘要（FR-S-01）

依据 aiSummaryController.go PostAISummary、utils/summarySourceText.go、aiSummaryCache.go、constant/AIChatConstant.go。

- 对 contentType 做 trim+lower，限 document/post，contentId trim 解析非零；regenerate optional 异常绑定忽略。需登录。文档须 open 或本人 uploader 或 admin，URL 路径后缀忽略大小写为 .pdf（query可存在），使用 COS 完整 URL 下载解析；帖子未删存在，将标题和正文拼成“标题：...\n\n正文：\n...”。
- PDF 纯文本使用同 RAG 清理规则，无有效文本400；文件下载/提取错误502。最多截取80000 Unicode码点，超过追加“正文过长”说明。帖子的拼接文字同样截断。
- 对实际送给模型的正文计算 SHA256 hex。先获得正文后读缓存（即使 cache hit，文档仍需下载/解析）；regenerate=false 且缓存 hash 一致返回原 summaryId/summary/fromcache=true，其它情形调用 Chat（system 摘要提示词、user block 为素材）。缓存读取失败仅日志；模型失败500。
- 新 summaryId 为 UnixNano uint64，7天Redis缓存，缓存写失败仍返回fromcache=false。无持久表、按资源共享、无并发互斥；正文截断范围之外变化可能不影响 hash。

### BR-S-02 PDF SSE 摘要（FR-S-02）

同文档访问权限与 PDF 后缀检查，body isThink 默认false、绑定错误忽略。当前直接传 document.URL 到 ExtractDocumentPDFPlainText，DB 中通常是 COS key 因而下载可能失败（DEF-13）；JSON 摘要转完整URL。输出用户名词为文档名及正文，使用 DocumentSummarySystemPrompt 要求结构化中文、信息不足如实说明、不编造、不寒暄、无需 Markdown。StreamChat 临时 session ID，未缓存/保存会话历史。源 documentSummaryController.go StreamDocumentSummary、summarySourceText.go、ChatAIUtil.go。

## BR-R 个性化书籍推荐

### BR-R-01 推荐算法（FR-R-01）

依据 recommendController.go GetBookRecommendations、dao/historyDao.go GetUserViewHistory、dao/documentDao.go GetTopReadBooks/GetDocumentsByIDs、utils/EmbeddingUtil.go、MilvusUtil.go。

1. 取 JWT 本人（忽略 path userId），查询最近20条 document 历史，依 updated_at 倒序，遍历最多10个 type=book 的存在文档（未过滤 open），分类获取错误忽略。兴趣文本为 name categoryName introduction，另保留编号、书名、作者的重排描述。
2. 无书籍历史则取 open/未删 book 阅读数前10，空或错误直接成功[]。有历史则嵌入全部书籍文本，失败/空向量 500，求每个维度算术均值；向量维度不一致未处理。Milvus 全库 top10 书籍 ID，搜索失败/无结果退化为阅读量前10（错误忽略）。
3. 仍无候选 ID 返回[]及“当前没有匹配用户浏览偏好的书籍”。以 ID 集查找 open/未删文档（未限制 type=book），失败500；准备候选 ID/书名/作者、历史或新用户说明，要求模型挑选并逗号分隔 ID 重排。
4. Chat 失败退回初筛 ID；正则 \d+ 提取全部数字，按首次出现去重；空解析退回初筛。未校验数字是否属于候选集。再次查 open/未删 ID（错误忽略）并按模型顺序组装，跳过无文档/构造失败；若结果全空，回退初筛 candidates 的数据库顺序及可组装详情。已浏览书籍不排除，无固定最终数量，下次同输入模型输出可不同。

## BR-X 一致性约束

保留原有事务边界的业务原子性（03、02），后续应避免计数与关系漂移、无序用户会话重复、旧对象被删但 DB 仍引用、向量索引包含无权资源、验证码重复消费。跨存储副作用的失败路径需验证（TC-X-01），修复方案、是否调整外部错误码和历史状态需按 07 决策。现有源码未实现跨服务事务、补偿任务、幂等请求键和重试队列。
