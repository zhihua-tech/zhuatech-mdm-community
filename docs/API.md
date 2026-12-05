# 接口与数据契约

## 个人目录视图（V19）

`GET /api/catalog-views/{domain}` 只返回本账号、本可读域的命名条件，不提供管理员代查或团队共享。每次读取按当前发布模型重验；不再兼容的旧视图标为 usable=false 并说明原因，不自动放宽或删掉失效条件。`POST` 同路径保存 `{"title":"待补登记","modelVersion":1,"criteria":{"q":"","status":"ACTIVE","filters":[{"field":"REG_NO","op":"EMPTY"}]}}`。最多 12 个，名称按全半角、空白及大小写归一后同账号同域不得重复。查询时按已有目录 API 重新鉴权，不保存命中主数据。`DELETE /api/catalog-views/{domain}/{id}` 仅移除本人的视图，绝不影响档案。审计只记操作、对象标识及域，不记查询值。

## 浏览完整发布版本链

- `GET /api/masters/{domain}/{code}/versions` 返回 anchor（打开列表时的版本）、items（最多 25 条，含版本号、业务状态、操作、模型版本、时间）及 nextBefore。继续查询传 `?at=原anchor&before=上次nextBefore`；列表期间发生新发布，不会重复或漏读原范围。没有续页时 nextBefore 为 null。列表不批量复制值快照或原申请号。
- `GET /api/masters/{domain}/{code}/versions/{revision}` 按需返回 snapshot 和**当时**的 model。与旧版详情摘要、版本对比行为一致：查看已发布档案不赋予查看其他人的审批单权限；changeId 仅在该经办人能查看原申请时返回。旧详情默认仍返回最近 100 条摘要；新控制台用 `versionPreview=false` 避免重复加载。分页历史包含停用、合并和撤销合并等已发布版本，不收录待审草稿。

## 已发布档案的属性筛选（V18）

`POST /api/masters/search`：用于浏览器业务账号，按账号域范围过滤，沿用目录分页。例：`{"domain":"EQUIPMENT","status":"ACTIVE","q":"","page":1,"filters":[{"field":"CAP","op":"BETWEEN","value":"2","upper":"10"},{"field":"DUE","op":"EMPTY"}]}`。字段来自该域当前的已发布模型，最多五个不同字段，条件须同时满足。EQ、EMPTY、PRESENT 对所有扩展字段可用；数值和日期额外支持 GTE、LTE、BETWEEN，均含边界。数值以十进制字符串传输；日期 YYYY-MM-DD。文本等值按全半角、大小写和连续空白归一；不是通配、前缀或全文搜索。字典要求模型枚举值，引用用档案编码。仅检查记录最新已发布快照；停用/合并记录仍可按对应状态检索。不查询历史版本或审批中的拟变更。请求值不写入业务审计，也不应进入网关请求体日志。

## 生效档案的引用路径

`GET /api/masters/{domain}/{code}/relation-paths?direction=INBOUND&depth=2`：INBOUND 找依赖本档案的业务对象；OUTBOUND 找本档案依赖的对象。限浏览器业务角色、本域生效档案，深度 1–3。结果含 root、direction、depth、recordLimit、truncated 及 items。每条 item 含终点档案摘要、距离、按探索顺序排列的 path；每一步 sourceDomain/sourceCode 的 field 指向 targetDomain/targetCode，与查询方向无关。仅返回一条最短可见路径，不是替代路径总数。一次最多返回 100 个其他档案、检查 240 条可见边，触顶而不能继续时标 truncated，不得据此判断不存在其他依赖。直接被引用关系的完整分页仍用 usages。查询不写业务数据。

## 从质量检查批量发起修订（V16）

根路径 `/api/quality/{domain}/runs/{run}/batches`。仅管理员和本域数据专员。缺值明细的 `repairable` 来自服务端：档案仍生效、该字段仍缺值、无未办结补录（包括本域同字段的其他检查），且当前账号有办理权限。值为 false 不代表有权查看其他人的草稿。

