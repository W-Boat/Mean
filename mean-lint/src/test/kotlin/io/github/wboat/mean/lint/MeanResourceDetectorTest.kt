package io.github.wboat.mean.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest

class MeanResourceDetectorTest : LintDetectorTest() {
    override fun getDetector() = MeanResourceDetector()
    override fun getIssues() = mutableListOf(MeanIssues.credential)

    fun testCredentialValueButNotFieldLabel() {
        lint().files(
            xml(
                "res/values/strings.xml",
                """
                <resources>
                    <string name="mean_provider_api_key">synthetic_value_for_lint_specimen</string>
                    <string name="mean_api_key">API 密钥</string>
                    <string name="mean_password">@string/label</string>
                    <string name="label">Password</string>
                </resources>
                """,
            ).indented(),
        ).run().expectErrorCount(1)
    }
}
