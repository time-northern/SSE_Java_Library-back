# 对外接口契约（66 条路由）

依据 router/router.go SetupRouter 实际注册，所有路径均以 `/api` 为前缀。表中的路径省略该前缀。完整请求示例在本章末。输入字段大小写敏感（按 JSON/form 标签记录），ID 默认无符号 64 位数值；路径和 query 为十进制字符串解析。标记 `!` 表示 required 标签或显式必填检查，`?` 为可选。未标记 required 的 JSON 数字缺失会成为 0。J=JSON 请求体，F=ShouldBind 的表单字段（通常 multipart/form-data 或 urlencoded；GET 则 query），Q=query，P=路径参数。表中每行列出控制器函数，文件映射见 07。未给出具体错误文本时，以 constant/responseConstant.go 对应常量及控制器拼接为准。

## 通用响应及认证

- P0 公开；U 需要 `Authorization: Bearer <JWT>`；A=U 且 claims.role==admin；W=query token 的 WS 握手。U/A 请求缺 token、格式不正确、校验失败返回 HTTP 401；非 admin 调 A 返回 403。用户归属、权限细节见各接口。
- 一般成功 HTTP 200，`{"code":200,"message":"...","data":...}`；无数据传 null；一般失败 HTTP 状态和 code 相同，message 中文或原始错误，data null。参数绑定失败通常 400，DB/外部错误通常 500。表格列出额外或非典型错误；所有接口的 DB 错误按实际分支处理（部分忽略，见 05）。
- code=0 的正常响应仅管理员/用户删评论（data={}）、JSON AI 摘要。AI 流测试/标题及流初始化个别错误用裸 error 或 msg，详见下文。
- 时间通常字符串 `yyyy-MM-dd HH:mm:ss`（本地时区，WS reminder 时间直接序列化 time.Time）。无分页 envelope；多数列表未设分页/限制。空列表可为 null 或 []，下文列出形状。可见资源状态规则在各模块中不同。
- CORS 允许请求方法 POST, GET, OPTIONS, PUT, DELETE, UPDATE；允许头 Origin, Content-Type, Content-Length, Accept-Encoding, X-CSRF-Token, Authorization；暴露 Content-Length, Access-Control-Allow-Origin, Access-Control-Allow-Headers, Cache-Control, Content-Language, Content-Type，Max-Age 为 86400，Allow-Credentials=true，Origin 有值时反射，无值时 *。OPTIONS 200 无业务 body。未知路径默认 404。

## 用户 API-U

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常与调用（controllers） |
|---|---|---|---|---|
| API-U-01 | POST /VCode P0 | J email!（email格式），usage!（register/reset-password） | {success:true} | 400 不支持用途；reset 未查到 404；register 已存在 422；Redis/SMTP 500。VCodeController.SendVerificationCode |
| API-U-02 | POST /register P0 | F email!(email格式), username!(3～20), password!(6～20), Code!(6字符), userAvatar? 文件（实际必须非空） | UserBrief（avatar 原 key） | 400 重名/错误或过期码；头像/密码散列/创建 500。userController.RegisterUser |
| API-U-03 | POST /login P0 | J email!,password!（仅 required） | {token:string,user:UserBrief}（avatar 原 key） | 401 邮箱不存在/禁用/密码错误；500 其他 DB/签发。userController.Login |
| API-U-04 | PUT /Password P0 | J email!(email格式),newPassword!(6～20),Code!(6字符) | {success:true} | 400 无效码/禁用检测；500 Redis/hash/DB，用户查询错误被忽略。userController.ChangePassword |
| API-U-05 | GET /user/:user_id U | P user_id! 本人 | Homepage | 400 ID 格式；401 非本人；404 用户未找到。userProfileController.GetProfile |
| API-U-06 | PUT /user/:user_id U | P user_id（路由有，处理未用）；F userName?,userAvatar?文件,email? | UserBrief 或 null（无变化） | 404 当前用户不存在，422 用户名/邮箱已占用，500 文件/保存。userProfileController.ModifyInfo |
| API-U-07 | GET /user U | Q username?,userId? | UserBrief[]/null | 条件为空可返回包含 disabled 的用户，500 查询失败。userController.GetUsers |
| API-U-08 | PUT /admin/user A | Q userId!,status!（active/disabled） | UserBrief（avatar 原 key） | 400 非法状态；404 用户不存在。adminUserController.UpdateUserStatus |
| API-U-09 | GET /admin/usersList A | 无（不读搜索条件） | UserBrief[]/null | 500 查询失败。adminUserController.GetUsersList |

