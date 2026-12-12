package io.github.wboat.mean.lint

import com.android.SdkConstants.ANDROID_URI
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.XmlContext
import com.android.tools.lint.detector.api.XmlScanner
import org.w3c.dom.Element

class MeanManifestDetector : Detector(), XmlScanner {
    override fun getApplicableElements() = listOf("activity", "activity-alias", "service", "provider", "receiver")

    override fun visitElement(context: XmlContext, element: Element) {
        if (element.getAttributeNS(ANDROID_URI, "exported") != "true") return
        if (element.getAttributeNS(ANDROID_URI, "permission").isNotBlank()) return
        val name = element.getAttributeNS(ANDROID_URI, "name").removePrefix("io.github.mangi.eta")
        if (!name.startsWith(".mean.") && !name.startsWith("io.github.wboat.mean.")) return
        if (element.tagName == "activity" && name == ".mean.shell.MeanActivity") return
        context.report(
            MeanIssues.exposed, element, context.getNameLocation(element),
            "请将 $name 设为非导出或为它声明调用权限",
        )
    }
}
