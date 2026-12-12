package io.github.wboat.mean.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest

class MeanManifestDetectorTest : LintDetectorTest() {
    override fun getDetector() = MeanManifestDetector()
    override fun getIssues() = mutableListOf(MeanIssues.exposed)

    fun testOnlyPublicEntryAndProtectedServices() {
        lint().files(
            xml(
                "AndroidManifest.xml",
                """
                <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.github.mangi.eta">
                    <application>
                        <activity android:name=".mean.shell.MeanActivity" android:exported="true" />
                        <provider android:name=".mean.files.Store" android:exported="false" />
                        <service android:name=".mean.engine.Engine" android:exported="true" android:permission="io.github.wboat.mean.BIND" />
                        <receiver android:name="io.github.mangi.eta.mean.time.Alarm" android:exported="true" />
                    </application>
                </manifest>
                """,
            ).indented(),
        ).run().expectErrorCount(1)
    }
}