- `POST .../batches/preview` 和 `POST .../batches` 共用正文：`{"modelVersion":1,"reason":"核对台账","requestKey":"FIX-01","rows":[{"code":"A","revision":1,"value":"华东"},{"code":"B","revision":2,"value":"华南"}]}`。每次最多 25 个不同的编码。预检不写库，逐行返回规范值、警告及错误；唯一字段按规范值检查批内重复。创建时加锁重验，不接受部分成功。存在错误返回 422 及行原因。
- 请求号按经办人隔离。相同请求换序重发仍返回原批，改值、改原因或复用于另一检查则拒绝。产生每个编码一张普通修订单，不代签、不提交审批、不直接改黄金档案。
- `GET .../batches?page=1`、`GET .../batches/{batch}`：管理员查本域，专员查本人，返回各单状态、已发布/已撤销数。审核人仍从自己的审核队列办理有权查看的单据，不因其中一张待审而获得此批其他草稿的访问权。

## 首次复制与增量交接（V15）

仅启用 CHANGE_FEED 且绑定本域的 CONSUMER 账号可办理。要建立**新的目标域**，先请求 `POST /api/integrations/feed/initial/poll?domain=CUSTOMER&limit=50`。首次领取固定不可变截点。每页按业务编码取截至该点的最后一个发布事件（结构与增量完全一致，含停用及合并去向）。返回 progress（runId、cutoff、applied、complete）、receipt、lastPage 和 items。limit 为 1–200；重复领取未确认页时沿用原页大小和回执号。并发发布的新版不混进旧截点。

在目标库提交页面及本地回执号后，使用 `POST /api/integrations/feed/initial/receipt?domain=CUSTOMER` 发送 `{"receipt":"本页回执号","result":"APPLIED"}`。支持与增量相同的失败结果，失败不推进；相同成功回执在未被后续成功回执取代前可安全重投。即使空域，第一张空页也需确认。末页确认与启用正常增量游标同一事务，不接受自报截点。切换至普通 poll 后仅返回截点之后的发布。

首次复制不是任意重置游标；已领取过增量的账号不能启动新的初始化，普通增量回执不能代替初始化回执。另一套目标库应另配订阅账号。只读的无状态 feed 仍是独立接口，没有确认/推进效果。

## 黄金记录的字段沿革

- `GET /api/masters/{domain}/{code}/field-history?field=GRADE&atRevision=52`：固定在 V52，返回当时值、字段当时是否存在，以及最近 50 个档案版本内真正改变该字段的记录。使用相同的 atRevision 和字段，并把返回的 nextBefore 传为 before 继续向前检查。空 items 不一定代表结束，须检查 nextBefore。只有已发布的数据参与，清空有独立事件；缺前序的遗留版本标明未知。
- `GET /api/masters/{domain}/{code}/field-history/{revision}?field=GRADE`：按原审批单读取权返回发布依据。区分批次原始上报、字典转换、按优先级实际采信的来源和当时保存的观察值；质量补录返回对应的检查编号，撤销合并返回原合并单。该次未改此字段返回 404。只读用户可核对本域历史值，但无审批单号、原报数据和办理人。本接口不是外部 ETL 作业血缘系统。

## 模型草稿留档（V14，仅管理员本域）

- `GET /api/models/{domain}/draft-history?page=1`：每页 25 条，最新在前。可带 `publishedVersion=2` 只查最终发布为 V2 的一条修订链；同基准版但已撤销的另一轮修订不混入。
- `GET /api/models/{domain}/draft-history/{number}`：返回本次留档、直接前序、当时保存的模型定义与逐项差异。首次保存对比基准发布版，后续保存对比同一链的上次保存。definition.version 表示**依据的已发布版本**；只有 selected.publishedVersion 表示实际发布结果。只修改原因的记录可能没有字段差异。
- 留档号只是只读标识，不是草稿令牌。状态 OPEN / REPLACED / DISCARDED / PUBLISHED 分别表示当前、被下一次修改替换、撤销、发布。保存人、保存时间与办结人、办结时间单独记录。当前 token 下相同定义及原因重复保存不产生多余留档；过期 token 仍返回 409。查看记录不会恢复草稿，不能据留档号发起发布。
- 升级前已被覆盖的草稿不可恢复，升级时仍存在的草稿仅复制其现有定义和原因，未知保存人和时间保持为空。

## 模型版本对比