## 文档 API-D

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常及函数 |
|---|---|---|---|---|
| API-D-01 | POST /user/document U | F categoryId!,type!,name!,uploaderId!,file? 文件,cover? 文件,ISBN?,introduction?,tags? 字符串数组,videoURL?,author?,createYear?；file 若有则 1～167772160 字节 | {documentId:number} | 400 绑定/大小，404 分类或上传者不存在（分类不存在还会尝试写500），500 文件/DB；未校验请求 uploaderId 与 JWT。uploadController.UploadDocument |
| API-D-02 | PUT /document U | F documentId!,author?,categoryId?,file?,cover?,videoURL?,createYear?,ISBN?,name?,tags? JSON 数组字符串,type?,introduction? | null | 400 tags 非法 JSON，404 文档/分类/上传者不存在，500 COS/DB；未校验拥有者。documentController.ModifyDocument |
| API-D-03 | DELETE /user/withdrawUpload U | Q documentId!,userId! 本人 | null | 401 非本人，403 非上传者，404 文档/分类不存在。userDocumentController.WithdrawUpload |
| API-D-04 | GET /user/document U | Q userId! 本人 | InfoBrief[]/null | 400 缺失/格式，401 非本人，404 用户不存在；跳过无法组装条目。userDocumentController.GetUserUploadDocument |
| API-D-05 | GET /document/:id U | P id! | DocumentDetail | 500 ID 格式/DB/组装，404 文档不存在；任何文档状态可读取，有阅读计数和历史副作用。documentController.GetDocumentByID |
| API-D-06 | GET /searchdoc U | Q categoryId?,key?,typeOfKey?（name/author/bookISBN/introduction/tag）,type?,year? | DocumentDetail[]/null | 400 参数、404 指定分类不存在、500 DB/单条组装失败。documentController.SearchDocument |
| API-D-07 | PUT /admin/document/status A | J documentId,status?（字符串，无枚举校验） | null | 404 文档不存在，500 DB/更新。adminDocumentController.AdminModifyDocumentStatus |
| API-D-08 | GET /admin/docList A | 无 | DocumentDetail[]/null | 500 主查询失败，跳过组装失败条目。adminDocumentController.AdminGetDocumentList |
| API-D-09 | GET /documents U | Q is_suggest? bool（false默认）,categoryId? | DocumentDetail[]（空 []） | 400 参数错误，500 DB；跳过组装失败项。documentController.GetDocumentList |

## 分类 API-C

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常及函数 |
|---|---|---|---|---|
| API-C-01 | GET /category U | 无 | Category[]（树，空 []） | 500 查询/聚合。categoryController.GetCategoriesAndCourses |
| API-C-02 | GET /category/:categoryId U | P categoryId! | Category（递归子树） | 400 ID 格式，404 不存在，500 根统计。categoryController.GetCategoryDetail |
| API-C-03 | GET /searchcat U | Q name? | Category[]（树或课程平铺，空 []） | 500 查询/统计；无 name 等同全树。categoryController.SearchCategoriesAndCourses |
| API-C-04 | POST /category U | J isCourse! bool（必须显式提供），name! max50，description?,parentCatId? | {success:true} | 400 绑定/父级不存在非零，422 全局重名；500 创建。categoryController.AddCategory |
| API-C-05 | PUT /category U | F id?,name?（至少一项定位；id优先）,description?,isCourse? 字符串,parentId?（0置顶级） | {id,name,description,isCourse:string,parentId:number} | 400 无定位，404 分类/父级不存在；500 更新。categoryController.ModifyCategory |
| API-C-06 | DELETE /category U | Q name! | null | 400 空名、404 不存在、500 删除。categoryController.DeleteCategory |
| API-C-07 | GET /user/hotCategories U | Q count? 正整数（默认10，非法也10） | Category[]（平铺，空 []） | Redis 读取失败仍 200 []，个别条目查询失败跳过。categoryHeatController.GetHotCategories |

