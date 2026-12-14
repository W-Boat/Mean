# Mean · 远程验证与个人签名

应用 ID 为 `io.github.wboat.mean`，源码命名空间保留 `io.github.mangi.eta`。两条工作流均仅允许手动触发。推送、标签和 PR 不会触发验证。禁止本地构建、测试、Lint、检查脚本及模拟器。

先核对授权、`W-Boat/Mean` 默认分支 `main` 和已审核候选的完整 40 位小写 SHA。两条入口都必填 `candidate_sha`，首个 Lint 作业在检出前对照运行事件的仓库、默认分支、`refs/heads/main` 和 `github.sha`。候选仍在其他分支、主线已移动、未获推送或运行授权时，保留差异和待验项，禁止自动合入或改填另一个提交。不要从运行时的分支尖端自动代填审核值。

只选一条获准的入口。日常授权使用 [日常精简构建](workflows/android.yml)。完整验证另需设备额度许可，正式签发另需明确授权。下列命令仅供获准后手动执行，`APPROVED_SHA` 代表已独立核对的固定候选提交。若仅获验证许可且未允许使用 Debug 证书，须先核对授权范围，两条入口均含固定 Debug 签名步骤。

```sh
# 日常验证
gh workflow run android.yml -R W-Boat/Mean --ref main -f candidate_sha="$APPROVED_SHA"

# 完整验证和设备，不签发 Release
gh workflow run android-release.yml -R W-Boat/Mean --ref main -f candidate_sha="$APPROVED_SHA" -f ready=true -f sign_release=false
```

日常流程先运行 Debug Lint，通过后并行运行三项作业。第一项验证网页并生成浏览器预览，第二项执行全部应用单测、Robolectric 与自定义规则用例，第三项构建并校验 ARM64 Debug APK。三项都成功后，由独立作业使用固定证书签发。下载 `Mean-debug` 中的 APK 和 `Mean-Web` 中的离线压缩包。`reports-lint`、`reports-junit`、`reports-web` 分别保存检查报告、测试报告和网页预览图。日常流程不使用真机额度或正式密钥。需要双变体、真机及正式交付时，使用下方的 [完整远程验证](workflows/android-release.yml)。

## 授权与运行

1. 在个人仓库配置下方的 `mean-devices` 环境。如需正式安装包，同时配置 `mean-release` 受保护环境。使用合成资料，不上传个人文稿、模型密钥、聊天记录和真实附件。
2. 进入 **Actions → Mean · 完整远程验证 → Run workflow**，选择 `main` 并填入已审核的 `candidate_sha`。确认开发完成并同意使用真机额度后勾选 `ready`。仅在正式签名和混淆包真机启动验证均获授权后勾选 `sign_release`。两个开关均默认关闭。一次运行中的作业全部使用同一个提交。
3. 阅读运行摘要和制品。缺少远程设备配置时，真机作业会停止并标为失败，已经构建的 Debug APK 和报告仍可下载。未请求签名只代表本次验证 Debug，没有正式交付。签名或启动验证失败时，不得把临时候选包视为已交付包。
4. 发现问题后只改源码或配置。完成修复后用新 SHA 从同一入口重新手动验证整个候选。不要跳过用例或放宽规则。此流程没有发布 GitHub Release 的权限。

两条工作流的默认令牌权限均为 `contents: read`。签名作业均使用 `permissions: {}` 且不检出仓库。仅 `mean-devices` 的设备作业有额外 `id-token: write`。环境名与工作流配置无法证明 GitHub 端已开启审核。运行前查阅环境保护规则、可用凭据、审批人和设备预算，在运行记录中核对实际批准情况，勿向报告复制密钥。

## 固定证书与包体

`mean-debug` 与 `mean-release` 限定 `main` 分支。两套签名库都是 PKCS12，密钥不提供给构建作业。调试环境使用 `MEAN_DEBUG_KEYSTORE_BASE64` 和 `MEAN_DEBUG_PASSWORD` 两个 Secret，别名 `mean-debug`。变量 `MEAN_DEBUG_CERT_SHA256` 对应证书指纹。正式环境见下文。工作流同时比对固定指纹，缺失时停止，禁止自动更换证书。

| 渠道 | 证书 SHA-256 |
|---|---|
| Debug | `28E97DFED7DA8754074693E2BEF022C03128CC1CB0E5B51FA46FF5AC12314494` |
| Release | `D9A17634A03251FE182955FD91C181196B48622F06391DB3A5BC9258AC983FA9` |