- `GET /api/models/{domain}/versions/compare?from=1&to=3`：本域控制台账号可对比任意两版已发布定义，要求 `0 < from < to`。版本不存在返回 404，跨域和机器账号返回 403。与档案值的 `/masters/.../versions/compare` 不同。
- `GET /api/models/{domain}/draft/compare?token=草稿令牌`：管理员查看草稿相对所依据发布版的差异。令牌已被替换、撤销或发布时返回 409。目标的 version 为 null，绝不把草稿当成已发布下一版。
- 两者均返回 `{domain,from,to,differences}`。版本描述包括发布人、时间和原因；老系统升级时缺失的信息保持 null。每条差异为 `{field,property,before,after}`；域级设置的 field 为 null。值为字符串数组，空数组表示没有值；数值上下界保持十进制精度，字典与来源优先级保留顺序。插入新字段会标明其位置，不误报其他字段整体移位。不同发布的定义也可能没有净差异。
- 从档案历史、变更申请可打开当时模型。控制台深链接：`#models?domain=域编码&version=2`（定义）、`#models?domain=域编码&from=1&to=3`（差异）。只读比较不会恢复旧模型或修改黄金档案。

## 来源字典及入站转换（V13）

控制台「数据导入」选定来源 →「来源字典」。按数据域、来源、字典字段和外部码精确转换；只处理 CHOICE，不推测名称，不跨来源借用，不修改非字典字段。不提供反向或多语言转换。

- `GET /api/choice-mappings/{domain}/{source}` 返回最新字典版本及该来源每个映射的现行记录（含停用）；`GET .../history?page=1` 按版本倒排、每页 25 条。管理员、数据专员、审核员限本域读取。
- 管理员 `PUT /api/choice-mappings/{domain}/{source}`：`{"field":"GRADE","external":"GD01","canonical":"甲级","enabled":true,"version":0,"modelVersion":1,"reason":"核对来源字典"}`。version 为读到的字典版本，初始为 0。外部码为 1–64 位 ASCII 编码（字母不区分大小写）；目标必须是现行选项，不允许占用标准值。停用不删除旧版本。一个来源在同一域最多登记 500 个字段与外部码组合。改模型导致映射失效或外部码遮蔽标准值时，发布影响与最终审批都会阻断。
- 导入预检将转换列在逐行 `translations`，包括原报值、标准值、具体命中的规则版本；原行不会被改写。预检返回的 `mappingVersion` 是**整个来源字典版本**，可能高于某一条规则版本。提交时传回能阻止预检后映射变动；不传时按本次事务的现行映射处理，兼容旧接入方。
- 唯一值匹配、仅关联来源、来源优先顺序处理和草稿校验均用转换值；提交审批时只读入库时保存的证据，不再翻译。批次原报文不变；原始内容相同的幂等重放返回旧申请。未命中映射则执行原字段及来源校验，不自动新增字典项。

## 生效层级浏览

`GET /api/hierarchies/{domain}?parent=上级编码&after=同层游标`：父节点省略为根层；返回模型上级字段编码和标题、从根到当前的 `path`（编码/名称/版本）、直属 `items`（含 hasChildren），及下一页 `nextCursor`，每页 25 条。使用本域生效档案与引用索引，跨域同名字段不计入下级；未配同域父字段 400，节点已失效 404，其他域和机器账号 403。页面入口位于具备自引用关系的数据域的主数据目录和生效档案详情。

新增下级或调整上级仍须建立普通变更单并独立审批。根节点上级为空，模型不能强制同域父字段必填。新挂接时检查祖先链和整支最深后代，任一节点至根的上级关系最多 100 条；提交后的下级变动可能使最终发布失败。仅展示单父、当前生效的树，不是多父关系图或历史组织模拟器。

## 日常字段完整性检查（V11）

管理员、数据专员可在自己的数据域发起检查并推进；审核员只读。普通只读用户和机器账号不能调用。检查不依赖变更订阅授权。根路径为 `/api/quality/{domain}/runs`：