## 帖子 API-P

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常及函数 |
|---|---|---|---|---|
| API-P-01 | POST /post U | J senderId!（本人）,title!,content!,documents? number[] | {postId:number} | 401 非本人，500 发帖/任一关联文档不存在/重复。postController.CreatePost |
| API-P-02 | GET /getPosts U | Q key?,order?（hot/其他） | PostList[]/null | 500 查询。postController.GetPostList |
| API-P-03 | GET /post/:postId U | P postId | PostDetail | 500 不存在/错误 ID 解析被忽略；记录浏览历史。postController.GetPostDetail |
| API-P-04 | POST /user/like U | F postId!,userId!（实际使用 JWT ID） | null | 400 重复点赞，500 写入/后续查询。postController.DoLikePost |
| API-P-05 | DELETE /user/like U | F postId!,userId!（实际使用 JWT ID） | null | 400 未点赞，500 删除。postController.DoUnlikePost |
| API-P-06 | GET /user/checkLike U | Q postId!,userId!（实际使用 JWT ID） | {isLiked:bool,postId:number} | 500 查询。postController.GetPostLikeStatus |
| API-P-07 | GET /user/postList/:userId U | P userId! 本人 | {collectPostList:PostBrief[],myPostList:PostBrief[]} | 400 格式，401 非本人，404 用户不存在、500 发布列表查询错误；收藏列表错误可能被覆盖。postController.GetUserPostList |
| API-P-08 | DELETE /post U | F postId! 非零 | null | 400 缺 ID，404 不存在，403 非作者，500 DB。postController.DeletePost |

## 收藏 API-F

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常及函数 |
|---|---|---|---|---|
| API-F-01 | POST /user/collect U | J sourceId,userId（本人）,type（document/post） | InfoBrief[] 或 PostBrief[]（可 null） | 401 非本人，404 用户不存在，403 文档非 open；资源不存在/重复/不支持类型/DB 多为500。favoriteController.CollectDocumentOrPost |
| API-F-02 | DELETE /user/collect U | J sourceId,userId（本人）,type（document/post） | 同类剩余列表（可null） | 401、404 用户；未收藏/资源不存在/非法类型均500。favoriteController.WithdrawCollection |
| API-F-03 | GET /user/checkFavorite U | Q userId! 本人,sourceId!,type?（默认document） | {judgement:bool} | 400 ID 格式/非法类型，401 非本人，404 用户，500 DB。favoriteController.CheckFavorite |

## 评论 API-M

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常及函数 |
|---|---|---|---|---|
| API-M-01 | POST /user/comments U | J parentId? number/null,commenter! UserBrief（至少非零 userId 与用户名匹配）,sourceData! {sourceId,name?,sourceType},content! | Comment[]（全资源列表） | 400 内容/用户ID/用户名/类型/父评论不同源，401 评论者不存在，404 资源，403 文档非open，500 DB；未对比JWT用户。commentController.PostComment |
| API-M-02 | GET /comments/post/:sourceId U | P sourceId! | Comment[]（空[]） | 400 格式，404 帖子。commentController.GetPostComments |
| API-M-03 | GET /comments/document/:sourceId U | P sourceId! | Comment[]（空[]） | 400 格式，404 文档；未检查文档状态。commentController.GetDocumentComments |
| API-M-04 | GET /comment/:commentId U | P commentId! | Comment | 400 格式，404 不存在。commentController.GetSingleComment |
| API-M-05 | GET /user/:user_id/comments U | P user_id!（不限本人） | Comment[] | 400 格式、404 用户。commentController.GetUserComments |
| API-M-06 | GET /admin/comments A | 无 | Comment[] | 500 查询失败。commentController.GetAllComments |
| API-M-07 | DELETE /user/comment U | Q commentId!,userId? | {}（code=0） | 400 格式，404 评论/指定用户不存在或归属不匹配，500 删除；JWT未校验。commentController.DeleteUserComment |
| API-M-08 | DELETE /admin/comment A | Q commentId!（兼容 comment_id/comment_Id） | {}（code=0） | 400 ID 缺失/格式，404 评论。commentController.DeleteComment |

