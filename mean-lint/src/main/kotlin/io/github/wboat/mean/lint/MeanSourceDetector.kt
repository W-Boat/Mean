package io.github.wboat.mean.lint

import com.android.tools.lint.detector.api.ConstantEvaluator
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Issue
import com.android.tools.lint.detector.api.JavaContext
import com.android.tools.lint.detector.api.SourceCodeScanner
import com.intellij.psi.PsiMethod
import org.jetbrains.uast.UCallExpression
import org.jetbrains.uast.UElement
import org.jetbrains.uast.UFile
import org.jetbrains.uast.UMethod
import org.jetbrains.uast.UClass

/** Check resolved owners, not arbitrary methods named build(), execute() or write(). */
class MeanSourceDetector : Detector(), SourceCodeScanner {
    override fun getApplicableMethodNames() = (
        externalCalls + imeWrites + blockingCalls + logCalls + unscopedReads +
            pendingIntents + setOf("build", "setVisibility")
        ).toList()

    override fun visitMethodCall(context: JavaContext, node: UCallExpression, method: PsiMethod) {
        val owner = method.containingClass?.qualifiedName ?: return
        val parents = generateSequence<UElement>(node) { it.uastParent }.toList()
        val pkg = parents.filterIsInstance<UFile>().firstOrNull()?.packageName ?: return
        if (!pkg.startsWith("io.github.mangi.eta.mean.")) return
        val module = pkg.removePrefix("io.github.mangi.eta.mean.").substringBefore('.')
        val caller = parents.filterIsInstance<UMethod>().firstOrNull()?.name.orEmpty()
        val enclosing = parents.filterIsInstance<UClass>().mapNotNull { it.name }
        val name = method.name

        fun deny(issue: Issue, explanation: String) {
            context.report(issue, node, context.getNameLocation(node), explanation)
        }

        val provider = owner.startsWith("io.github.mangi.eta.agent.") &&
            (owner.contains("ProviderClient") || owner.contains("AgentLoop") || owner.contains("ToolExecutor"))
        val network = owner.startsWith("okhttp3.") || owner == "java.net.URL" ||
            owner == "java.net.URLConnection" || owner == "java.net.HttpURLConnection"
        if (module in interactionModules && name in externalCalls && (provider || network)) {
            deny(MeanIssues.gateway, "请经引擎授权后再调用 $owner.$name")
        }
        if (name in imeWrites && (owner == "android.view.inputmethod.InputConnection" ||
                owner == "android.view.inputmethod.BaseInputConnection") &&
            (module != "editor" || enclosing.any { assistantClass.containsMatchIn(it) } || assistantClass.containsMatchIn(caller))
        ) {
            deny(MeanIssues.input, "伙伴生成内容不能直接调用 InputConnection.$name")
        }
        if (name in blockingCalls && (network || owner.startsWith("java.io.") ||
                owner.startsWith("java.nio.file.") || owner.startsWith("kotlin.io.") ||
                owner == "android.content.ContentResolver") &&
            parents.filterIsInstance<UMethod>().any { it.name in inputCallbacks }
        ) {
            deny(MeanIssues.io, "请将同步 $name 移出输入或绘制回调")
        }
        if (module == "mind" && name in unscopedReads && owner.startsWith("io.github.mangi.eta.mean.library.")) {
            deny(MeanIssues.privateData, "学习只能读取已授权的文稿片段")
        }
        if (name in logCalls && owner in loggers && node.valueArguments.any { arg ->
                val type = arg.getExpressionType()?.canonicalText.orEmpty()
                sensitiveType.containsMatchIn(type) || sensitiveName.containsMatchIn(arg.asSourceString())
            }) {
            deny(MeanIssues.privateData, "请勿记录原始文稿、提示词、附件内容或凭据")
        }
        if (owner == "android.app.PendingIntent" && name in pendingIntents) {
            val flags = node.valueArguments.getOrNull(3) ?: return
            val constant = (ConstantEvaluator.evaluate(context, flags) as? Number)?.toInt()
            val immutable = if (constant == null) "FLAG_IMMUTABLE" in flags.asSourceString() &&
                "FLAG_MUTABLE" !in flags.asSourceString()
            else constant and 0x04000000 != 0 && constant and 0x02000000 == 0
            if (!immutable) deny(MeanIssues.notifications, "请显式使用 FLAG_IMMUTABLE")
        }
        if (owner in notificationBuilders) {
            if (name == "setVisibility" && node.valueArguments.firstOrNull()?.let {
                    val value = ConstantEvaluator.evaluate(context, it) as? Number
                    if (value == null) !privateVisibility.containsMatchIn(it.asSourceString())
                    else value.toInt() !in -1..0
                } == true
            ) deny(MeanIssues.notifications, "通知必须使用 PRIVATE 或 SECRET")
            if (name == "build" && node.receiver?.asSourceString()?.contains("setVisibility(") != true) {
                val source = parents.filterIsInstance<UMethod>().firstOrNull()?.sourcePsi?.text.orEmpty()
                if (!visibilityCall.containsMatchIn(source)) {
                    deny(MeanIssues.notifications, "构建通知前请在该方法中明确设置锁屏可见性")
                }
            }
        }
    }

    private companion object {
        val interactionModules = setOf("editor", "shell", "mind", "files", "cards", "ui")
        val externalCalls = setOf("newCall", "execute", "executeTool", "enqueue", "run", "stream", "complete", "getClient", "openConnection", "openStream")
        val imeWrites = setOf("commitText", "setComposingText", "deleteSurroundingText", "deleteSurroundingTextInCodePoints", "replaceText")
        val assistantClass = Regex("(?i)assistant|partner|ghost|suggestion|copilot|aicursor|aiwriter|answerlayer|replylayer")
        val blockingCalls = setOf("readAllBytes", "readText", "writeText", "readBytes", "writeBytes", "openInputStream", "openOutputStream", "openStream", "execute", "connect", "getInputStream")
        val inputCallbacks = setOf("onDraw", "onTextChanged", "beforeTextChanged", "afterTextChanged", "onTouchEvent", "commitText", "setComposingText")
        val unscopedReads = setOf("all", "list", "listAll", "readAll", "getAllDocuments", "allDocuments", "allPapers")
        val loggers = setOf("android.util.Log", "java.io.PrintStream", "kotlin.io.ConsoleKt", "io.github.mangi.eta.core.AndroidAgentLogger")
        val logCalls = setOf("v", "d", "i", "w", "e", "wtf", "debug", "warn", "error", "print", "println")
        val sensitiveName = Regex("(?i)\\b(prompt|apiKey|accessToken|refreshToken|credential|password|paperText|documentText|attachmentContent|privateKey)\\b")
        val sensitiveType = Regex("\\.(Paper|Reply|MeanRequest|Document|PaperBlock|ProviderCredential|AttachmentContent)([?>,]|$)")
        val pendingIntents = setOf("getActivity", "getActivities", "getService", "getBroadcast", "getForegroundService")
        val notificationBuilders = setOf("android.app.Notification.Builder", "androidx.core.app.NotificationCompat.Builder")
        val privateVisibility = Regex("VISIBILITY_(PRIVATE|SECRET)")
        val visibilityCall = Regex("\\bsetVisibility\\s*\\(")
    }
}