| 请求 | 含义 |
|---|---|
| POST 根路径，`{field,modelVersion,requestKey}` | 冻结当时模型与本域发布水位；同一发起人相同请求重放返回原检查。同一字段同时只允许一个未完成检查。 |
| GET 根路径 `?page=1` / GET `/{id}` | 查看检查历史与检查点。待完成、已终止的部分结果不能当作全域完整率。 |
| POST `/{id}/step`，`{"after":"上次返回的after，首次为空串"}` | 按编码检查至多 100 个对象；重复或过期检查点只返回现进度。持续调用直到 FINISHED。无需持有客户端会话状态。 |
| POST `/{id}/cancel` | 管理员或发起人终止，保留已扫描部分；要重做需新建检查。 |
| GET `/{id}/gaps?page=1` | 取缺值明细、检查时版本、现行版本和 MISSING / FILLED / RETIRED / MERGED 状态。已修正结果仍保留历史观察。 |
| POST `/{id}/gaps/{code}/repair` | V12：从现场缺值创建单字段 UPDATE 草稿；传 `{value,revision,modelVersion,reason,requestKey}`，revision 是现行档案版本。返回正常变更单，不直接生效。相同用户和请求内容可重复提交；复用键但改变内容返回 409。 |
| GET `/{id}/gaps/{code}/repairs?page=1` | 本次检查中该档案历次办理，按次序倒排。无权阅读的申请只显示次序和 RESTRICTED，不返回申请号、经办人或时间。 |

同一域、档案、字段跨检查只允许一个未办结的补录申请；退回单继续编辑，撤销单可重新发起。经办人不能用此类单更改其他字段；原值已由其他流程补齐或目标已失效时不得再覆盖。缺值状态按现行黄金档案计算，办理进度按申请计算，两者不能互相推定。可在申请详情 `qualityOrigin` 追溯命中字段及当时档案版本。授权、四眼审批、发布订阅及操作审计沿用原治理链。

统计对象是截止时点本域**已生效**的黄金档案，每个编码取截止前最新发布快照；没有审批的草稿和截至当时已合并、停用的档案不计入。完整率分母为当次生效档案数，无记录展示“—”。可选字段未填仅供补录判断；指标绝非所有数据质量维度的综合分数。控制台关闭后保留断点，不会宣称在无人操作时自动扫描。

## 模型升版阻塞明细

保留管理员 `GET /api/models/{domain}/impact?token=草稿令牌` 的汇总和最多二十条样本。完整清单使用相同草稿令牌：

- `GET /api/models/{domain}/impact/records?token=…&after=…` 返回 `items[{code,name,revision,issues}]` 和 `nextCursor`。一页最多给出 25 个不兼容档案，按编码检查最多 250 个生效档案；即便本页为空，只要游标非空仍可继续。游标不可跨域、跨草稿复用来判断完成情况。这是实时清单，不是冻结快照。
- `GET /api/models/{domain}/impact/changes?token=…&page=1` 返回阻止升版的草稿、待审、退回申请及经办人，按 25 条分页。两接口沿用模型草稿的管理员权限；草稿被替换或办结须重新检查。
- 生效档案在正常修订和独立审批后才可能移出清单。新增必填字段在旧模型不存在时，应分两次升版：先发布可选字段、补值，再收紧为必填。明细不能绕过正式发布事务的全量复查。

## 带处理回执的订阅（V10）

旧 `GET /api/integrations/feed` 仍是无状态读取，翻页不产生处理回执。需要监控接收方处理进度时，使用下列协议。一个订阅账号只代表一个下游和一个域；独立处理的两个下游应分别建号。两个协议不共享进度，新启用回执从本域第一条已发布事件开始。

1. 使用已开通变更订阅的 CONSUMER 账号调用 `POST /api/integrations/feed/poll?domain=CUSTOMER&limit=50`。响应含 `confirmedCursor`、`receipt`、`items`；空批次无编号，不用回执。非空批次最多 200 条。未确认时再领，返回原批次，即使另指定条数也不会跳过或扩展。
2. 按事件顺序把业务修改和已处理 eventId **在目标系统同一事务**落库；遇到已处理的 eventId 跳过副作用。若本批只完成部分，不确认全批。批内可能只有合并事件的一半；可用 changeId 做业务关联。
3. 整批提交后调用 `POST /api/integrations/feed/receipt?domain=CUSTOMER`，请求示例 `{"receipt":"领取时返回的编号","result":"APPLIED"}`。成功返回 confirmedCursor。最近一笔成功回执可重放，不倒退游标。其他账号、过期或未发放的批号不能移动当前游标（409）。不得用管理员账号代签。
4. 失败可报 `TARGET_UNAVAILABLE`、`DATA_INVALID`、`TARGET_REJECTED`；不提交原始敏感报错，游标不变。连接中断且无法报告时保持待确认。退避后重领；不支持跳过失败批次或强制成功。
5. 管理员通过 `GET /api/feed-monitor?domain=CUSTOMER&page=1` 或「接入与分发 → 发布记录」查看每个账号已确认位置、在途条数、实际未确认数、错误分类和确认时间，可查看未确认事件及原审批申请。未启用回执的旧订阅方不推测其积压数；停用账号保留进度。成功与报告失败写操作审计。

