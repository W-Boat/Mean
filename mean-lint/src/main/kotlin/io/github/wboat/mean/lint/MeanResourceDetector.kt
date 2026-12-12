package io.github.wboat.mean.lint

import com.android.tools.lint.detector.api.ResourceXmlDetector
import com.android.tools.lint.detector.api.XmlContext
import org.w3c.dom.Element

class MeanResourceDetector : ResourceXmlDetector() {
    override fun getApplicableElements() = listOf("string", "item")

    override fun visitElement(context: XmlContext, element: Element) {
        val value = element.textContent.trim()
        val key = element.getAttribute("name")
        val bundledSecret = value.startsWith("-----BEGIN PRIVATE KEY-----") ||
            (key.startsWith("mean_") && credentialName.containsMatchIn(key) && token.matches(value))
        if (bundledSecret) {
            // Deliberately report the resource name only. Never interpolate the value into diagnostics.
            context.report(MeanIssues.credential, element, context.getNameLocation(element), "请移除资源中的密钥")
        }
    }

    private companion object {
        val credentialName = Regex("_(api_key|credential|access_token|refresh_token|password|private_key)$")
        val token = Regex("[a-zA-Z0-9_./+=-]{24,}")
    }
}
