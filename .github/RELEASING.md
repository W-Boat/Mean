# Mean · 远程验证与个人签名

应用 ID 为 `io.github.wboat.mean`，源码命名空间保留 `io.github.mangi.eta`。全部开发完成后，默认手动启动 [日常精简构建](workflows/android.yml)。也可以使用 `gh workflow run android.yml -R W-Boat/Mean --ref main`。推送、标签和 PR 不触发验证。禁止本地构建、测试、Lint、检查脚本及模拟器。

日常流程先运行 Debug Lint，通过后并行运行三项作业。第一项验证网页并生成浏览器预览，第二项执行全部应用单测、Robolectric 与自定义规则用例，第三项构建并校验 ARM64 Debug APK。三项都成功后，由独立作业使用固定证书签发。下载 `Mean-debug` 中的 APK 和 `Mean-Web` 中的离线压缩包。`reports-lint`、`reports-junit`、`reports-web` 分别保存检查报告、测试报告和网页预览图。日常流程不使用真机额度或正式密钥。需要双变体、真机及正式交付时，使用下方的 [完整远程验证](workflows/android-release.yml)。

## 授权与运行

1. 在个人仓库配置下方的 `mean-devices` 环境。如需正式安装包，同时配置 `mean-release` 受保护环境。使用合成资料，不上传个人文稿、模型密钥、聊天记录和真实附件。
2. 检查默认分支上的完整提交与目标 SHA。进入 **Actions → Mean · 完整远程验证 → Run workflow**，选默认分支。确认开发完成并同意使用真机额度后勾选 `ready`。若需要正式签名和混淆包真机启动验证，再勾选 `sign_release`。工作流拒绝上游仓库和非默认分支。一次运行中的作业全部使用同一个提交。
3. 阅读运行摘要和制品。缺少远程设备配置时，真机作业会停止并标为失败，已经构建的 Debug APK 和报告仍可下载。未请求签名只代表本次验证 Debug，没有正式交付。签名或启动验证失败时，不得把临时候选包视为已交付包。
4. 发现问题后只改源码或配置。完成修复后重新手动验证完整候选提交。不要跳过用例或放宽规则来获得成功状态。此流程没有发布 GitHub Release 的权限。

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

| 作业 | 证据与判定 |
|---|---|
| Lint | Debug、Release 的 HTML、XML、SARIF 和日志。使用 [Mean 规则模块](../mean-lint/) 额外检查直连服务、输入连接归属、同步 I/O、隐私数据、通知与组件导出。沿用已有日期版本号的 `HighAppVersionCode` 单项例外。审阅新增警告和未解决的跨调用边界 |
| 逻辑 | 应用 JVM、Robolectric 和规则正反例。保存 HTML、JUnit XML 与日志。缺少 Mean 结果、失败或跳过 Mean 用例会阻断 |
| 构建 | 验证合并清单、应用 ID、主入口、最低系统、ARM64、测试目标与 runner、压缩包对齐及 Debug 签名。上传 `Mean-debug-*`、`Mean-unsigned-*`、混淆映射与 SHA-256 清单。`Mean-instrumentation.apk` 仅供测试框架使用 |
| ARM64 真机 | 保存实际设备信息、测试报告、录像和可用的性能数据。按配置核对有效仪器报告数量，拒绝空报告、跳过、失败与无录像的运行。原始资料由私有桶保存，访问按授权控制 |
| 个人签名 | `Mean-signed-pending-*` 是仅保留 1 天的过渡制品。正式制品 `Mean-release-*` 含 APK、证书验证结果、校验和与 `COMMIT`。未签名包保留 3 天，其余报告和通过验证的 APK 保留 14 天 |

静态检查只能确认可解析的调用、参数和清单声明，不能判断用户意图或证明运行时授权准确。仪器和 Robo 作业只证明已实现用例在所选设备上的结果。对照 [整体验收方案](../docs/MEAN_DEVELOPMENT_PLAN.md#整体验收) 单独记录每项证据与缺失项，不把有限机型或无真实服务商的合成用例外推为所有场景已通过。