`internal-debug` 为重签前中间产物，不用于安装更新。`Mean-debug` 包含固定签名版及同证书测试包。Release 使用 ARM64 过滤、R8 代码与资源裁剪、语言过滤和 Zopfli 二次压缩。保留原有授权文件和本地 OCR 资源。工作流逐项核对 ZIP 内容，保留更小的包并记录压缩前后大小和 DEX、资源、原生库贡献。

## `mean-devices` 环境

由 GitHub 托管的 Linux 作业通过 [Google 身份联合](https://github.com/google-github-actions/auth) 和 [Cloud CLI](https://github.com/google-github-actions/setup-gcloud) 调用 [Firebase Test Lab](https://firebase.google.com/docs/test-lab/android/command-line)。真机占用会消耗配额，可能计费。使用有预算与额度控制的独立项目，启用 Cloud Testing、Cloud Tool Results、Cloud Storage 和服务账户凭证相关 API。结果使用私有桶并设置自动过期。授予服务账户运行 Test Lab 和读取结果所需权限，向该桶及测试服务代理授予必要的对象读写权限。禁止公开结果桶。

将 GitHub OIDC 身份提供方限定于个人仓库 ID、默认分支、该工作流和 `mean-devices` 环境，授权专用服务账号的 Workload Identity User。环境也限制在受保护的默认分支，只对已审核的工作流与脚本放行。无需上传 Google 长期密钥。

| 环境变量 | 内容 |
|---|---|
| `MEAN_WIF_PROVIDER` | 完整资源名 `projects/项目数字编号/locations/global/workloadIdentityPools/池名/providers/提供方名` |
| `MEAN_FTL_ACCOUNT` | 测试专用服务账户邮箱 |
| `MEAN_FTL_PROJECT` | 启用 Firebase Test Lab 的项目 ID |
| `MEAN_FTL_BUCKET` | 私有结果桶名，省略 `gs://` |
| `MEAN_FTL_DEVICES` | 来自 [Test Lab 设备目录](https://firebase.google.com/docs/test-lab/reference/testing/rest/v1/testEnvironmentCatalog) 的 `modelId:versionId`，多台用英文逗号分隔，不加空格。每个组合各占用一次设备测试 |

[真机作业](actions/test-lab/run.sh) 查询 [Android 设备目录 API](https://firebase.google.com/docs/test-lab/reference/testing/rest/v1/testEnvironmentCatalog/get)，按设备型号、该型号的系统版本、`PHYSICAL`、`arm64-v8a` 和 API 34+ 逐项核对。禁止自动换成模拟器。仪器测试每设备上限 20 分钟，签名后 Robo 启动探测每设备上限 2 分钟。可用机型由服务端决定。需检查 HyperOS、中文 IME 或 120 Hz 时应保留实际设备、系统及相关观测数据。仅有机型名称和录像不能证明相应指标已达到。目录未提供目标 ROM 时，应把这项列为未验证。

## `mean-release` 环境

只允许受保护的默认分支访问，启用审批与禁止自批，逐次核对候选 SHA 和前置报告。保管好长期发布证书的独立离线备份。只将下列值保存在该环境，不要把密钥加入仓库、构建参数、项目设置或普通仓库变量。

| 名称 | 类型 | 内容 |
|---|---|---|
| `MEAN_RELEASE_KEYSTORE_BASE64` | Secret | 个人签名库的单行 Base64 |
| `MEAN_RELEASE_STORE_PASSWORD` | Secret | 签名库口令 |
| `MEAN_RELEASE_KEY_ALIAS` | Secret | 证书别名 |
| `MEAN_RELEASE_KEY_PASSWORD` | Secret | 私钥口令 |
| `MEAN_RELEASE_CERT_SHA256` | Variable | 从可信来源独立取得的签名证书 SHA-256，64 位十六进制，可带冒号 |

正式签名作业只下载同一运行的未签名候选包，核对提交与摘要，直接用 Android SDK `apksigner` 签名和核对证书指纹。不检出源码，不运行 Gradle，不共享测试服务身份。密钥文件临时创建，退出立即清理。签名包交给单独的 Test Lab 作业进行 Robo 启动探测，通过后才生成 `Mean-release-*` 制品。Debug 与 Release 使用同一个应用 ID、签名不同，不能互相覆盖安装。切换渠道前须保留可恢复备份。

## 证据与放行条件

### 静态渲染和浏览器

日常流程在 `reports-junit-<SHA>` 和 `reports-web-<SHA>` 分别交付原生与浏览器清单。完整流程将两组都保存在 `junit-<SHA>`。每组目录含 `manifest.json`。先核对每张图的 `sha`、`run_id`、`run_attempt` 与 Actions 运行链接，再按 `path` 和 `sha256` 校验下载内容。`generated_utc` 取本次写图完成时运行器记录的 UTC 文件修改时间。`source` 区分 Robolectric、Chrome 模拟消息端口、离线文件、手册、书桌和 Canvas 导出。任何身份不匹配的图片只作历史对照。仅重跑某个作业时，上次尝试的图片不能填补本次缺图。

[清单检查](ci/visual-evidence.py) 要求生成前目录为空，验证检出提交，拒绝超出生成时段、缺少必选图、空文件、PNG 头或校验码错误、尺寸无效和不完整的图。审阅时对齐稿件、主题、字号、视口及滚动位置。清单通过只说明素材齐全，仍需人眼比对和设备观测。

| 目录 | 必选画面 | 核对重点 |
|---|---|---|
| `app/build/reports/mean-paper/` | 原 43 张与 V2.1 新增的 31 张，共 74 张 | 空纸、键盘、选区、四张卡、工具、试写、手势、输入预览、提问与反馈、伙伴、文稿存取、设置子页、静听、清理及撤销、返回、语音、快捷键编排、模板、人格、记忆、阅读、OLED、横屏、平板、320 dp 字号 1.3 和 390 dp 字号 2.0 |
| `web-preview/` | `phone-320-` 和 `phone-390-` 各 6 个路由及 1 张 `last-line`，共 14 张手机图 | 末字实际可滚到、遮挡与操作命中、切页草稿、停止、暗色低高度和减弱动效 |
| `web-preview/` | `desktop`、`compact`、`offline` 各 6 张，加 `desktop-chat` 和 `poster`，共 20 张 | 手册、目录示例、检索、空书桌、阅读、导出、合成配对对话、PNG 长图 |

### 合成时机与费用记录

日常的 `reports-junit-<SHA>` 和完整的 `junit-<SHA>` 都归档 `app/build/test-results/**/*.xml`。在 `testDebugUnitTest/` 下查看以下两个 JUnit 文件中的 `system-out`。Gradle 控制台可能不回显标准输出，应保留原始 XML。缺文件、空输出或失败记录均不能作为通过证据。

- `TEST-io.github.mangi.eta.mean.mind.TimingHoldoutTest.xml` 中按 `MEAN_TIMING_HOLDOUT` 查找各个合成人物，按 `MEAN_TIMING_HOLDOUT actor=all` 查找汇总。核对每百次合格停顿误打扰、无符号命中率和问号基线、主动漏答、偏好撤回、独处与禁用时是否发生干预。结果只适用于该时间留出集。
- `TEST-io.github.mangi.eta.mean.engine.CostEvidenceTest.xml` 中 `MEAN_COST_V1` 后的单行 JSON 描述 `river-v1` 合成稿和 `fixture-v1` 模型。对照整稿、检索和长短答时，先核对第 17 和 89 页的关键证据。漏答、错引、取消或未知价不得计为节省。`estimatedCny` 和 `eligibleDeltaCnyVsFull` 使用合成单价。`plannedAdditionalCalls` 只表示模拟计划，实际网络调用数为零。首字时延和服务商账单留空。

### 真机录像与压力记录

完整入口为每种模式生成 `test-lab-<mode>-<SHA>-<run_id>-<run_attempt>`。私有桶按 `mean/<SHA>/<run_id>-<run_attempt>/<mode>` 隔离。解压制品后使用 `replay.html` 在 1×、0.5×、0.25× 切换同一原始 MP4。不得剪辑、补帧或跨设备拼接。`device-manifest.json` 记录选择、录像、仪器测量文件摘要与缺项。`selection.jsonl` 保留设备目录信息，`run.log` 和 JUnit 用于核对实际作业结果。

- `story.json` 记录同一场景从空纸到独写、后台归来与 Activity 重建的事件顺序，时间相对于测试开始。定位原片时对齐第一步，录像可能还含其他用例。`MoonStoryDeviceTest` 用真实输入连接提交组词和 `@`，离线提交指令，以合成短候选检查右滑接纳、引号、继续输入打断、切换与反向拖动、清理和撤销。回答卡内的“反过来呢？”在离线时作为新问题，断言它没有关联父回答。单独的 `syntheticParentIsBoundToTheSelectedExchangeBeforeOfflineFallback` 通过合成记录和显式父标识检查关联与失效拒绝。两项都不能证明中文输入法候选窗、服务商质量、线上追问、自动预测时机或进程死亡恢复。
- `pressure-100000.json` 与 `pressure-300000.json` 分别记录中文合成稿 UTF-16 长度、60 次逐字输入、并发段落重建与合成流投递。`input_only_p95_ms` 量到输入调用返回。`input_to_frame_commit_p95_ms` 量到新字基线位于编辑器可见区后的首个硬件帧提交回调。屏幕实际扫描输出时间 `physical_display_p95_ms` 留空。使用原始纳秒样本计算最近秩 P95，帧提交代理目标 ≤50 ms。
- `story.json` 的 `card_motion` 单独测量四次切卡和一次反向拖动的窗口帧。该窗口和两个长稿压力窗口分别按 `FrameMetrics.TOTAL_DURATION > DEADLINE` 计算错帧，目标 <3%。记录丢失的回调，缺样不能放行。窗口还可能包含光标、键盘等同时绘制的内容。
- `refresh_hz` 记录采样设备的刷新率，`observed_fps` 为采样有效帧数除以窗口时长。PSS 为抽样峰值。电量计仅记录整机充电状态与起止微安时，硬件不支持时填空。结合 Test Lab 性能数据核对，充电或短时读数不能换算为应用长期耗电。60 Hz、120 Hz、HyperOS、TalkBack、系统关闭动画、真实中文输入法、冷启动和进程终止恢复逐项记录可获得的证据。
- [真机清单检查](ci/device-evidence.py) 按 `modelId-versionId-…` 设备结果目录匹配选择清单，要求每台均有非空录像。若服务返回的命名或拉取层级不同，先保留原始材料并核实对应关系，当前检查会阻断。仪器模式要求连续场景与压力测试，以及混编保护、最后一份附件移除、提醒句只讨论、取消指令不落稿和父回答关联这五项回归用例。另查上述三份报告、运行身份与设备信息，从原始数据复算 P95 和错帧率，失败时仍尝试上传现有材料。Robo 仅作独立的 Release 启动探测。日常入口的设备、正式签名和启动探测均记为未验证。

### 作业核对表

| 作业 | 证据与判定 |
|---|---|
| Lint | Debug、Release 的 HTML、XML、SARIF 和日志。使用 [Mean 规则模块](../mean-lint/) 额外检查直连服务、输入连接归属、同步 I/O、隐私数据、通知与组件导出。沿用已有日期版本号的 `HighAppVersionCode` 单项例外。审阅新增警告和未解决的跨调用边界 |
| 逻辑 | 应用 JVM、Robolectric 和规则正反例。保存 HTML、JUnit XML 与日志。缺少 Mean 结果、失败或跳过 Mean 用例会阻断 |
| 构建 | 验证合并清单、应用 ID、主入口、最低系统、ARM64、测试目标与 runner、压缩包对齐及 Debug 签名。上传 `Mean-debug-*`、`Mean-unsigned-*`、混淆映射与 SHA-256 清单。`Mean-instrumentation.apk` 仅供测试框架使用 |
| ARM64 真机 | 保存实际设备信息、测试报告、录像和可用的性能数据。按配置核对有效仪器报告数量，拒绝空报告、跳过、失败与无录像的运行。原始资料由私有桶保存，访问按授权控制 |
| 个人签名 | `Mean-signed-pending-*` 是仅保留 1 天的过渡制品。正式制品 `Mean-release-*` 含 APK、证书验证结果、校验和与 `COMMIT`。未签名包保留 3 天，其余报告和通过验证的 APK 保留 14 天 |

静态检查只能确认可解析的调用、参数和清单声明，不能判断用户意图或证明运行时授权准确。仪器和 Robo 作业只证明已实现用例在所选设备上的结果。对照 [整体验收方案](../docs/MEAN_DEVELOPMENT_PLAN.md#整体验收) 单独记录每项证据与缺失项，不把有限机型或无真实服务商的合成用例外推为所有场景已通过。