## 聊天 API-H 与提醒 API-N

| ID | 方法 路径 / 权限 | 请求 | 成功 data | 异常及函数 |
|---|---|---|---|---|
| API-H-01 | POST /createChat U | J myId、oppositeId（指针；实际均需非null） | Session | 401 myId 非本人、500 创建/组装，空指针 panic。chatController.CreateChatSession |
| API-H-02 | POST /chat/message U | F sessionId?,receiverId?,content!，前二者至少一个非零 | {messageId:string,sendTime:string,status:"unread"} | 400 内容/无ID/按接收人给自己发，403 不在指定会话，500 会话/写入错误。chatController.SendMessage |
| API-H-03 | GET /chat/sessions U | Q userId! 本人 | Session[]/null | 400 缺失/格式，401 非本人，500 查询或组装（后者仍尝试成功写入）。chatController.GetSessionList |
| API-H-04 | GET /chat/messages U | Q sessionId!,userId! 本人 | ChatRecord[]/null | 400 ID错误，401 非本人/非参与者，500 会话/DB/发送者查不到；读取将会话消息都置read。chatController.GetChatMessages |
| API-H-05 | GET /chat/globalSearch U | Q searchKey! | SearchChatResult[]（空[]） | 400 空关键词，500 查询会话/用户。chatController.SearchChatMessages |
| API-H-06 | POST /markSessionRead U | F sessionId?（实际应传） | null | 400 绑定错误；忽略 DB 更新结果且缺成员校验。chatController.MarkSessionRead |
| API-H-07 | GET /ws W | Q token!（JWT） | HTTP 101 后 WS 文本帧 | 401 无或无效 token；升级失败尝试500。chatController.ConnectWS |
| API-N-01 | GET /getReminder U | Q userId! 本人 | Notification[]/null | 400 格式、401 非本人、404 用户。notificationController.GetNotification |
| API-N-02 | POST /markRead U | J reminderId! 非零 | null | 400 0，404 用户/通知不存在或非本人的，500 更新。notificationController.MarkNotification |
| API-N-03 | GET /unreadMessage U | Q id（本人）,Type（精准大小写，message/reminder） | number | 400 id 不同本人，500 类型无效/DB。notificationController.GetUnreadMessage |

## AI API-A、摘要 API-S、推荐 API-R

