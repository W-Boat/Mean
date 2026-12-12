package io.github.wboat.mean.lint

import com.android.tools.lint.client.api.IssueRegistry
import com.android.tools.lint.client.api.Vendor
import com.android.tools.lint.detector.api.CURRENT_API
import com.android.tools.lint.detector.api.Category
import com.android.tools.lint.detector.api.Implementation
import com.android.tools.lint.detector.api.Issue
import com.android.tools.lint.detector.api.Scope
import com.android.tools.lint.detector.api.Severity

class MeanIssueRegistry : IssueRegistry() {
    override val api = CURRENT_API
    override val minApi = CURRENT_API
    override val vendor = Vendor(vendorName = "Mean")
    override val issues = MeanIssues.source + MeanIssues.exposed + MeanIssues.credential
}

internal object MeanIssues {
    private val code = Implementation(MeanSourceDetector::class.java, Scope.JAVA_FILE_SCOPE)
    private fun boundary(id: String, title: String, explanation: String) = Issue.create(
        id, title, explanation, Category.SECURITY, 9, Severity.ERROR, code,
    )

    val gateway = boundary(
        "MeanGateway", "交互层绕过授权直接调用外部服务",
        "编辑、卡片、附件和意图层只应产生请求。通过引擎统一检查离线策略、预算、工具权限和取消状态。",
    )
    val input = boundary(
        "MeanInputOwnership", "伙伴渲染器写入了用户输入连接",
        "用户输入连接只属于输入法。伙伴内容应通过带版本的文稿事务更新，避免替换组词或用户选区。",
    )
    val io = Issue.create(
        "MeanBlockingInput", "输入或绘制路径包含同步 I/O",
        "同步读取文件和网络会阻塞输入与动画。应从已准备好的快照绘制，在后台处理数据。",
        Category.PERFORMANCE, 8, Severity.ERROR, code,
    )
    val privateData = boundary(
        "MeanPrivateData", "私密文稿或凭据跨越了数据边界",
        "请按文稿或作品限定学习范围。日志只允许记录操作类型、状态和统计值。",
    )
    val notifications = boundary(
        "MeanPrivateNotification", "通知缺少隐私保护",
        "定时通知必须明确使用 PRIVATE 或 SECRET，并只生成不可变的 PendingIntent。",
    )
    val source = listOf(gateway, input, io, privateData, notifications)
    val exposed = Issue.create(
        "MeanExportedComponent", "新增组件对外开放却未受权限保护",
        "只公开 Mean 的启动与分享入口。其他 Mean 组件请关闭导出或声明调用方必须持有的权限。",
        Category.SECURITY, 10, Severity.ERROR,
        Implementation(MeanManifestDetector::class.java, Scope.MANIFEST_SCOPE),
    )
    val credential = Issue.create(
        "MeanBundledCredential", "凭据将被打包进应用资源",
        "密钥应由用户在设备上设置并保存在受保护的存储中。请移除资源内的凭据并轮换已经泄露的密钥。",
        Category.SECURITY, 10, Severity.ERROR,
        Implementation(MeanResourceDetector::class.java, Scope.RESOURCE_FILE_SCOPE),
    )
}