这是接收方主动声明的**处理回执**，不是独立查验目标 ERP、主动推送、定时告警或端到端恰好一次保证。

**撤销合并（V8）**：在被合并档案而非保留方调用下表的 `unmerge`。GET 允许本域管理员、专员、审核员读取原单号、两个档案版本、恢复字段和转移条数。POST 仅管理员和专员可用，提交 `{"originalChange":"预览返回的原单号","reason":"撤销依据"}`。返回不可编辑的 UNMERGE 草稿；仍需提交并由另一人审核。普通创建接口不能发起该操作。无凭据、有入向引用、未结单或版本变化返回 409；违反当前字段质量规则返回 422。已发布的两条订阅事件分别携带同一恢复单号 `changeId` 和原合并单号 `reversesChangeId`（其他操作此字段为空）；下游需按事件游标取全，自行应用补偿。

上海如静知华信息科技有限公司 · [知华科技](https://www.zhuatech.cn/)

请求 base：`/api`。除 `GET /health` 和 `POST /login` 外，使用 `Authorization: Bearer <token>`。写入使用 JSON，正文不超过 512 KiB 且需给出 Content-Length。400 入参、401 认证、403 授权、404 不存在、409 版本/状态/编码冲突、422 质量问题、429 入口限频；可显示的错误返回 `message` 和适用的 `issues`。下述示例只用虚构记录。

| 操作 | 路径 |
|---|---|
| 登录、会话、退出、改密 | POST /login；GET /session；POST /logout；PUT /password |
| 查、建模型 | GET／POST /models |
| 查黄金记录及版本 | GET /masters?domain=MATERIAL&status=ACTIVE&q=转轴&page=1；GET /masters/MATERIAL/M-100 |
| 反查生效引用 | GET /masters/{domain}/{code}/usages?page=1 |
| 按来源编码定位黄金档案 | GET /source-lookup?domain=CUSTOMER&source=ERP&externalCode=EXT-8041 |
| 分页查看来源映射 | GET /masters/{domain}/{code}/source-keys?page=1 |
| 对比两个已发布版本 | GET /masters/{domain}/{code}/versions/compare?from=1&to=3 |
| 治理申请 | GET /changes?domain=MATERIAL&status=SUBMITTED&q=M-100&page=1；GET /changes/{id}；POST /changes/validate；POST /changes；PUT /changes/{id}?revision=1 |
| 提交／审核／退回／撤销 | POST /changes/{id}/submit、approve、reject、cancel |
| 预览／申请撤销已发布的合并 | GET／POST /masters/{domain}/{被合并编码}/unmerge |
| 来源与导入 | GET／POST /sources；POST /imports/preview；POST /imports；GET /imports?domain=MATERIAL&page=1；GET /imports/{batchId} |
| 加购集成 | POST /integrations/imports；GET /integrations/feed?domain=MATERIAL&cursor=0&limit=50 |
| 管理 | GET／POST /accounts；PUT /accounts/{username}/status；GET /audit?before={eventId} |

## 申请示例

已保存的申请使用 `GET /api/changes/{id}/check?revision=2`（传当前**申请版本**，不是黄金记录版本）。接口读取保存的字段及原始导入证据，只返回质量校验结果，不写入、不锁定记录。角色及域可见性与详情一致；已办结、申请版本过期、目标已变化等冲突返回 409。普通字段问题以 `issues` 返回；来源关联另核对唯一身份及外部编码未绑定。正式发布在独立事务中重验，不依赖预检结果。未保存的表单仍用原来的 POST 预检接口。

申请列表接受可选参数 `worklist`（默认 `ALL`，保持原语义）。`PREPARE` 供管理员、数据专员查询本人起草的草稿及退回件；`REVIEW` 供管理员、审核员查询已提交且非本人起草、非本人本次提交的申请，包括只能退回而不能发布的过期件。各视图均先按角色、数据域、工作清单、状态及搜索词筛选，再统计总数和分页。个人身份来自当前会话，不接受按他人账号调取个人清单。查询不是认领或锁单，实际办理仍校验最新版本、状态和独立审核资格。

来源反查只接受当前可读数据域、来源系统编码与完整外部编码，沿用导入的编码规范（不区分大小写；不支持通配符）。命中时返回单元素数组，含 `code,name,status,revision`；未命中为 `[]`。查询实际发布关系，合并后返回当前保留档案，已停用记录返回真实状态。接口属于控制台读取权限，不向接入或订阅账号开放。映射分页每页 25 条，按来源编码、外部编码排序，返回 `items[{source,externalCode}],total,page,size`。原详情默认保留最多 100 条摘要；客户端使用独立分页时可传 `?sourcePreview=false` 跳过摘要。

版本对比返回同一黄金记录的 `before` 和 `after` 两个快照，含版本号、变更单号、发布操作、发布时间、生命周期及字段；合并失效的版本另含当时的直接去向。要求 1 ≤ from < to，不限于详情列表的最近 100 版；非法顺序返回 400，未找到记录或版本返回 404。沿用档案详情的浏览角色和数据域授权，不包含草稿、办理意见或来源映射的历史快照。

档案详情的 `sameNameCandidates` 返回同域生效同名候选的 code、name、revision；排除自身，按编码排序，最多 20 条。非生效档案返回空数组。这是人工核对线索，不是匹配结论；保存逐字段合并仍用原 MERGE 申请接口，提交保留编码、两边版本及最终属性。

目录另提供 `GET /api/duplicate-groups?domain=…&after=…` 和 `GET /api/duplicate-groups/{key}?domain=…&after=…`。前者返回候选组（key、代表名称、档案数），后者返回组内生效档案。两者响应为 `{items,nextCursor}`，每页最多 25 条；第一次不传 after，后续原样传回 nextCursor，末页为 null。每次按当前库查询而非历史快照；域和角色校验与目录一致。

普通导入上报旧业务编码，只在该来源、外部键、本域及旧编码确有已发布关联证据，且旧编码的已发布合并链能到达同一映射目标时接受（最多 100 跳）；预检提示真实目标，申请原因保留旧编码。无历史映射的新来源仍不能利用该路径直接绑定已有档案。重放原批次继续返回原回执。

订阅事件增加 `changeId` 和 `operation` 字段；对历史版本也按已存档案修订关联，不需重放或重写历史。MERGE 两个事件可有相同 changeId，必须按 **eventId** 而非 changeId 对消费去重；后者仅用于关联同一业务操作。订阅账号不能凭此单号访问控制台审批详情。

**人工排除**：`POST /api/match-exclusions?domain=…`，正文 `{"a":"CRM-701","aRevision":1,"b":"ERP-801","bRevision":1,"reason":"登记证照不同"}`。档案必须是本域生效同名记录，核对依据必填。重复判定、过期版本或已消失的候选返回 409。管理员、数据专员可办理；浏览角色按域查台账。

`GET /api/match-exclusions?domain=…&page=1` 返回分页判定记录，状态 ACTIVE（当前有效）、STALE（档案版本变化）或 RESET（人工恢复）。`POST /api/match-exclusions/{id}/reset?domain=…` 须提交 `{"reason":"重新核对材料"}`，不删除判定记录。组成员接口可传 `anchor=业务编码`，仅返回仍需与该档案核对的其他成员。组档案数指仍有至少一个待核对对象的档案数，不是组合对数。

管理员创建模型时，DECIMAL 字段可指定闭区间，如 `{"code":"RATE","title":"良率（%）","type":"DECIMAL","required":true,"minimum":"0","maximum":"100"}`。两端使用十进制字符串（最多18位整数、6位小数），可只设一端，或均不设。非数值字段不得设置区间，下限不得高于上限；定义错误返回 400，业务数值越界按字段返回质量问题。启用后需经模型修订调整区间。

### 模型修订接口

模型属性 `nameRule` 支持 `EXACT`（规范化精确匹配，创建时默认）与 `CN_COMPANY`。后者对规范化名称仅尝试移除末尾一个“股份有限公司”“有限责任公司”或“有限公司”；去除后至少保留四个汉字，否则仍用原名。数据域的创建、修订草稿及冻结版本均包含该规则。旧客户端在修订请求中不传此属性时沿用现行草稿或生效定义。

档案详情新增 `matchCandidates`，最多 20 项；中文企业模式给出 `basis`，区分“名称一致”和“企业名称主体一致”。旧属性 `sameNameCandidates` 仍只返回规范化精确同名档案。分组游标属于当前域和规则；切换模型版本后从首页重新取数。新规则不更改外部键、唯一索引、已发布的排除结论或黄金档案值。

扩展字段的可选属性 `authoritySource` 指向已登记来源编码。例如额定压力字段可指定 `"authoritySource":"ERP"`。未指定时保持原有导入语义。来源规则编入模型版本，不需要新增数据库表。

- 单一权威来源：权威来源提供值时采信并做类型、必填、引用和唯一校验；未提供键时保留基准值；显式空值表示申请清空。非权威来源即使提供了值也不覆盖，新档案没有基准值则留空；必填缺值会阻止入库。CSV 缺少整列与列存在但单元格为空含义不同。
- 有序来源（V9）：字段例如 `{"code":"CAP","title":"额定流量","type":"DECIMAL","authoritySource":"ERP","fallbackSources":["CRM","PIM"]}`。最多四个备选，编码必须已登记，不区分大小写判重。显式空值撤回该来源的候选，缺键不变；按顺序选择首个非空候选。申请详情的 `authorityDecisions` 带 `priority,winner,candidates,action`；候选含 `value,batchKey,externalCode`。来源字段选值基于已发布版本，草稿、退回或撤销不影响其他申请；已有档案版本发生变化仍须重新导入。
- 仅关联来源：仍只核验身份并建立映射，不改任何黄金属性。人工治理申请、人工合并独立审批，不受来源接入规则替代。
- 普通导入命中模型采信规则时，审核详情 `GET /api/changes/{id}` 的 `authorityDecisions` 返回字段、当时的权威来源、输入是否存在、原值（去首尾空白）、选值和原因；规范化后的实际申请值在 `change.values`，未经规范化的来源输入在批次明细。此类导入草稿不允许改写；差错可撤销、以新批次重新导入。

以下路径前缀均为 `/api/models/{domain}`。管理操作仅限有本域权限的管理员。

| 方法 / 路径 | 说明 |
|---|---|
| GET /draft | 读取本域唯一草稿；未保存草稿时无响应正文 |
| PUT /draft | 提交 `{model,reason,token}`；model 为完整模型，version 为当前生效版本。首次 token 为空，后续须附上一次返回的 token |
| GET /impact?token=… | 返回 activeRecords、incompatible、openChanges 及两类阻断样本 records、changes（各最多 20 条） |
| POST /publish?token=… | 在写事务中重查影响，再生成下一版。草稿已变化、申请尚未办结或有档案不兼容时返回 409 |
| POST /discard?token=… | 作废该草稿，不改变生效版本 |
| GET /versions?before=N | 已发布定义倒序，每页最多 25 条；下一页传上一页最小版本号 |
| GET /versions/{version} | 读取该版字段快照；获授权的订阅账号也可读取其订阅域的指定版本 |

新建申请和来源批次可携带 `modelVersion`：新请求携带过期版本时被拒绝；旧客户端不传则使用当前模型，建议显式传入。对已成功批次的幂等重放仍可取回原回执。订阅事件中的 modelVersion 指**字段定义**版本，不是档案修订号，也不是订阅游标。

```json
{
  "domain": "MATERIAL", "code": "M-100", "operation": "CREATE",
  "baseRevision": 0, "reason": "新增来料编码",
  "values": {"NAME": "测试转轴", "UNIT": "件"}
}
```

保存返回 `id` 和申请自己的 `revision`。提交、退回、审批及撤销传 `{"revision":1,"note":"已核对资料"}`（使用实际申请版本）。审核批准重新校验记录基础版本与质量约束。在审核通过前，目录看不到新增或修订。修订、停用、合并提交目标黄金记录的 `baseRevision`；合并还要传 `mergeCode`、`mergeRevision`，以及保留记录最终采用的完整字段值。已停用和已合并编码不释放重用。

详情返回 `change,base,mergeBase,current,sources,published,history`。`base` 和 `mergeBase` 为申请所引用的固定版本属性，`current` 为当前记录，仅用于发现版本冲突；`published` 指向该申请实际发布的版本。审核员不读取未提交草稿或撤销件，数据专员只能打开自己的申请，所有角色均需通过数据域检查。

申请列表的 `q` 按申请单号或记录编码做不区分大小写的字面包含查询，不接受通配符；与状态、角色和数据域限制共同生效。反查引用只返回当前可读域内的生效引用；`total` 也按权限计算。同一记录的不同引用字段分别列出；已停用、已合并记录不再作为生效引用方。

合并申请详情的 `mergeCurrent` 是被合并方当前档案（不适用时为 `{}`），与固定历史快照 `mergeBase` 分开；`current` 指保留方。待审时任一方版本过期不能发布，审核员仍可退回。档案详情的 `versions[].mergedInto` 仅在该次快照为 MERGED 时返回，指向当次合并的直接保留编码，不反向改写旧快照。

## CSV 和 API 批次

按模型下载表头。CSV 必须为 UTF-8，包含 `EXTERNAL_CODE,CODE,NAME` 和模型所需属性，每批 1–100 行。对应 JSON：

```json
{
  "source": "ERP", "domain": "MATERIAL", "batchKey": "IMPORT-2026-001",
  "rows": [{"externalCode":"ERP-4711","businessCode":"M-100","values":{"NAME":"测试转轴","UNIT":"件"}}]
}
```

同一来源、域、批次号重试原内容和导入方式返回原回执；不同内容或方式返回 409。错误批次全部回滚。来源外部编码已绑定时，仅能更新对应黄金编码；新来源不能直接覆盖现有记录。可从来源导入不同业务编码并按规则人工合并；合并迁移跨系统编码映射。

对未使用的批次号，预检逐行返回编码格式、批内外部编码重复及可继续校验的业务问题，不因一条坏编码中断后续行。返回的 `rows[].row` 从 1 开始计数据记录，控制台再映射到原 CSV 的物理行号；`issues[].field` 区分 `EXTERNAL_CODE`、`CODE` 和属性字段。坏行不参与依赖有效编码的业务校验。有错误时 `ready=false`，正式提交不占用新批次号。文件无法解析、批头无效、权限或已有批次冲突仍是整批错误。

如果已经确认不同来源记录属于同一实体，可在控制台选择「仅关联来源」，或在人工导入请求体添加 `"linkExisting": true`。CSV 仍使用原表头，`CODE` 必须是目标生效黄金编码，至少提交一个与目标一致的模型唯一字段，已提供的其他唯一字段也不能冲突。没有唯一字段的模型不支持此方式。来源名称不作为唯一性依据，也不替换黄金名称。相同批次仍只接受每个业务编码一行。集成接入账号不能启用此模式。

预检返回 `LINK_SOURCE`，实际入库只生成关联草稿。普通新建／编辑申请接口不能创建或改写该操作。提交时必须说明同一实体的核对依据，审核员通过详情的 `sourceEvidence` 核对来源名称和唯一字段。发布会重验目标版本、身份及外部编码未被绑定，增加外部编码映射和发布版本，但黄金属性不变。版本失效或原始证据需要修正时，撤销原申请并使用新批次重新导入。

`POST /imports/preview` 与入库使用相同的 JSON，不入库或生成申请。返回 `ready,replay,rows`，其中每行包含 1 起始数据行序号、申请类型、错误/提示和同名候选编码；网页将序号还原为 CSV 物理行。返回 `ready` 不锁定数据，入库必须按当时数据库状态重验。基本结构错误直接返回 400 或 409。未完结的同来源外部编码不能再开一张申请；取回原回执不受影响，非管理员不能读取其他账号的批次。

## 下游协议

事件字段包含 `eventId,domain,code,revision,status,values,mergedInto,createdAt`。采用按域游标顺序拉取，处理完成再持久化 `nextCursor`，用 `eventId` 幂等消费；全局序号有空洞属正常。合并会生成来源失效和保留编码更新两个事件，`MERGED.mergedInto` 指向保留编码。一个审批事务内产生的多事件也可能被分页分开，下游不能假定整页等同于一个审批事务。

## 导入候选核对

`POST /api/imports/preview` 的行结果保留 `candidates`（名称候选编码），另有 `identityHits`。后者提供本域生效档案的 `code`、`revision`、命中的唯一字段 `fields`，以及本行提供的非空唯一标识是否全部一致的 `consistent`。仅在普通导入的新来源行被阻止且存在精确命中时提供身份线索；该标志不是写权限，也不能代替再次预检。机器账号不能调用人工预检。

只核对一行时，使用不同的批次号、同一来源与域、目标黄金编码、原始外部编码与原始属性，按既有 `linkExisting: true` 合同分别预检和生成草稿。不可按名称自动选取候选；不能将完整原批次切为关联模式代办。