| ID | 方法 路径 / 权限 | 请求 | 成功 | 异常及函数 |
|---|---|---|---|---|
| API-A-01 | POST /ai/chat/sessions U | J userId! 本人 | {aiSessionId,createTime} | 401 非本人，500 创建。AISessionController.CreateAISession |
| API-A-02 | GET /ai/chat/sessions U | Q userId! 本人 | AISessionItem[]（空[]） | 400 格式，401 非本人，500 查询。AISessionController.GetAISessions |
| API-A-03 | PUT /ai/chat/sessions U | J userId!,sessionId!,newTitle! | data=null | 400 绑定，401 非本人或非会话拥有者，404 会话。AISessionController.UpdateAISession |
| API-A-04 | DELETE /ai/chat/sessions/:sessionId U | P sessionId!,J userId! | data=null | 400 绑定/格式，401 身份/归属，404 会话。AISessionController.DeleteAISessions |
| API-A-05 | POST /ai/chat/sessions/:sessionId/messages U | P sessionId!,J userId!（本人）,question!,isThink? bool | SSE（见下） | 400 ID 或绑定错误用 {code:400,msg:...}；401 非本人；500 首条标题/DB；流错误可能 panic，未检查会话实际归属。AIMessageController.SendAISessionMessages |
| API-A-06 | GET /ai/chat/sessions/:sessionId/messages U | P sessionId! | data={data:AIMessageHistory[]}（二层 data，空[]） | 400 格式，401 非拥有者，500 会话/消息。AIMessageController.GetAISessionMessages |
| API-A-07 | POST /ai/chat/sessions/:sessionId/stop U | P sessionId! | data={sessionId,messageId,status} | 400 格式，404 无任务（仍可能已修改消息），500 更新/查询；无会话归属检查。AIMessageController.CancelAISessionStream |
| API-A-08 | GET /ai/chat/test P0 | 无 | SSE，固定问题，启用思考 | 调用失败裸 {error:string} HTTP 500，可能插入测试消息。AIMessageController.TestStreamChat |
| API-A-09 | GET /ai/chat/test-title P0 | 无 | HTTP 200 裸 {input,title} | HTTP 500 裸 {error:string}。AIMessageController.TestGenerateTitle |
| API-S-01 | POST /ai/:contentType/:contentId/summary U | P contentType!（trim、小写 document/post）,contentId! 非零，J regenerate? bool（忽略绑定错误，默认false） | data=AISummary，code=0 | 400 类型/ID/非PDF/空文本，403 非公开且非拥有者/管理员，404 资源，502 下载/解析，500 DB/AI。aiSummaryController.PostAISummary |
| API-S-02 | POST /document/:id/summary/stream U | P id!,J isThink? bool（忽略绑定错误） | SSE | 400 ID/非PDF/无正文，403 无权，404 文档，502 下载/解析，AI失败裸 {error} 500。documentSummaryController.StreamDocumentSummary |
| API-R-01 | GET /ai/:userId/book-recommendations U | P userId（路由参数未使用，以JWT为准） | DocumentDetail[]（可null；冷启动无候选显式[]） | 500 历史/兴趣向量/候选查询，模型/向量搜索按规则降级。recommendController.GetBookRecommendations |

## 响应对象定义

