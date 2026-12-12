package io.github.wboat.mean.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest
import com.android.tools.lint.checks.infrastructure.TestMode

class MeanSourceDetectorTest : LintDetectorTest() {
    override fun getDetector() = MeanSourceDetector()
    override fun getIssues() = MeanIssues.source.toMutableList()

    fun testInteractiveNetworkAndInputIO() {
        lint().files(
            java(
                """
                package io.github.mangi.eta.mean.shell;
                import java.net.URL;
                import java.nio.file.Files;
                import java.nio.file.Path;
                class PromptView {
                    void lookup(URL url) throws Exception { url.openConnection(); }
                    void onDraw(Path file) throws Exception { Files.readAllBytes(file); }
                }
                """,
            ).indented(),
        ).run().expectErrorCount(2)
    }

    fun testEngineGatewayAndWorkerRemainUsable() {
        lint().files(
            kotlin(
                """
                package io.github.mangi.eta.mean.engine
                import java.net.URL
                import java.nio.file.Files
                import java.nio.file.Path
                class AuthorizedWorker {
                    fun task(url: URL, file: Path) {
                        url.openConnection()
                        Files.readAllBytes(file)
                    }
                }
                """,
            ).indented(),
        ).run().expectClean()
    }

    fun testInputConnectionOwner() {
        lint().files(
            java(
                """
                package io.github.mangi.eta.mean.editor;
                import android.view.inputmethod.InputConnection;
                class PartnerOverlay {
                    void render(InputConnection target) { target.commitText("no", 1); }
                }
                class InputBridge {
                    void userInput(InputConnection target) { target.commitText("yes", 1); }
                }
                """,
            ).indented(),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(1)
    }

    fun testFileCannotExecuteToolByItself() {
        lint().files(
            java(
                """
                package io.github.mangi.eta.agent.tool;
                public class ToolExecutor { public void execute() {} }
                """,
            ).indented(),
            kotlin(
                """
                package io.github.mangi.eta.mean.files
                import io.github.mangi.eta.agent.tool.ToolExecutor
                class Attachment {
                    fun parse(tool: ToolExecutor) { tool.execute() }
                }
                """,
            ).indented(),
        ).run().expectErrorCount(1)
    }

    fun testScopedMemoryAndRedaction() {
        lint().files(
            java(
                """
                package io.github.mangi.eta.mean.library;
                public class Papers {
                    public String listAll() { return "all"; }
                    public String get(String id) { return id; }
                }
                """,
            ).indented(),
            kotlin(
                """
                package io.github.mangi.eta.mean.mind
                import android.util.Log
                import io.github.mangi.eta.mean.library.Papers
                fun learn(store: Papers, prompt: String) {
                    store.listAll()
                    store.get("one")
                    Log.d("Mean", prompt)
                    Log.d("Mean", "completed")
                }
                """,
            ).indented(),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(2)
    }

    fun testNotificationsAndPendingIntents() {
        lint().files(
            java(
                """
                package io.github.mangi.eta.mean.time;
                import android.app.Notification;
                import android.app.PendingIntent;
                import android.content.Context;
                import android.content.Intent;
                class ResultDelivery {
                    Notification valid(Context c, Intent i) {
                        PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE);
                        return new Notification.Builder(c, "tasks")
                            .setVisibility(Notification.VISIBILITY_PRIVATE).build();
                    }
                    Notification invalid(Context c, Intent i) {
                        PendingIntent.getActivity(c, 0, i, 0);
                        return new Notification.Builder(c, "tasks").build();
                    }
                    Notification publicText(Context c) {
                        return new Notification.Builder(c, "tasks")
                            .setVisibility(Notification.VISIBILITY_PUBLIC).build();
                    }
                }
                """,
            ).indented(),
        ).testModes(TestMode.DEFAULT).run().expectErrorCount(3)
    }
}
