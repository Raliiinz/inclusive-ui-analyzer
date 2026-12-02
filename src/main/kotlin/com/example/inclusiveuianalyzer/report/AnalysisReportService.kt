package com.example.inclusiveuianalyzer.report

import com.example.inclusiveuianalyzer.core.engine.AnalyzerEngineHolder
import com.intellij.ide.highlighter.XmlFileType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.psi.PsiManager
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.Alarm
import java.util.concurrent.CopyOnWriteArrayList

@Service(Service.Level.PROJECT)
class AnalysisReportService(private val project: Project) : Disposable {

    private val logger = Logger.getInstance(AnalysisReportService::class.java)

    private val engine = AnalyzerEngineHolder.instance
    private val listeners = CopyOnWriteArrayList<(AnalysisReport) -> Unit>()
    private val refreshAlarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)
    private val documentListener = object : DocumentListener {
        override fun documentChanged(event: DocumentEvent) {
            val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
            if (!isRelevantFile(file)) return
            scheduleRefresh()
        }
    }

    @Volatile
    private var currentReport: AnalysisReport = AnalysisReport()

    init {
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(documentListener, this)
    }

    fun getReport(): AnalysisReport = currentReport

    fun addListener(listener: (AnalysisReport) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (AnalysisReport) -> Unit) {
        listeners.remove(listener)
    }

    private fun scheduleRefresh() {
        if (project.isDisposed) return

        refreshAlarm.cancelAllRequests()
        refreshAlarm.addRequest({
            logger.info("Document changed. Scheduling automatic accessibility report refresh")
            refreshReport()
        }, 500)
    }

    private fun isRelevantFile(file: VirtualFile): Boolean {
        return ProjectFileIndex.getInstance(project).isInContent(file) &&
                file.extension in setOf("kt", "xml")
    }

    fun refreshReport() {
        if (project.isDisposed) return

        if (DumbService.isDumb(project)) {
            logger.info("Project indexes are not ready. Delaying report refresh.")
            DumbService.getInstance(project).runWhenSmart {
                refreshReport()
            }
            return
        }

        logger.info("Starting report refresh for project: ${project.name}")
        ApplicationManager.getApplication().executeOnPooledThread {
            val report = buildReport()
            currentReport = report
            logger.info("Report refresh finished. Total issues: ${report.issues.size}")
            ApplicationManager.getApplication().invokeLater {
                logger.info("Publishing report to ${listeners.size} listeners")
                listeners.forEach { listener -> listener(report) }
                val toolWindow = ToolWindowManager.getInstance(project).getToolWindow("Accessibility Report")
                if (toolWindow == null) {
                    logger.warn("Accessibility Report tool window is not registered or not created yet")
                } else {
                    logger.info("Accessibility Report tool window found. Showing it now.")
                    toolWindow.show()
                }
            }
        }
    }

    private fun buildReport(): AnalysisReport {
        logger.info("Collecting project files for accessibility analysis")

        val psiManager = PsiManager.getInstance(project)
        val scope = GlobalSearchScope.projectScope(project)
        val files = linkedSetOf<VirtualFile>()
        val xmlFiles = FileTypeIndex.getFiles(XmlFileType.INSTANCE, scope)
        val kotlinFiles = FilenameIndex.getAllFilesByExt(project, "kt", scope)
        files += xmlFiles
        files += kotlinFiles

        logger.info(
            "Collected ${files.size} files: XML=${xmlFiles.size}, Kotlin=${kotlinFiles.size}"
        )

        val issues = ApplicationManager.getApplication().runReadAction<List<ReportedIssue>> {
            files.flatMap { vf ->
                ProgressManager.checkCanceled()
                val psiFile = psiManager.findFile(vf) ?: return@flatMap emptyList()
                val fileIssues = engine.analyze(psiFile)
                if (fileIssues.isNotEmpty()) {
                    logger.info("Found ${fileIssues.size} issues in ${vf.path}")
                }
                fileIssues.map { it.toReportedIssue(project) }
            }
        }

        return AnalysisReport(issues)
    }

    private fun com.example.inclusiveuianalyzer.core.model.Issue.toReportedIssue(project: Project): ReportedIssue {
        val element = element
        val virtualFile = element.containingFile?.virtualFile
        val lineNumber = virtualFile?.let { file ->
            FileDocumentManager.getInstance()
                .getDocument(file)
                ?.getLineNumber(element.textOffset)
                ?.plus(1)
        }

        return ReportedIssue(
            code = code,
            message = message,
            profile = profile,
            severity = severity,
            fileName = virtualFile?.name ?: element.containingFile?.name ?: "Unknown file",
            lineNumber = lineNumber,
            pointer = SmartPointerManager.getInstance(project).createSmartPsiElementPointer(element)
        )
    }

    override fun dispose() {
        refreshAlarm.cancelAllRequests()
        listeners.clear()
    }
}