以下字段名严格源自 response/*.go 和 dto/*.go 的 JSON 标签。数值 ID/count 为 number，其他标注 bool、数组或 nullable 的字段按类型，未特别标识为 string。数组的具体空值规则以上表或构造逻辑为准。

| 类型 | 字段 |
|---|---|
| UserBrief（Uploader 同结构） | userId:number, username, userAvatar, status, createTime, email, role |
| Homepage | userBrief:UserBrief, password（bcrypt hash 字段，泄漏缺陷 DEF-01，迁移需确认移除）, collectionList:InfoBrief[], historyList:InfoBrief[]（两数组空[]） |
| InfoBrief | name, documentId:number, type, uploadTime, status, category（分类名；帖子附文档处为分类 ID 字符串）, collections:number, readCounts:number, cover |
| DocumentDetail | infoBrief:InfoBrief, bookISBN, author, uploader:UserBrief, URL, tags:string[], introduction, createYear, postList:PostBrief[] |
| Category | id:number, name, isCourse:bool, fileCounts:number, readCounts:number, description?（空省略）,parentId?:number（nil省略）,children?:Category[]（空省略） |
| PostBrief | postId:number,senderId:number,senderName,senderAvatar,title,content,commentCount:number,collectCount:number,likeCount:number,sendTime |
| PostDetail | PostBrief 全字段，documentList:InfoBrief[]（可null） |
| PostList | PostBrief 全字段加 readCount:number（模型与组装未赋值，实际0） |
| Comment | commentId:number,parentId:number/null,sourceData:{sourceId:number,name,sourceType}/null,commenter:UserBrief,createdAt,content |
| Session | sessionId:number,userId1:number,avatar1,username1,userId2:number,avatar2,username2,lastMessage,lastTime,unreadCount:number |
| ChatRecord | content,senderAvatar,senderId:number,senderName,sendTime,sessionId:number,status（无 messageId） |
| SearchChatResult | sessionId:number,userId1:number,userAvatar1,username1,userId2:number,userAvatar2,username2,matchedCount:number,example（1为对方，2为本人） |
| Notification | content,isRead:bool,receiverId:number,reminderId:number,sendTime,type,sourceId:number,sourceType |
| AISessionItem | aiSessionId:number,userId:number,aiSessionName,lasttime:string/null |
| AIMessageHistory | aiSessionId:number,aiMessageId:string,isUserSend:bool,chainOfThought,content,state |
| AISummary | fromcache:bool,contentType,contentId:number,summaryId:number,summary |

## SSE 与 WebSocket 帧

SSE API-A-05、A-08、S-02 由 utils/ChatAIUtil.go StreamChatWithSessionID/processStreamResponse 逐事件输出，响应 Content-Type 预期 text/event-stream（Gin SSEvent）；事件正文为字符串，普通文本 event message，可选模型思考 event thinking，结束 event end 且 data DONE。结束信号由 upstream [DONE]、finish_reason=stop 或 Reader 错误产生。没有业务 JSON envelope，没有 SSE ID、重连游标或明确 error event。以下为示意流（具体编码以运行捕获为准）。

```text
event:thinking
data:思考片段

event:message
data:回答片段

event:end
data:DONE
```

WebSocket API-H-07 连接后服务器主动发送 JSON 文本帧。客户端数据帧只读出并忽略，发消息通过 HTTP API-H-02。

```json
{"type":"chat_message","receiverId":2,"data":{"sessionId":10,"messageId":"20","senderId":1,"senderName":"示例用户","senderAvatar":"","content":"你好","sendTime":"2026-01-01 12:00:00"}}
```
```json
{"type":"reminder","receiverId":2,"data":{"reminderId":17,"remindertype":"favorite","content":"示例通知","sendTime":"2026-01-01T12:00:00+08:00","sourceId":8,"sourceType":"document"}}
```

注意推送的 `remindertype` 与 HTTP 通知 `type` 不同，消息 ID 在不同 API 中为字符串或数值。WS query token、允许所有 Origin、当前每用户单连接，接收端可从持久记录补偿离线或丢失推送。

## 典型请求（虚构数据）

```http
POST /api/login
Content-Type: application/json

{"email":"reader@example.test","password":"example-password"}
```
```http
GET /api/searchdoc?key=算法&typeOfKey=tag&categoryId=3&type=book&year=2025
Authorization: Bearer <JWT>
```
```http
POST /api/user/collect
Authorization: Bearer <JWT>
Content-Type: application/json

{"sourceId":8,"userId":1,"type":"document"}
```
```http
POST /api/user/comments
Authorization: Bearer <JWT>
Content-Type: application/json

{"parentId":null,"commenter":{"userId":1,"username":"示例用户"},"sourceData":{"sourceId":8,"sourceType":"document"},"content":"有参考价值"}
```
```http
POST /api/chat/message
Authorization: Bearer <JWT>
Content-Type: application/x-www-form-urlencoded

receiverId=2&content=hello
```
```http
POST /api/ai/chat/sessions/10/messages
Authorization: Bearer <JWT>
Content-Type: application/json

{"userId":1,"question":"如何学习算法？","isThink":false}
```
```http
POST /api/ai/document/8/summary
Authorization: Bearer <JWT>
Content-Type: application/json

{"regenerate":false}
```

正常摘要示例（虚构 ID/正文）
```json
{"code":0,"message":"获取摘要成功","data":{"fromcache":false,"contentType":"document","contentId":8,"summaryId":123456,"summary":"示例摘要"}}
```
常规认证异常示例
```json
{"code":401,"message":"请求未携带token，无权限访问","data":null}
```

实际错误文案以对应常量为准。接口的业务流程、取值和错误副作用见 05。完整请求 DTO 源码位于 dto/*.go；未注册的 controller/helper 不构成新增外部接口。

## HTTP 成功 message 契约

常规 envelope 成功的 message 为下列文本（源码 constant/responseConstant.go 与相应控制器；演示、WS、SSE 不使用统一 envelope）。

| 接口 | message |
|---|---|
| API-U-01 | 验证码已发送至您的邮箱，请注意查收 |
| API-U-02 / U-03 / U-04 | 用户注册成功 / 用户登录成功 / 密码更新成功 |
| API-U-05 / U-06 | 获取用户个人主页成功 / 个人资料修改成功（无变更为“没有需要更新的信息”） |
| API-U-07 / U-09 | 搜索用户信息成功 |
| API-U-08 | 更新用户状态成功 |
| API-D-01 / D-02 / D-03 / D-04 | 文档创建成功 / 文档更新成功 / 撤回成功 / 获取用户上传文档成功 |
| API-D-05 / D-06 | 文档获取成功 |
| API-D-07 | 文档状态更新成功 |
| API-D-08 / D-09 | 文档列表获取成功 |
| API-C-01 / C-03 | 获取分类和课程成功 |
| API-C-02 | 获取分类详情成功 |
| API-C-04 / C-05 / C-06 / C-07 | 添加分类成功 / 修改分类成功 / 删除分类成功 / 获取热门分类成功 |
| API-P-01 / P-02 / P-03 | 发帖成功 / 帖子列表获取成功 / 获取帖子详情成功 |
| API-P-04 / P-05 / P-06 / P-07 / P-08 | 点赞成功 / 取消点赞成功 / 获取点赞状态成功 / 帖子列表获取成功 / 删除帖子成功 |
| API-F-01 / F-02 / F-03 | 收藏成功 / 取消收藏成功 / 获取收藏记录成功 |
| API-M-01 / M-02 / M-03 | 评论发表成功 / 获取评论列表成功 / 获取评论列表成功 |
| API-M-04 / M-05 / M-06 | 获取单条评论成功 / 获取用户评论成功 / 获取所有评论成功 |
| API-M-07 / M-08 | 删除评论成功 |
| API-H-01 / H-02 / H-03 / H-04 / H-05 / H-06 | 创建新会话成功 / 消息发送成功 / 获取会话列表成功 / 获取聊天记录成功 / 搜索聊天记录成功 / 标记会话为已读成功 |
| API-N-01 / N-02 / N-03 | 成功获取通知 / 标记已读成功 / 获取总的未读消息数量成功 |
| API-A-01 / A-02 / A-03 / A-04 / A-06 / A-07 | AI会话创建成功 / 获取AI会话列表成功 / AI会话更新成功 / AI会话删除成功 / 获取历史消息成功 / 终止AI输出成功 |
| API-S-01 | 获取摘要成功 |
| API-R-01 | 获取推荐成功（无候选特定分支为“当前没有匹配用户浏览偏好的书籍”） |

主要公共错误文案及条件为 ParamParseError=“参数解析失败”、DatabaseError=“数据库错误”、NonSelf=“非用户本人，不允许访问”、NoPermission=“无管理员权限，禁止访问”、TokenFormatError=“Token格式错误”、TokenParseFailed=“Token解析失败”、GetUserInfoFailed=“无法获取用户信息，请重新登录”。文档非公开收藏或评论使用 DocumentNotOpen=“文档状态不是公开的，无法收藏”（评论也复用该文案）；错误验证码为“验证码错误或已过期”，重复收藏使用“文档已收藏”（帖子同样），重复点赞为“禁止重复点赞”。其余特定错误按上表 handler 的 Fail 分支定位 constant/responseConstant.go，原始错误拼接由对应第三方库和输入决定。
